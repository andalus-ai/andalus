package tech.kayys.andalus.agent.spi;

import io.smallrye.mutiny.Uni;
import java.util.Map;

/**
 * Backend-agnostic workflow interface.
 */
public interface WorkflowBackend {

    String name();
    String version();

    Uni<WorkflowTypes.WorkflowRun> createRun(WorkflowTypes.CreateRunRequest request);
    Uni<WorkflowTypes.RunResponse> startRun(WorkflowTypes.WorkflowRunId runId, Map<String, Object> inputs);
    Uni<WorkflowTypes.RunResponse> suspendRun(WorkflowTypes.WorkflowRunId runId);

    /**
     * Suspends a run with an optional audit reason.
     *
     * <p>The original overload remains the compatibility entry point. Backends
     * that can persist a caller-provided reason should override this method.
     * The default fails explicitly rather than silently discarding the reason.</p>
     *
     * @param runId run to suspend
     * @param reason non-blank reason recorded for the suspension
     * @return authoritative run response after suspension
     */
    default Uni<WorkflowTypes.RunResponse> suspendRun(
            WorkflowTypes.WorkflowRunId runId,
            String reason) {
        if (reason == null || reason.isBlank()) {
            return Uni.createFrom().failure(
                    new IllegalArgumentException("reason must not be blank"));
        }
        return Uni.createFrom().failure(new UnsupportedOperationException(
                "This workflow backend does not support suspension reasons"));
    }
    Uni<WorkflowTypes.RunResponse> resumeRun(WorkflowTypes.WorkflowRunId runId, Map<String, Object> inputs);
    Uni<WorkflowTypes.RunResponse> cancelRun(WorkflowTypes.WorkflowRunId runId, String reason);
    Uni<WorkflowTypes.RunResponse> signalRun(WorkflowTypes.WorkflowRunId runId, WorkflowTypes.Signal signal);
    Uni<WorkflowTypes.RunHistory> getRunHistory(WorkflowTypes.WorkflowRunId runId);
    Uni<WorkflowTypes.RunStatus> getRunStatus(WorkflowTypes.WorkflowRunId runId);

    /**
     * Starts a run only when the backend can enforce the supplied tenant scope.
     * The default fails closed rather than delegating to the legacy run-ID-only method.
     */
    default Uni<WorkflowTypes.RunResponse> startRun(
            String tenantId,
            WorkflowTypes.WorkflowRunId runId,
            Map<String, Object> inputs) {
        return tenantBoundOperationUnsupported("start");
    }

    /** Tenant-bound suspension; adapters must verify run ownership before mutation. */
    default Uni<WorkflowTypes.RunResponse> suspendRun(
            String tenantId,
            WorkflowTypes.WorkflowRunId runId,
            String reason) {
        return tenantBoundOperationUnsupported("suspend");
    }

    /** Tenant-bound resume; adapters must verify run ownership before mutation. */
    default Uni<WorkflowTypes.RunResponse> resumeRun(
            String tenantId,
            WorkflowTypes.WorkflowRunId runId,
            Map<String, Object> inputs) {
        return tenantBoundOperationUnsupported("resume");
    }

    /** Tenant-bound cancellation; adapters must verify run ownership before mutation. */
    default Uni<WorkflowTypes.RunResponse> cancelRun(
            String tenantId,
            WorkflowTypes.WorkflowRunId runId,
            String reason) {
        return tenantBoundOperationUnsupported("cancel");
    }

    /** Tenant-bound signal delivery; adapters must verify run ownership before mutation. */
    default Uni<WorkflowTypes.RunResponse> signalRun(
            String tenantId,
            WorkflowTypes.WorkflowRunId runId,
            WorkflowTypes.Signal signal) {
        return tenantBoundOperationUnsupported("signal");
    }

    /** Tenant-bound history lookup; adapters must not return another tenant's history. */
    default Uni<WorkflowTypes.RunHistory> getRunHistory(
            String tenantId,
            WorkflowTypes.WorkflowRunId runId) {
        return tenantBoundOperationUnsupported("history");
    }

    /** Tenant-bound status lookup; adapters must not return another tenant's status. */
    default Uni<WorkflowTypes.RunStatus> getRunStatus(
            String tenantId,
            WorkflowTypes.WorkflowRunId runId) {
        return tenantBoundOperationUnsupported("status");
    }

    private static <T> Uni<T> tenantBoundOperationUnsupported(String operation) {
        return Uni.createFrom().failure(new UnsupportedOperationException(
                "Tenant-bound workflow " + operation
                        + " is not supported by this backend; refusing unscoped run-ID access"));
    }
    /**
     * Lists the first page of workflow runs for a tenant.
     *
     * @param tenantId tenant whose runs are queried
     * @param limit maximum number of runs in the page
     * @return the first page of matching runs
     */
    Uni<java.util.List<WorkflowTypes.WorkflowRun>> listRuns(String tenantId, int limit);

    /**
     * Lists a page of workflow runs for a tenant using zero-based page numbering.
     *
     * <p>The page size is a maximum, not a promise that a full page exists.
     * This method returns only the requested page; it does not imply a total
     * count or a stable ordering unless the backend documents one.</p>
     *
     * <p>The default preserves compatibility for existing backend implementations
     * that only support first-page queries. Such implementations fail explicitly
     * for later pages instead of silently returning page zero.</p>
     *
     * @param tenantId tenant whose runs are queried
     * @param page zero-based page index
     * @param size maximum number of runs in the page
     * @return the requested page of matching runs
     */
    default Uni<java.util.List<WorkflowTypes.WorkflowRun>> listRuns(
            String tenantId,
            int page,
            int size) {
        if (page < 0) {
            return Uni.createFrom().failure(
                    new IllegalArgumentException("page must not be negative"));
        }
        if (size <= 0) {
            return Uni.createFrom().failure(
                    new IllegalArgumentException("size must be greater than zero"));
        }
        if (page != 0) {
            return Uni.createFrom().failure(new UnsupportedOperationException(
                    "This workflow backend supports only the first page"));
        }
        return listRuns(tenantId, size);
    }

    /**
     * Counts active workflow runs within the supplied tenant.
     *
     * <p>This is an additive capability so existing backend implementations remain
     * source-compatible. Backends that cannot provide an authoritative,
     * tenant-scoped count must fail explicitly rather than return a misleading
     * zero.</p>
     *
     * @param tenantId tenant whose active runs should be counted
     * @return the authoritative active-run count for that tenant
     */
    default Uni<Long> countActiveRuns(String tenantId) {
        return Uni.createFrom().failure(new UnsupportedOperationException(
                "Tenant-scoped active run counting is not supported by this workflow backend"));
    }

    /**
     * Reports whether this backend adapter is locally initialized and ready to
     * accept operations.
     *
     * <p>This is a lifecycle/readiness signal, not a remote liveness probe.
     * A {@code true} result does not guarantee that the backing workflow service
     * is reachable or operational. A backend that can perform a remote health
     * check should expose that through a separate asynchronous health contract;
     * implementations must not perform blocking network I/O in this method.</p>
     *
     * @return {@code true} when the adapter is initialized and ready to accept
     *         operations; {@code false} otherwise
     */
    boolean isHealthy();
    WorkflowTypes.WorkflowCapabilities capabilities();

    default void initialize(Map<String, Object> config) {}
    default void shutdown() {}
}
