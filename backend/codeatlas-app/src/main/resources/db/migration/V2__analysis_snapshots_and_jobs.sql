-- M2: analysis snapshots (results) and analysis jobs (queue/execution state).
-- See docs/03-database-schema.md. Graph, source and issue tables arrive in M3/M4.

CREATE TABLE analysis_snapshots (
    id             uuid PRIMARY KEY,
    project_id     uuid        NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
    status         text        NOT NULL CHECK (status IN ('QUEUED', 'RUNNING', 'COMPLETED', 'FAILED', 'CANCELLED')),
    ref            text,                       -- branch/tag requested (GitHub)
    commit_sha     text,                       -- resolved commit (GitHub)
    source_label   text,                       -- human-readable origin, e.g. upload file name
    engine_version text        NOT NULL,
    started_at     timestamptz,
    finished_at    timestamptz,
    summary        jsonb,                      -- inventory/structure summary, limitations
    metrics        jsonb,                      -- counts and stage timings
    error_message  text,                       -- user-facing failure reason
    created_at     timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX analysis_snapshots_project_created_idx ON analysis_snapshots (project_id, created_at DESC);
-- At most one active analysis per project.
CREATE UNIQUE INDEX analysis_snapshots_one_active_uk ON analysis_snapshots (project_id)
    WHERE status IN ('QUEUED', 'RUNNING');

CREATE TABLE analysis_jobs (
    id               uuid PRIMARY KEY,
    snapshot_id      uuid        NOT NULL UNIQUE REFERENCES analysis_snapshots (id) ON DELETE CASCADE,
    state            text        NOT NULL CHECK (state IN ('QUEUED', 'RUNNING', 'SUCCEEDED', 'FAILED', 'CANCELLED')),
    stage            text,
    progress         jsonb       NOT NULL DEFAULT '{}',
    attempts         int         NOT NULL DEFAULT 0,
    cancel_requested boolean     NOT NULL DEFAULT false,
    worker_id        text,
    heartbeat_at     timestamptz,
    available_at     timestamptz NOT NULL DEFAULT now(),
    updated_at       timestamptz NOT NULL DEFAULT now(),
    created_at       timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX analysis_jobs_queued_idx ON analysis_jobs (available_at, created_at) WHERE state = 'QUEUED';
CREATE INDEX analysis_jobs_running_idx ON analysis_jobs (heartbeat_at) WHERE state = 'RUNNING';
