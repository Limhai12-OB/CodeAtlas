-- M1 baseline: identity + project metadata.
-- Snapshot, graph, issue and AI tables arrive with the milestones that use them (see docs/03-database-schema.md).

CREATE TABLE users (
    id            uuid PRIMARY KEY,
    email         text        NOT NULL,          -- stored lower-cased by the application
    display_name  text        NOT NULL,
    password_hash text,                          -- null for OAuth-only accounts
    created_at    timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT users_email_lowercase CHECK (email = lower(email))
);
CREATE UNIQUE INDEX users_email_uk ON users (email);

CREATE TABLE oauth_accounts (
    id               uuid PRIMARY KEY,
    user_id          uuid        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    provider         text        NOT NULL,
    provider_user_id text        NOT NULL,
    login            text,
    access_token_enc bytea,                     -- AES-256-GCM, never returned by the API
    token_scopes     text,
    token_expires_at timestamptz,
    created_at       timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT oauth_accounts_provider_uk UNIQUE (provider, provider_user_id)
);

CREATE TABLE projects (
    id                  uuid PRIMARY KEY,
    owner_id            uuid        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    name                text        NOT NULL,
    description         text,
    source_type         text        NOT NULL CHECK (source_type IN ('GITHUB', 'ZIP', 'LOCAL')),
    repository_url      text,
    default_branch      text,
    local_path          text,
    ai_external_consent boolean     NOT NULL DEFAULT false,
    created_at          timestamptz NOT NULL DEFAULT now(),
    updated_at          timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT projects_owner_name_uk UNIQUE (owner_id, name)
);
CREATE INDEX projects_owner_updated_idx ON projects (owner_id, updated_at DESC);
