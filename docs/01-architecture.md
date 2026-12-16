# 01 — Technical Architecture

> Status: **Accepted**. Decisions marked ★ are recorded in [decisions.md](decisions.md).

## 1. Shape of the system

CodeAtlas is a **modular monolith**: one Spring Boot codebase, deployable in one or two roles from the same jar. It has a separate, framework-free **analysis engine** library and a React SPA.

```
                    ┌──────────────────────────────────────────────┐
  Browser (SPA)     │  React + XYFlow + TanStack Query + Zustand   │
                    └───────────────┬──────────────────────────────┘
                                    │  REST (JSON) + SSE (progress, chat stream)
                                    │  same-origin, session cookie + CSRF
┌───────────────────────────────────▼──────────────────────────────────────────┐
│ codeatlas-app (Spring Boot)                                                  │
│                                                                              │
│  web/api ── identity ── projects ── ingestion ── analysis-orchestration      │
│                │            │            │               │                   │
│                │            │            │       ┌───────▼────────┐          │
│                │            │            │       │ job worker(s)  │◄── role: │
│                │            │            │       │ (bounded pool) │  worker  │
│                │            │            │       └───────┬────────┘          │
│                │            │            │               │ calls             │
│                │            │            │   ┌───────────▼──────────────┐    │
│   graph-query ─┼── issues ──┼── reports ─┼── │ codeatlas-analysis-engine│    │
│   (in-memory   │            │            │   │ (pure Java library,      │    │
│    snapshot    │            │            │   │  no Spring, no DB)       │    │
│    cache)      │            │            │   └──────────────────────────┘    │
│                │            │            │                                   │
│   assistant (retrieval + AI provider abstraction) ────► Ollama (optional)    │
└──────────────────────────────┬───────────────────────────────────────────────┘
                               │ JDBC (Flyway-managed)
                    ┌──────────▼──────────┐
                    │ PostgreSQL + pgvector│  ← metadata, sources, graph, issues,
                    └─────────────────────┘     job queue, embeddings
```

### Why this shape
- **Modular monolith, not microservices** ★: one team and one deployable. The boundaries are enforced in code (packages plus ArchUnit tests), not over the network. The `worker` role exists so that heavy analysis can later run in its own container, with its own CPU and memory limits, without changing any code.
- **The engine is a plain library** ★: it takes a directory and returns an `AnalysisResult` object graph. It can be unit-tested against fixture repos with no Spring context or database, it could ship later as a CLI or CI plugin, and new languages plug in through an SPI.
- **No RabbitMQ in the MVP** ★: a Postgres job table drained with `FOR UPDATE SKIP LOCKED` covers our throughput (a few analyses at a time) with one less moving part. The code depends on an `AnalysisJobQueue` port, so a RabbitMQ adapter can replace it later.
- **No AI dependency for core value**: ingestion, the graph, dependencies, issues and reports are all deterministic. The assistant is the only AI-dependent feature, and it is disabled cleanly when no provider is configured.

## 2. Deployment roles

| Role | Profile | Runs |
|---|---|---|
| `all` (default, dev) | `api,worker` | API + job workers in one JVM |
| `api` | `api` | HTTP, SSE, graph queries, assistant |
| `worker` | `worker` | Job polling + analysis engine. No HTTP besides actuator |

Docker Compose ships `postgres`, `app` (role `all`), the `frontend` dev server (or nginx in prod mode), and an **optional** `ollama` service behind a compose profile (`docker compose --profile ai up`).

## 3. Backend module design

Gradle/Maven multi-module build (★ Maven, see decisions):

```
backend/
  codeatlas-analysis-engine/   pure Java 21; deps: JavaParser + symbol-solver, slf4j
  codeatlas-app/               Spring Boot application, depends on engine
```

Inside `codeatlas-app`, there is one top-level package per bounded module. Each module exposes a small `api` package (services and DTOs). Internals stay package-private, and ArchUnit enforces this.

| Module | Responsibility | Key types |
|---|---|---|
| `identity` | Users, login (local + GitHub OAuth), encrypted credential vault | `User`, `OAuthAccount`, `CredentialVault` (AES-GCM) |
| `projects` | Project CRUD, ownership, authorization checks | `Project`, `ProjectAccessPolicy` |
| `ingestion` | Fetch/upload sources into a quarantined workspace; safe extraction; file inventory | `RepositorySource` (GitHub / ZIP / local), `SafeArchiveExtractor`, `WorkspaceManager` |
| `analysis` | Job lifecycle (queue, run, cancel, progress), calls engine, persists result | `AnalysisJob`, `AnalysisJobQueue`, `AnalysisRunner`, `ResultPersister`, `ProgressPublisher` |
| `graph` | Read side of the code graph: hierarchical projection, search, node detail, source access | `SnapshotGraphCache`, `GraphProjector`, `NodeQueryService` |
| `insights` | Post-analysis intelligence: cycles, coupling metrics, layer checks, issues, architecture report | `IssueDetector` (SPI), `ReportBuilder` |
| `testing` | Endpoint tests: request planning from request shapes, sending to operator-allowed targets, grading, runs and results | `RequestPlanner`, `Classifier`, `TestRunner`, `EndpointTestingService` |
| `assistant` | Retrieval, prompt assembly, provider abstraction, citations, chat history | `ChatModelProvider`, `EmbeddingProvider`, `Retriever`, `GroundedAnswerService` |
| `shared` | Error model (RFC 9457 problem+json), IDs, time, security utilities | |

**Dependency rule:** `web → module.api → module internals → shared`. Modules talk to each other only through `api` packages or Spring application events (for example, `SnapshotCompletedEvent` triggers embedding indexing in `assistant`).

### Analysis job flow
1. `POST /projects/{id}/analyses` creates a `snapshot` (status `QUEUED`) and an `analysis_job`.
2. A worker claims the job (`SKIP LOCKED`), sets a heartbeat, and runs:
   `FETCH → EXTRACT → INVENTORY → PARSE → RESOLVE → FRAMEWORKS → GRAPH → INSIGHTS → PERSIST → INDEX(optional)`.
3. Each stage reports progress through `ProgressPublisher`. Progress is written to the job row (so it survives restarts) and pushed to SSE subscribers. With a separate worker, the API relays progress via Postgres `LISTEN/NOTIFY`.
4. Cancellation sets `cancel_requested`. The engine checks a `CancellationToken` between files and between stages.
5. A stale-heartbeat reaper marks crashed jobs `FAILED` (or retries once).
6. The workspace directory is deleted when the job ends, whatever the outcome. Source contents we keep are stored in Postgres (see schema).

## 4. Frontend application structure

```
frontend/
  src/
    app/            router, providers (QueryClient, theme), layout shell, error boundary
    api/            typed client (generated from OpenAPI), query keys, SSE helpers
    features/
      projects/     project list, create/import dialogs
      overview/     project overview page
      explorer/     ★ Architecture Explorer: canvas, toolbar, filters, search, layout worker
        graph/      XYFlow node/edge components, ELK layout (Web Worker), projection state
        inspector/  node detail panel, relationships list, code preview
      dependencies/ dependency matrix/list, cycles view
      api-explorer/ endpoint table → handler → service chain
      assistant/    chat, citations, source jump
      issues/       issue list + detail
      history/      snapshots, job progress
      settings/     AI provider config + consent, GitHub connection, theme
    components/ui/  shadcn/ui primitives (owned source)
    components/     shared composites: CodeView (CodeMirror 6), CommandPalette (⌘K), SplitPane
    stores/         Zustand: explorer UI state (expanded set, filters, selection, layout), theme
    lib/            utils, formatters
    demo/           ⚠ demo fixtures for Storybook/dev only — never imported by production routes
```

- **Server state** goes in TanStack Query. **UI/session state** (expanded nodes, filters, selection, panel sizes) goes in Zustand and is persisted per snapshot in `localStorage`.
- **Layout** uses ELK.js (`layered` for dependency views, `stress`/`force` for overview) in a Web Worker, so the canvas never blocks. The result is cached by `(snapshot, visibleSetHash, layoutAlgo)`.
- **Code preview** uses CodeMirror 6, read-only, with line-range highlight. Monaco is too heavy for a side panel.
- **Routing**: `/p/:projectId/s/:snapshotId/{overview|explorer|dependencies|api|assistant|issues|history}`. The URL encodes the selected node and view, so explorer state can be shared and bookmarked.
- **Design**: dark-first tokens via CSS variables (Tailwind v4 theme). There is one restrained accent color. Node *kinds* are told apart by shape and icon, and node *layers* by a thin left border color, so the canvas never turns into a rainbow.

## 5. Security architecture (built in from M1)

| Concern | Control |
|---|---|
| AuthN | Spring Security session cookie (HttpOnly, SameSite=Lax, Secure in prod) + CSRF token; local accounts (bcrypt via delegating encoder, decision #15); sign-in and registration throttled. *GitHub OAuth login was planned but is not implemented.* |
| AuthZ / isolation | Every project/snapshot route checks ownership first (`ProjectQueryService.requireOwned`, `SnapshotAccess.requireReadable`); queries are scoped by owner/snapshot; `AuthorizationMatrixIT` checks every operation of the API contract |
| GitHub tokens | One optional server token from the environment (`CODEATLAS_GITHUB_TOKEN`), sent to the API host only, never logged or returned. *Per-user encrypted tokens were planned but are not implemented (private repositories are refused).* |
| Archive safety | Reject absolute paths, `..`, symlinks/hardlinks, device files; caps on entries, total uncompressed bytes, per-file bytes, compression ratio (zip-bomb), nesting depth |
| Untrusted code | Never executed: no Maven/Gradle builds, no annotation processors, no git hooks (we download tarballs, not `git clone`) |
| Resource limits | Per-file parse timeout + size cap, per-job wall-clock timeout, bounded worker pool, max files per snapshot, JVM heap budget |
| Local snapshots | Disabled unless `codeatlas.ingestion.local.allowed-roots` is configured; canonical-path check against allowlist |
| Prompt injection | Retrieved code is fenced with a per-request random marker; the system prompt states that repository text is untrusted; suspicious excerpts are flagged; the model has no tools that act; citations are validated server-side; risky answers carry warnings (decisions #57–#59) |
| Endpoint tests | Requests go only to base URLs the operator lists (`CODEATLAS_TESTING_TARGETS`, off when empty); the host is fixed by construction; redirects not followed; reads only unless writes are requested and confirmed; the optional auth header stays in memory (decisions #67–#69) |
| AI data egress | Default provider is `none`; external providers need an explicit per-project consent flag; Ollama is local |

## 6. Technology choices

| Area | Choice | Why |
|---|---|---|
| Language/runtime | Java 21 (LTS) | Installed, LTS, records/sealed types/virtual threads suit the engine |
| Framework | Spring Boot (current 4.x line at scaffold time) | Required by spec; Security, Data JPA, Actuator, validation |
| Build | Maven + wrapper (Spring Boot 4.2) | Conventional for Spring teams; simple multi-module; no global install needed |
| Java parsing | **JavaParser + JavaSymbolSolver** ★ | Full Java AST with comments and ranges, plus type and method resolution in-JVM. Tree-sitter gives syntax only (no resolution) and needs JNI on the JVM |
| Persistence | PostgreSQL 16+ with pgvector | One store for metadata, graph, full-text (tsvector/pg_trgm) and vectors |
| ORM / bulk writes | Spring Data JPA for metadata; **JDBC batch / `COPY`** for graph persistence | JPA is fine for CRUD but far too slow for 10⁵–10⁶ node/edge inserts |
| Migrations | Flyway | SQL-first and reviewable |
| Job queue | Postgres `SKIP LOCKED` behind `AnalysisJobQueue` port | Enough for MVP, transactional with snapshot state |
| Progress | SSE | One-way server→client; simpler than WebSocket and works through proxies |
| Caching | Caffeine | Snapshots are immutable, so in-memory graph caching never goes stale |
| AI | Thin in-house provider interfaces + Ollama REST client | Full control over prompts, grounding and streaming; avoids framework churn. Spring AI could later back an adapter |
| Embeddings | `nomic-embed-text` (768-d) via Ollama by default | Local, good code/text quality, small |
| Frontend | React + TS + Vite, Tailwind v4, shadcn/ui, @xyflow/react, ELK.js, Zustand, TanStack Query, CodeMirror 6 | Spec-mandated core; ELK handles layered and compound layouts better than dagre; CodeMirror is light |
| API contract | springdoc-openapi → `openapi-typescript` generated client | One source of truth for request and response types |
| Testing | JUnit 5, AssertJ, Testcontainers (Postgres), ArchUnit; Vitest + Testing Library + MSW; Playwright smoke | Real Postgres in tests; boundaries enforced |
| CI-ready | GitHub Actions workflow (build, test, lint, typecheck) | Added in M1 |
