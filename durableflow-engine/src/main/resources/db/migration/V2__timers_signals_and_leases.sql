-- Phase 2: Leases, Durable Timers, Signals, and Child Workflows

ALTER TABLE tasks
    ADD COLUMN lease_owner      VARCHAR(255),
    ADD COLUMN lease_expires_at TIMESTAMPTZ,
    ADD COLUMN heartbeat_at     TIMESTAMPTZ,
    ADD COLUMN available_at     TIMESTAMPTZ NOT NULL DEFAULT NOW();

CREATE INDEX idx_tasks_expired_leases
    ON tasks (lease_expires_at)
    WHERE status = 'RUNNING';

CREATE INDEX idx_tasks_pending_available
    ON tasks (activity_type, available_at ASC, scheduled_at ASC)
    WHERE status = 'PENDING';

CREATE TABLE durable_timers (
    timer_id     UUID         PRIMARY KEY,
    execution_id UUID         NOT NULL REFERENCES executions (id),
    activity_id  VARCHAR(255) NOT NULL,
    fire_at      TIMESTAMPTZ  NOT NULL,
    status       VARCHAR(32)  NOT NULL,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_durable_timers_status_fire_at
    ON durable_timers (status, fire_at);

CREATE INDEX idx_durable_timers_execution
    ON durable_timers (execution_id);

CREATE TABLE workflow_signals (
    signal_id   UUID         PRIMARY KEY,
    execution_id UUID        NOT NULL REFERENCES executions (id),
    signal_name VARCHAR(255) NOT NULL,
    payload     JSONB,
    received_at TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    consumed_at TIMESTAMPTZ
);

CREATE INDEX idx_workflow_signals_lookup
    ON workflow_signals (execution_id, signal_name, consumed_at);

ALTER TABLE executions
    ADD COLUMN parent_execution_id UUID REFERENCES executions (id),
    ADD COLUMN parent_activity_id  VARCHAR(255);

CREATE INDEX idx_executions_parent
    ON executions (parent_execution_id)
    WHERE parent_execution_id IS NOT NULL;
