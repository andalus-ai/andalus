package tech.kayys.andalus.execution.event;

import java.util.List;
import java.util.Optional;

/**
 * Append-only event ledger for the Execution Kernel.
 *
 * <p>Tenant-aware methods are the preferred contract for runtime execution.
 * Legacy tenantless methods remain for source compatibility and must not be
 * exposed through tenant-scoped queries.</p>
 */
public interface EventLedger {

    /** Reserved namespace for callers that still use the legacy API. */
    String LEGACY_TENANT_ID = "__andalus_legacy__";

    /** Appends an event in the isolated legacy namespace. */
    void record(ExecutionEvent event);

    /** Returns legacy-namespace events for an execution, ordered by sequence. */
    List<ExecutionEvent> events(String executionId);

    /** Returns legacy-namespace events of a specific type. */
    List<ExecutionEvent> events(String executionId, ExecutionEventType type);

    /** Returns legacy-namespace metrics. */
    Optional<ExecutionMetrics> metrics(String executionId);

    /** Purges legacy-namespace data for an execution. */
    void purge(String executionId);

    /** Returns the total event count across all namespaces. */
    long totalEventCount();

    /**
     * Appends an event under an explicitly trusted tenant.
     *
     * <p>The default is intentionally fail-closed: an implementation that has
     * not implemented tenant isolation must not silently fall back to the
     * legacy namespace.</p>
     */
    default void record(String tenantId, ExecutionEvent event) {
        requireTenantId(tenantId);
        if (LEGACY_TENANT_ID.equals(tenantId)) {
            record(event);
            return;
        }
        throw new UnsupportedOperationException("Tenant-scoped event writes are not supported");
    }

    /** Tenant-isolated events, ordered by implementation-defined append order. */
    default List<ExecutionEvent> events(String tenantId, String executionId) {
        requireTenantId(tenantId);
        if (LEGACY_TENANT_ID.equals(tenantId)) return events(executionId);
        throw new UnsupportedOperationException("Tenant-scoped event reads are not supported");
    }

    /** Tenant-isolated events filtered by type. */
    default List<ExecutionEvent> events(String tenantId, String executionId, ExecutionEventType type) {
        requireTenantId(tenantId);
        if (LEGACY_TENANT_ID.equals(tenantId)) return events(executionId, type);
        throw new UnsupportedOperationException("Tenant-scoped event reads are not supported");
    }

    /** Tenant-isolated metrics. */
    default Optional<ExecutionMetrics> metrics(String tenantId, String executionId) {
        requireTenantId(tenantId);
        if (LEGACY_TENANT_ID.equals(tenantId)) return metrics(executionId);
        throw new UnsupportedOperationException("Tenant-scoped event metrics are not supported");
    }

    /** Purges only the specified tenant's execution data. */
    default void purge(String tenantId, String executionId) {
        requireTenantId(tenantId);
        if (LEGACY_TENANT_ID.equals(tenantId)) {
            purge(executionId);
            return;
        }
        throw new UnsupportedOperationException("Tenant-scoped event purge is not supported");
    }

    private static void requireTenantId(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("tenantId cannot be blank");
        }
    }
}
