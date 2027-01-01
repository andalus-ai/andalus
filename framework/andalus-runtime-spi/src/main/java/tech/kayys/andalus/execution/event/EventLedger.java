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

    String LEGACY_TENANT_ID = "__andalus_legacy__";
    int MAX_PAGE_SIZE = 200;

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

    /**
     * Reads at most {@code limit} events after the opaque append-position cursor.
     * Implementations must apply tenant and execution filters before pagination.
     */
    default ExecutionEventPage page(String tenantId, String executionId, String cursor, int limit) {
        requireTenantId(tenantId);
        requireExecutionId(executionId);
        requirePageSize(limit);
        throw new UnsupportedOperationException("Bounded tenant-scoped event history is not supported");
    }

    /**
     * Whether this ledger survives process restart and is suitable as durable
     * audit history. Process-local implementations must return {@code false}.
     */
    default boolean durable() {
        return false;
    }

    static void requirePageSize(int limit) {
        if (limit < 1 || limit > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException("page size must be between 1 and " + MAX_PAGE_SIZE);
        }
    }

    private static void requireExecutionId(String executionId) {
        if (executionId == null || executionId.isBlank()) {
            throw new IllegalArgumentException("executionId cannot be blank");
        }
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
