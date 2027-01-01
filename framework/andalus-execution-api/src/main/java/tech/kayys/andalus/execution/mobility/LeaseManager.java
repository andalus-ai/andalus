package tech.kayys.andalus.execution.mobility;

import java.time.Duration;
import java.util.Optional;

/**
 * Manages distributed execution leases and generation-based fencing tokens.
 */
public interface LeaseManager {

    /**
     * Acquire a lease for the given execution and holder.
     */
    ExecutionLease acquireLease(String executionId, String holderId, Duration duration);

    /**
     * Renew an existing lease.
     */
    boolean renewLease(String executionId, String holderId, Duration duration);

    /**
     * Release a lease held by a runtime.
     */
    void releaseLease(String executionId, String holderId);

    /**
     * Validate that a fencing token belongs to the currently active, unexpired lease.\n     * A token becomes invalid immediately when its lease is released or expires.
     */
    boolean validateToken(String executionId, FencingToken token);

    /**
     * Get the current fencing token for an execution.
     */
    Optional<FencingToken> currentToken(String executionId);

    /**
     * Get the active lease for an execution if present.
     */
    Optional<ExecutionLease> getLease(String executionId);
    /**
     * Tenant-scoped lease acquisition. Implementations must partition lease ownership
     * and fencing generations by both tenant and execution.
     *
     * <p>The default deliberately fails closed; it never delegates to the legacy
     * executionId-only method.</p>
     */
    default ExecutionLease acquireLease(String tenantId, String executionId, String holderId, Duration duration) {
        requireTenantExecution(tenantId, executionId);
        throw new UnsupportedOperationException("This lease manager does not support tenant-scoped leases");
    }

    default boolean renewLease(String tenantId, String executionId, String holderId, Duration duration) {
        requireTenantExecution(tenantId, executionId);
        throw new UnsupportedOperationException("This lease manager does not support tenant-scoped leases");
    }

    default void releaseLease(String tenantId, String executionId, String holderId) {
        requireTenantExecution(tenantId, executionId);
        throw new UnsupportedOperationException("This lease manager does not support tenant-scoped leases");
    }

    default boolean validateToken(String tenantId, String executionId, FencingToken token) {
        requireTenantExecution(tenantId, executionId);
        throw new UnsupportedOperationException("This lease manager does not support tenant-scoped fencing validation");
    }

    default Optional<FencingToken> currentToken(String tenantId, String executionId) {
        requireTenantExecution(tenantId, executionId);
        throw new UnsupportedOperationException("This lease manager does not support tenant-scoped leases");
    }

    default Optional<ExecutionLease> getLease(String tenantId, String executionId) {
        requireTenantExecution(tenantId, executionId);
        throw new UnsupportedOperationException("This lease manager does not support tenant-scoped leases");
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
