-- Durable append-only lifecycle checkpoints.
-- checkpoint_order is the authoritative insertion order across runtime instances;
-- created_at is retained as domain metadata and is not used to break ordering ties.
CREATE TABLE IF NOT EXISTS andalus_execution_checkpoints (
    checkpoint_order BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    execution_id     VARCHAR(512) NOT NULL,
    checkpoint_id    VARCHAR(512) NOT NULL,
    schema_version    INTEGER NOT NULL CHECK (schema_version > 0),
    created_at        TIMESTAMPTZ NOT NULL,
    checkpoint_json   JSONB NOT NULL,
    CONSTRAINT uq_andalus_execution_checkpoint
        UNIQUE (execution_id, checkpoint_id)
);

CREATE INDEX IF NOT EXISTS idx_andalus_execution_checkpoints_history
    ON andalus_execution_checkpoints (execution_id, checkpoint_order ASC);

CREATE INDEX IF NOT EXISTS idx_andalus_execution_checkpoints_latest
    ON andalus_execution_checkpoints (execution_id, checkpoint_order DESC);
