-- M8: retrieval chunks, semantic index status and chat history (docs/03-database-schema.md, decisions #53-#58).
-- Chunks are built on first use per snapshot; lexical search needs no AI. Embeddings are optional.

CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE code_chunks (
    id              bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    snapshot_id     uuid   NOT NULL REFERENCES analysis_snapshots (id) ON DELETE CASCADE,
    file_id         bigint NOT NULL REFERENCES source_files (id) ON DELETE CASCADE,
    node_id         bigint,            -- method/constructor/type the chunk belongs to (same snapshot)
    start_line      int    NOT NULL,
    end_line        int    NOT NULL,
    header          text   NOT NULL,   -- "Owner#getPet(String) — Owner.java:80-95"
    content         text   NOT NULL,
    text_tsv        tsvector NOT NULL, -- header + content + split identifiers ('simple' config)
    embedding       vector,            -- dimension depends on the model (decision #54)
    embedding_model text
);
CREATE INDEX code_chunks_snapshot_idx ON code_chunks (snapshot_id);
CREATE INDEX code_chunks_node_idx ON code_chunks (snapshot_id, node_id);
CREATE INDEX code_chunks_tsv_idx ON code_chunks USING gin (text_tsv);

-- One row per snapshot once chunks exist.
CREATE TABLE chunk_index (
    snapshot_id     uuid PRIMARY KEY REFERENCES analysis_snapshots (id) ON DELETE CASCADE,
    chunks          int  NOT NULL,
    embedded        int  NOT NULL DEFAULT 0,
    embedding_model text,
    state           text NOT NULL CHECK (state IN ('LEXICAL', 'EMBEDDING', 'READY', 'FAILED')),
    error_message   text,
    updated_at      timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE chat_sessions (
    id          uuid PRIMARY KEY,
    snapshot_id uuid NOT NULL REFERENCES analysis_snapshots (id) ON DELETE CASCADE,
    user_id     uuid NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    title       text NOT NULL,
    created_at  timestamptz NOT NULL DEFAULT now(),
    updated_at  timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX chat_sessions_user_idx ON chat_sessions (user_id, snapshot_id, updated_at DESC);

CREATE TABLE chat_messages (
    id          uuid PRIMARY KEY,
    session_id  uuid NOT NULL REFERENCES chat_sessions (id) ON DELETE CASCADE,
    role        text NOT NULL CHECK (role IN ('user', 'assistant')),
    content     text NOT NULL,
    citations   jsonb NOT NULL DEFAULT '[]',   -- validated [{number, chunkId, nodeId, path, startLine, endLine}]
    retrieval   jsonb,                         -- sources given to the model (grounding audit)
    model       text,
    status      text NOT NULL DEFAULT 'COMPLETE' CHECK (status IN ('COMPLETE', 'CANCELLED', 'FAILED')),
    created_at  timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX chat_messages_session_idx ON chat_messages (session_id, created_at);
