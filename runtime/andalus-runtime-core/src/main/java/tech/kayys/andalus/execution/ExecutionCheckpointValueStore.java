package tech.kayys.andalus.execution;

import java.util.List;
import java.util.Optional;
import tech.kayys.andalus.execution.snapshot.ExecutionCheckpointEnvelopeCodec.ExecutionCheckpointValue;

/**
 * Persistence-facing repository for versioned checkpoint values.
 *
 * <p>Implementations own transactions, uniqueness, retention and durable storage.
 * They must preserve insertion order within an execution's history.</p>
 */
public interface ExecutionCheckpointValueStore {
    void save(ExecutionCheckpointValue checkpoint);

    Optional<ExecutionCheckpointValue> loadLatest(String executionId);

    Optional<ExecutionCheckpointValue> load(
            String executionId, String checkpointId);

    List<ExecutionCheckpointValue> history(String executionId);

    void delete(String executionId);

    default void save(String tenantId, ExecutionCheckpointValue checkpoint) {
        if (ExecutionCheckpointStore.LEGACY_TENANT_ID.equals(tenantId)) {
            save(checkpoint);
            return;
        }
        throw new UnsupportedOperationException("Tenant-scoped checkpoint writes are not supported by this store");
    }

    default Optional<ExecutionCheckpointValue> loadLatest(String tenantId, String executionId) {
        if (ExecutionCheckpointStore.LEGACY_TENANT_ID.equals(tenantId)) return loadLatest(executionId);
        throw new UnsupportedOperationException("Tenant-scoped checkpoint reads are not supported by this store");
    }

    default Optional<ExecutionCheckpointValue> load(
            String tenantId, String executionId, String checkpointId) {
        if (ExecutionCheckpointStore.LEGACY_TENANT_ID.equals(tenantId)) return load(executionId, checkpointId);
        throw new UnsupportedOperationException("Tenant-scoped checkpoint reads are not supported by this store");
    }

    default List<ExecutionCheckpointValue> history(String tenantId, String executionId) {
        if (ExecutionCheckpointStore.LEGACY_TENANT_ID.equals(tenantId)) return history(executionId);
        throw new UnsupportedOperationException("Tenant-scoped checkpoint history is not supported by this store");
    }

    default void delete(String tenantId, String executionId) {
        if (ExecutionCheckpointStore.LEGACY_TENANT_ID.equals(tenantId)) {
            delete(executionId);
            return;
        }
        throw new UnsupportedOperationException("Tenant-scoped checkpoint deletion is not supported by this store");
    }
}
