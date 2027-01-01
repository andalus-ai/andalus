-- Append-only execution events with database-assigned per-execution order.
-- PostgresEventLedger serializes writers for each tenant/execution pair.
CREATE TABLE IF NOT EXISTS andalus_execution_events (
    event_order BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id VARCHAR(512) NOT NULL,
    execution_id VARCHAR(512) NOT NULL,
    event_id VARCHAR(128) NOT NULL,
    event_sequence BIGINT NOT NULL,
    occurred_at_epoch_second BIGINT NOT NULL,\n    occurred_at_nano INTEGER NOT NULL CHECK (occurred_at_nano BETWEEN 0 AND 999999999),
    event_type VARCHAR(80) NOT NULL,
    actor VARCHAR(512),
    payload JSONB NOT NULL DEFAULT '{}'::jsonb,
    correlation_id VARCHAR(512),
    CONSTRAINT uq_andalus_execution_event_identity UNIQUE (tenant_id, execution_id, event_id)
);

CREATE INDEX IF NOT EXISTS idx_andalus_execution_events_history
    ON andalus_execution_events (tenant_id, execution_id, event_order ASC);
CREATE INDEX IF NOT EXISTS idx_andalus_execution_events_type
    ON andalus_execution_events (tenant_id, execution_id, event_type, event_order ASC);
