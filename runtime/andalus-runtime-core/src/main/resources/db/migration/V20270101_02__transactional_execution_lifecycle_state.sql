-- Versioned current-state projection used by the transactional lifecycle store.
-- The state row and its matching lifecycle event are committed in one JDBC transaction.
CREATE TABLE IF NOT EXISTS andalus_execution_lifecycle_state (
    tenant_id VARCHAR(512) NOT NULL,
    execution_id VARCHAR(512) NOT NULL,
    version BIGINT NOT NULL CHECK (version > 0),
    state_json JSONB NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_andalus_execution_lifecycle_state PRIMARY KEY (tenant_id, execution_id)
);

CREATE INDEX IF NOT EXISTS idx_andalus_execution_lifecycle_state_updated
    ON andalus_execution_lifecycle_state (tenant_id, updated_at DESC);
