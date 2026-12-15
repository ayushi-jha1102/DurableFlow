-- Phase 5: Multi-tenant namespaces, users, JWT auth, worker API keys, and search indexes

CREATE TABLE namespaces (
    name       VARCHAR(255) PRIMARY KEY,
    created_at TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

INSERT INTO namespaces (name) VALUES ('default') ON CONFLICT DO NOTHING;

ALTER TABLE executions
    DROP CONSTRAINT fk_executions_definition;

ALTER TABLE workflow_definitions
    ADD COLUMN namespace VARCHAR(255) NOT NULL DEFAULT 'default';

ALTER TABLE workflow_definitions
    DROP CONSTRAINT workflow_definitions_pkey;

ALTER TABLE workflow_definitions
    ADD CONSTRAINT workflow_definitions_pkey PRIMARY KEY (namespace, name, version);

ALTER TABLE workflow_definitions
    ADD CONSTRAINT fk_definitions_namespace FOREIGN KEY (namespace) REFERENCES namespaces (name);

ALTER TABLE executions
    ADD CONSTRAINT fk_executions_namespace FOREIGN KEY (namespace) REFERENCES namespaces (name),
    ADD CONSTRAINT fk_executions_definition FOREIGN KEY (namespace, definition_name, definition_version)
        REFERENCES workflow_definitions (namespace, name, version);

CREATE INDEX idx_executions_ns_def_created
    ON executions (namespace, definition_name, created_at DESC);

CREATE INDEX idx_executions_ns_created
    ON executions (namespace, created_at DESC);

CREATE TABLE users (
    id            UUID         PRIMARY KEY,
    username      VARCHAR(255) NOT NULL UNIQUE,
    password_hash VARCHAR(255) NOT NULL,
    role          VARCHAR(32)  NOT NULL,
    namespace     VARCHAR(255) NOT NULL REFERENCES namespaces (name),
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE TABLE worker_api_keys (
    id         UUID         PRIMARY KEY,
    name       VARCHAR(255) NOT NULL,
    key_hash   VARCHAR(255) NOT NULL UNIQUE,
    key_prefix VARCHAR(16)  NOT NULL,
    namespace  VARCHAR(255) NOT NULL REFERENCES namespaces (name),
    revoked_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_worker_api_keys_ns
    ON worker_api_keys (namespace);
