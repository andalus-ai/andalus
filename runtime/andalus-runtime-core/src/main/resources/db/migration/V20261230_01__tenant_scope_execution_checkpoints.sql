-- Existing checkpoint rows are isolated in a reserved compatibility namespace.
-- Ownership is never inferred from historical JSONB payloads.
ALTER TABLE andalus_execution_checkpoints ADD COLUMN IF NOT EXISTS tenant_id VARCHAR(512);
UPDATE andalus_execution_checkpoints SET tenant_id='__andalus_legacy_single_tenant__' WHERE tenant_id IS NULL;
ALTER TABLE andalus_execution_checkpoints ALTER COLUMN tenant_id SET NOT NULL;
ALTER TABLE andalus_execution_checkpoints DROP CONSTRAINT IF EXISTS uq_andalus_execution_checkpoint;
ALTER TABLE andalus_execution_checkpoints ADD CONSTRAINT uq_andalus_execution_checkpoint UNIQUE(tenant_id,execution_id,checkpoint_id);
DROP INDEX IF EXISTS idx_andalus_execution_checkpoints_history;
DROP INDEX IF EXISTS idx_andalus_execution_checkpoints_latest;
CREATE INDEX idx_andalus_execution_checkpoints_history ON andalus_execution_checkpoints(tenant_id,execution_id,checkpoint_order ASC);
CREATE INDEX idx_andalus_execution_checkpoints_latest ON andalus_execution_checkpoints(tenant_id,execution_id,checkpoint_order DESC);
