-- Phase 6: Activity type descriptions and AI audit logging

CREATE TABLE activity_types (
    namespace   VARCHAR(255) NOT NULL REFERENCES namespaces (name),
    type        VARCHAR(255) NOT NULL,
    description TEXT,
    updated_at  TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    PRIMARY KEY (namespace, type)
);

CREATE TABLE ai_audit_logs (
    id             UUID         PRIMARY KEY,
    username       VARCHAR(255) NOT NULL,
    namespace      VARCHAR(255) NOT NULL,
    feature        VARCHAR(64)  NOT NULL,
    prompt_version VARCHAR(64)  NOT NULL,
    status         VARCHAR(32)  NOT NULL,
    input_tokens   INT          NOT NULL DEFAULT 0,
    output_tokens  INT          NOT NULL DEFAULT 0,
    latency_ms     BIGINT       NOT NULL DEFAULT 0,
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_ai_audit_ns_created
    ON ai_audit_logs (namespace, created_at DESC);
