-- Phase 3: Multi-tenant namespace isolation and Dead-Letter Queue (DLQ)

ALTER TABLE executions
    ADD COLUMN namespace VARCHAR(255) NOT NULL DEFAULT 'default';

CREATE INDEX idx_executions_namespace_status
    ON executions (namespace, status, created_at DESC);

ALTER TABLE tasks
    ADD COLUMN namespace VARCHAR(255) NOT NULL DEFAULT 'default';

CREATE INDEX idx_tasks_namespace_poll
    ON tasks (namespace, activity_type, available_at ASC, scheduled_at ASC)
    WHERE status = 'PENDING';

ALTER TABLE durable_timers
    ADD COLUMN namespace VARCHAR(255) NOT NULL DEFAULT 'default';

CREATE INDEX idx_durable_timers_namespace_status
    ON durable_timers (namespace, status, fire_at);

ALTER TABLE workflow_signals
    ADD COLUMN namespace VARCHAR(255) NOT NULL DEFAULT 'default';

CREATE INDEX idx_workflow_signals_namespace
    ON workflow_signals (namespace, execution_id, signal_name, consumed_at);

CREATE TABLE dead_letter_tasks (
    dlq_id        UUID         PRIMARY KEY,
    namespace     VARCHAR(255) NOT NULL DEFAULT 'default',
    task_id       UUID         NOT NULL,
    execution_id  UUID         NOT NULL REFERENCES executions (id),
    activity_id   VARCHAR(255) NOT NULL,
    activity_type VARCHAR(255) NOT NULL,
    attempt       INT          NOT NULL,
    last_error    TEXT,
    payload       JSONB,
    failed_at     TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    replayed_at   TIMESTAMPTZ
);

CREATE INDEX idx_dlq_namespace_failed_at
    ON dead_letter_tasks (namespace, failed_at DESC);
