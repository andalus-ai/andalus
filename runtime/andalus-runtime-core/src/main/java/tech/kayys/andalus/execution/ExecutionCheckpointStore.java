package tech.kayys.andalus.execution;

import java.util.List;
import java.util.Optional;

/**
 * Durable lifecycle checkpoint repository.
 *
 * <p>This is separate from the existing AgentContext-oriented
 * {@link CheckpointStore} so existing integrations remain compatible.</p>
 */
public interface ExecutionCheckpointStore {

    void save(ExecutionCheckpoint checkpoint);

    Optional<ExecutionCheckpoint> load(String executionId);

    Optional<ExecutionCheckpoint> load(
        String executionId,
        ExecutionCheckpointId checkpointId
    );

    List<ExecutionCheckpoint> history(String executionId);

    void delete(String executionId);

    /** Reserved namespace used only by deprecated tenantless compatibility methods. */
    String LEGACY_TENANT_ID = "__andalus_legacy_single_tenant__";

    default void save(String tenantId, ExecutionCheckpoint checkpoint) {
        if (LEGACY_TENANT_ID.equals(tenantId)) {
            save(checkpoint);
            return;
        }
        throw new UnsupportedOperationException("Tenant-scoped checkpoint writes are not supported by this store");
    }

    default Optional<ExecutionCheckpoint> load(String tenantId, String executionId) {
        if (LEGACY_TENANT_ID.equals(tenantId)) return load(executionId);
        throw new UnsupportedOperationException("Tenant-scoped checkpoint reads are not supported by this store");
    }

    default Optional<ExecutionCheckpoint> load(
            String tenantId, String executionId, ExecutionCheckpointId checkpointId) {
        if (LEGACY_TENANT_ID.equals(tenantId)) return load(executionId, checkpointId);
        throw new UnsupportedOperationException("Tenant-scoped checkpoint reads are not supported by this store");
    }

    default List<ExecutionCheckpoint> history(String tenantId, String executionId) {
        if (LEGACY_TENANT_ID.equals(tenantId)) return history(executionId);
        throw new UnsupportedOperationException("Tenant-scoped checkpoint history is not supported by this store");
    }

    default void delete(String tenantId, String executionId) {
        if (LEGACY_TENANT_ID.equals(tenantId)) {
            delete(executionId);
            return;
        }
        throw new UnsupportedOperationException("Tenant-scoped checkpoint deletion is not supported by this store");
    }
}
