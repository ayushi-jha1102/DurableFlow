CREATE TABLE workflow_definitions (
    name       VARCHAR(255) NOT NULL,
    version    INT          NOT NULL,
    json       JSONB        NOT NULL,
    created_at TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    PRIMARY KEY (name, version)
);

CREATE TABLE executions (
    id                 UUID         PRIMARY KEY,
    definition_name    VARCHAR(255) NOT NULL,
    definition_version INT          NOT NULL,
    status             VARCHAR(32)  NOT NULL,
    input              JSONB,
    result             JSONB,
    created_at         TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    updated_at         TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT fk_executions_definition
        FOREIGN KEY (definition_name, definition_version)
        REFERENCES workflow_definitions (name, version)
);

CREATE INDEX idx_executions_status_def_created
    ON executions (status, definition_name, created_at DESC);

CREATE INDEX idx_executions_created
    ON executions (created_at DESC);

CREATE TABLE history_events (
    execution_id    UUID        NOT NULL REFERENCES executions (id),
    sequence_number BIGINT      NOT NULL,
    event_type      VARCHAR(64) NOT NULL,
    payload         JSONB       NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (execution_id, sequence_number)
);

CREATE TABLE tasks (
    id            UUID         PRIMARY KEY,
    execution_id  UUID         NOT NULL REFERENCES executions (id),
    activity_id   VARCHAR(255) NOT NULL,
    activity_type VARCHAR(255) NOT NULL,
    attempt       INT          NOT NULL,
    status        VARCHAR(32)  NOT NULL,
    input         JSONB,
    scheduled_at  TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    started_at    TIMESTAMPTZ,
    worker_id     VARCHAR(255)
);

CREATE INDEX idx_tasks_pending_poll
    ON tasks (activity_type, scheduled_at ASC)
    WHERE status = 'PENDING';

CREATE INDEX idx_tasks_execution
    ON tasks (execution_id);
