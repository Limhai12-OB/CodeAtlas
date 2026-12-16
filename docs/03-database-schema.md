# 03 — Database Schema (proposal)

> Status: **Proposed**. It becomes `V1__baseline.sql` in M1 and is refined by later migrations.
> Separation: **project metadata** | **snapshots & jobs** | **sources** | **graph** | **issues** | **AI**.

Conventions: `uuid` PKs for user-facing aggregates (non-guessable in URLs), `bigint identity` for high-volume graph rows, `timestamptz` everywhere, and snapshot-scoped graph tables with `ON DELETE CASCADE` from `analysis_snapshots`.

```sql
CREATE EXTENSION IF NOT EXISTS vector;
CREATE EXTENSION IF NOT EXISTS pg_trgm;
CREATE EXTENSION IF NOT EXISTS citext;

-- ───────────── identity ─────────────
CREATE TABLE users (
  id             uuid PRIMARY KEY,
  email          citext UNIQUE NOT NULL,          -- (needs citext extension)
  display_name   text NOT NULL,
  password_hash  text,                            -- null for OAuth-only users
  created_at     timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE oauth_accounts (
  id               uuid PRIMARY KEY,
  user_id          uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  provider         text NOT NULL,                 -- 'github'
  provider_user_id text NOT NULL,
  login            text,
  access_token_enc bytea,                         -- AES-256-GCM (nonce||ciphertext||tag)
  token_scopes     text,
  token_expires_at timestamptz,
  created_at       timestamptz NOT NULL DEFAULT now(),
  UNIQUE (provider, provider_user_id)
);

-- ───────────── projects ─────────────
CREATE TABLE projects (
  id              uuid PRIMARY KEY,
  owner_id        uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  name            text NOT NULL,
  description     text,
  source_type     text NOT NULL CHECK (source_type IN ('GITHUB','ZIP','LOCAL')),
  repository_url  text,                           -- github: https://github.com/owner/repo
  default_branch  text,
  local_path      text,                           -- only when LOCAL and allow-listed
  ai_external_consent boolean NOT NULL DEFAULT false,
  created_at      timestamptz NOT NULL DEFAULT now(),
  updated_at      timestamptz NOT NULL DEFAULT now(),
  UNIQUE (owner_id, name)
);
-- Future collaboration: project_members(project_id, user_id, role) — the access policy already routes through one place.

-- ───────────── snapshots & jobs ─────────────
CREATE TABLE analysis_snapshots (
  id               uuid PRIMARY KEY,
  project_id       uuid NOT NULL REFERENCES projects(id) ON DELETE CASCADE,
  status           text NOT NULL CHECK (status IN ('QUEUED','RUNNING','COMPLETED','FAILED','CANCELLED')),
  ref              text,                          -- branch/tag requested
  commit_sha       text,
  engine_version   text NOT NULL,
  started_at       timestamptz,
  finished_at      timestamptz,
  summary          jsonb,                         -- structure, modules, counts, limitations
  metrics          jsonb,                         -- files, LOC, nodes/edges by kind, resolution ratios, timings
  report           jsonb,                         -- generated architecture report (deterministic)
  error_message    text,
  created_at       timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ON analysis_snapshots (project_id, created_at DESC);

CREATE TABLE analysis_jobs (
  id               uuid PRIMARY KEY,
  snapshot_id      uuid NOT NULL UNIQUE REFERENCES analysis_snapshots(id) ON DELETE CASCADE,
  state            text NOT NULL CHECK (state IN ('QUEUED','CLAIMED','RUNNING','SUCCEEDED','FAILED','CANCELLED')),
  stage            text,                          -- FETCH, EXTRACT, PARSE, ...
  progress         jsonb NOT NULL DEFAULT '{}',   -- {stage, done, total, message}
  attempts         int NOT NULL DEFAULT 0,
  cancel_requested boolean NOT NULL DEFAULT false,
  worker_id        text,
  heartbeat_at     timestamptz,
  available_at     timestamptz NOT NULL DEFAULT now(),
  created_at       timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ON analysis_jobs (state, available_at) WHERE state = 'QUEUED';

-- ───────────── sources ─────────────
-- Analysed text files are kept (compressed) so previews and AI retrieval
-- work after the temp workspace is deleted, under the same access control as everything else.
CREATE TABLE source_files (
  id           bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  snapshot_id  uuid NOT NULL REFERENCES analysis_snapshots(id) ON DELETE CASCADE,
  path         text NOT NULL,                     -- repo-relative, normalised '/'
  language     text,
  size_bytes   int NOT NULL,
  line_count   int NOT NULL,
  sha256       bytea NOT NULL,
  content      bytea NOT NULL,                    -- gzip; capped by ingestion.max-file-bytes
  UNIQUE (snapshot_id, path)
);

-- ───────────── graph ─────────────
CREATE TABLE code_nodes (
  id           bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  snapshot_id  uuid NOT NULL REFERENCES analysis_snapshots(id) ON DELETE CASCADE,
  node_key     text NOT NULL,                     -- stable cross-snapshot identity
  kind         text NOT NULL,                     -- MODULE|PACKAGE|FILE|CLASS|INTERFACE|ENUM|RECORD|ANNOTATION|METHOD|CONSTRUCTOR|FIELD|ENDPOINT|TABLE|EXTERNAL
  name         text NOT NULL,
  fqn          text,
  parent_id    bigint REFERENCES code_nodes(id) ON DELETE CASCADE,
  depth        smallint NOT NULL,
  role         text,                              -- CONTROLLER|SERVICE|REPOSITORY|COMPONENT|CONFIGURATION|ENTITY
  layer        text,
  file_id      bigint REFERENCES source_files(id) ON DELETE CASCADE,
  start_line   int, end_line int, start_col int, end_col int,
  metadata     jsonb NOT NULL DEFAULT '{}',
  search_tsv   tsvector GENERATED ALWAYS AS
               (to_tsvector('simple', coalesce(name,'') || ' ' || coalesce(fqn,''))) STORED,
  UNIQUE (snapshot_id, node_key)
);
CREATE INDEX ON code_nodes (snapshot_id, parent_id);
CREATE INDEX ON code_nodes (snapshot_id, kind);
CREATE INDEX ON code_nodes (snapshot_id, role) WHERE role IS NOT NULL;
CREATE INDEX ON code_nodes USING gin (search_tsv);
CREATE INDEX ON code_nodes USING gin (name gin_trgm_ops);

CREATE TABLE code_edges (
  id           bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  snapshot_id  uuid NOT NULL REFERENCES analysis_snapshots(id) ON DELETE CASCADE,
  source_id    bigint NOT NULL REFERENCES code_nodes(id) ON DELETE CASCADE,
  target_id    bigint NOT NULL REFERENCES code_nodes(id) ON DELETE CASCADE,
  kind         text NOT NULL,                     -- IMPORTS|CALLS|EXTENDS|IMPLEMENTS|INJECTS|REFERENCES|DEPENDS_ON|EXPOSES|MAPS_TO
  resolution   text NOT NULL,                     -- RESOLVED|INFERRED|EXTERNAL
  derived      boolean NOT NULL DEFAULT false,    -- true for roll-ups (DEPENDS_ON)
  occurrences  int NOT NULL DEFAULT 1,
  evidence     jsonb NOT NULL DEFAULT '[]',       -- [{file, line, origin}], capped
  metadata     jsonb NOT NULL DEFAULT '{}',
  UNIQUE (snapshot_id, source_id, target_id, kind)
);
CREATE INDEX ON code_edges (snapshot_id, source_id);
CREATE INDEX ON code_edges (snapshot_id, target_id);

-- Unresolved references etc. (feeds "analysis limitations")
CREATE TABLE analysis_diagnostics (
  id           bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  snapshot_id  uuid NOT NULL REFERENCES analysis_snapshots(id) ON DELETE CASCADE,
  category     text NOT NULL,                     -- PARSE_ERROR|UNRESOLVED_SYMBOL|SKIPPED_FILE|UNSUPPORTED_SYNTAX|DYNAMIC_PATH
  file_id      bigint REFERENCES source_files(id) ON DELETE CASCADE,
  line         int,
  message      text NOT NULL,
  detail       jsonb
);
CREATE INDEX ON analysis_diagnostics (snapshot_id, category);

-- ───────────── issues ─────────────
-- NOT CREATED (decision #48): issues are computed on demand from the graph and cached; this table is kept
-- as the design for when issue history across snapshots is built (issue ids are already stable).
CREATE TABLE analysis_issues (
  id           uuid PRIMARY KEY,
  snapshot_id  uuid NOT NULL REFERENCES analysis_snapshots(id) ON DELETE CASCADE,
  issue_type   text NOT NULL,                     -- PACKAGE_CYCLE|CLASS_CYCLE|LAYER_VIOLATION|HIGH_COUPLING|GOD_CLASS|FIELD_INJECTION|...
  severity     text NOT NULL CHECK (severity IN ('INFO','LOW','MEDIUM','HIGH')),
  title        text NOT NULL,
  description  text NOT NULL,
  evidence     jsonb NOT NULL,                    -- edges/paths/metrics that prove it
  investigation_steps jsonb,                      -- deterministic templates per issue_type
  file_id      bigint REFERENCES source_files(id) ON DELETE SET NULL,
  start_line   int, end_line int,
  fingerprint  text NOT NULL                      -- stable across snapshots (for future diffing)
);
CREATE TABLE analysis_issue_nodes (
  issue_id uuid   REFERENCES analysis_issues(id) ON DELETE CASCADE,
  node_id  bigint REFERENCES code_nodes(id)      ON DELETE CASCADE,
  PRIMARY KEY (issue_id, node_id)
);

-- ───────────── AI / retrieval ─────────────
CREATE TABLE code_chunks (
  id           bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  snapshot_id  uuid NOT NULL REFERENCES analysis_snapshots(id) ON DELETE CASCADE,
  file_id      bigint NOT NULL REFERENCES source_files(id) ON DELETE CASCADE,
  node_id      bigint REFERENCES code_nodes(id) ON DELETE CASCADE,  -- symbol the chunk belongs to
  start_line   int NOT NULL, end_line int NOT NULL,
  header       text NOT NULL,                     -- "com.acme.OrderService#place — OrderService.java:40-88"
  text_tsv     tsvector NOT NULL,                 -- lexical retrieval works with AI disabled
  embedding    vector(768),                       -- null until indexed
  embedding_model text
);
CREATE INDEX ON code_chunks (snapshot_id);
CREATE INDEX ON code_chunks USING gin (text_tsv);
CREATE INDEX ON code_chunks USING hnsw (embedding vector_cosine_ops);

CREATE TABLE chat_sessions (
  id          uuid PRIMARY KEY,
  snapshot_id uuid NOT NULL REFERENCES analysis_snapshots(id) ON DELETE CASCADE,
  user_id     uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  title       text,
  created_at  timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE chat_messages (
  id          uuid PRIMARY KEY,
  session_id  uuid NOT NULL REFERENCES chat_sessions(id) ON DELETE CASCADE,
  role        text NOT NULL CHECK (role IN ('user','assistant')),
  content     text NOT NULL,
  citations   jsonb NOT NULL DEFAULT '[]',       -- [{chunkId,nodeId,file,startLine,endLine}] validated
  retrieval   jsonb,                             -- what was retrieved (for debugging/grounding audit)
  model       text,
  created_at  timestamptz NOT NULL DEFAULT now()
);

-- NOT CREATED (decision #53): the AI provider is server configuration. As implemented in V5/V6, code_chunks has
-- `content` and an untyped `embedding vector` (decision #54), plus chunk_index (state, model, chunk_format).
-- AI provider settings (per user; secrets encrypted)
CREATE TABLE ai_provider_settings (
  user_id      uuid PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
  provider     text NOT NULL DEFAULT 'none',      -- none|ollama|<future external>
  base_url     text,
  chat_model   text,
  embed_model  text,
  api_key_enc  bytea
);
```

Endpoint tests (V7, decisions #67–#68):

```sql
CREATE TABLE endpoint_test_runs (
  id uuid PRIMARY KEY, project_id uuid REFERENCES projects ON DELETE CASCADE,
  snapshot_id uuid REFERENCES analysis_snapshots ON DELETE CASCADE,
  target text, include_writes boolean, with_auth boolean,   -- never the header itself
  status text,                                              -- RUNNING|COMPLETED|FAILED|CANCELLED
  total int, completed int, counts jsonb,                   -- outcome -> n
  error_message text, cancel_requested boolean, heartbeat_at timestamptz,
  started_at timestamptz, finished_at timestamptz, created_at timestamptz
);
-- at most one RUNNING run per project (partial unique index)
CREATE TABLE endpoint_test_results (
  id bigint identity PRIMARY KEY, run_id uuid REFERENCES endpoint_test_runs ON DELETE CASCADE,
  endpoint_id bigint, seq int, http_method text, path text, url text,
  outcome text,                                             -- PASSED|WARNING|FAILED|ERROR|NEEDS_AUTH|INCONCLUSIVE|SKIPPED
  status_code int, duration_ms int, message text,
  request_body text, response_type text, response_excerpt text   -- excerpts, 2,000 characters
);
```

### Notes and trade-offs
- **Fixed `vector(768)`**: HNSW needs a fixed dimension. Switching to an embedding model with a different dimension means a migration and a re-index. That is acceptable for the MVP, and `embedding_model` records what produced each vector.
- **Sources in Postgres**: this keeps access control and lifecycle uniform and survives worker restarts. Storage is bounded by the ingestion caps (default 20 MB of text per file set, 1 MB per file). Object storage can replace the `content` column later.
- **Deleting a snapshot** cascades through potentially millions of rows. The MVP accepts this as a background job. Partitioning `code_nodes`/`code_edges` by snapshot is a later option.
- **Bulk insert path**: the engine assigns temporary node IDs. `ResultPersister` uses `COPY` into `code_nodes` with `node_key`, reads back the `(node_key → id)` map, then `COPY`s the edges. Everything runs in one transaction per snapshot, and the snapshot only becomes `COMPLETED` when it commits.
