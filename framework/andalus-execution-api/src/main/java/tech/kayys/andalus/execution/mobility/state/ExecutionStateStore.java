package tech.kayys.andalus.execution.mobility.state;

import tech.kayys.andalus.execution.mobility.ExecutionDurableState;
import tech.kayys.andalus.execution.mobility.FencingToken;

import java.util.Optional;

/**
 * Authoritative durable source of execution state in the Andalus State Plane.
 */
public interface ExecutionStateStore {

    /**
     * Load current durable state for an execution.
     */
    Optional<ExecutionDurableState> load(String executionId);

    /**
     * Save updated state guarded by a fencing token and optimistic sequence checks.
     */
    void save(ExecutionDurableState state, FencingToken fencingToken);

    /**
     * Get current version sequence of an execution.
     */
    long version(String executionId);
    /**
     * Tenant-scoped state lookup. The tenant is part of the storage key and query
     * predicate; implementations must not fall back to the global overload.
     */
    default Optional<ExecutionDurableState> load(String tenantId, String executionId) {
        requireTenantExecution(tenantId, executionId);
        throw new UnsupportedOperationException("This execution state store does not support tenant-scoped reads");
    }

    /**
     * Tenant-scoped state write. Implementations must verify that the state identity
     * matches its execution key and validate the fencing token within this tenant.
     */
    default void save(String tenantId, ExecutionDurableState state, FencingToken fencingToken) {
        if (tenantId == null || tenantId.isBlank() || !tenantId.equals(tenantId.trim())) {
            throw new IllegalArgumentException("tenantId must be non-blank and trimmed");
        }
        if (state == null) {
            throw new IllegalArgumentException("state cannot be null");
        }
        throw new UnsupportedOperationException("This execution state store does not support tenant-scoped writes");
    }

    default long version(String tenantId, String executionId) {
        requireTenantExecution(tenantId, executionId);
        throw new UnsupportedOperationException("This execution state store does not support tenant-scoped versions");
    }

    private static void requireTenantExecution(String tenantId, String executionId) {
        if (tenantId == null || tenantId.isBlank() || !tenantId.equals(tenantId.trim())) {
            throw new IllegalArgumentException("tenantId must be non-blank and trimmed");
        }
        if (executionId == null || executionId.isBlank() || !executionId.equals(executionId.trim())) {
            throw new IllegalArgumentException("executionId must be non-blank and trimmed");
        }
    }

}
