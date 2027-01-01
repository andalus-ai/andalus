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

    /**
     * Internal namespace used only by implementations to isolate calls through
     * the legacy tenantless API. It is not a valid tenant identifier.
     */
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

    /** Tenant-aware methods must never route a tenant into the legacy namespace. */
    default void record(String tenantId, ExecutionEvent event) {
        requireTenantId(tenantId);
        throw new UnsupportedOperationException("Tenant-scoped event writes are not supported");
    }

    default List<ExecutionEvent> events(String tenantId, String executionId) {
        requireTenantId(tenantId);
        throw new UnsupportedOperationException("Tenant-scoped event reads are not supported");
    }

    default List<ExecutionEvent> events(String tenantId, String executionId, ExecutionEventType type) {
        requireTenantId(tenantId);
        throw new UnsupportedOperationException("Tenant-scoped event reads are not supported");
    }

    default Optional<ExecutionMetrics> metrics(String tenantId, String executionId) {
        requireTenantId(tenantId);
        throw new UnsupportedOperationException("Tenant-scoped event metrics are not supported");
    }

    default void purge(String tenantId, String executionId) {
        requireTenantId(tenantId);
        throw new UnsupportedOperationException("Tenant-scoped event purge is not supported");
    }

    private static void requireTenantId(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("tenantId cannot be blank");
        }
        if (LEGACY_TENANT_ID.equals(tenantId)) {
            throw new IllegalArgumentException("tenantId is reserved for the legacy ledger namespace");
        }
    }
}
