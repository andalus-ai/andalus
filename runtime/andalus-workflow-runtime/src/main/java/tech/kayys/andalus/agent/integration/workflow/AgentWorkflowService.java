package tech.kayys.andalus.agent.integration.workflow;

import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import tech.kayys.andalus.agent.spi.WorkflowBackend;
import tech.kayys.andalus.agent.spi.WorkflowTypes.CreateRunRequest;
import tech.kayys.andalus.agent.spi.WorkflowTypes.RunHistory;
import tech.kayys.andalus.agent.spi.WorkflowTypes.RunResponse;
import tech.kayys.andalus.agent.spi.WorkflowTypes.RunStatus;
import tech.kayys.andalus.agent.spi.WorkflowTypes.Signal;
import tech.kayys.andalus.agent.spi.WorkflowTypes.WorkflowRun;
import tech.kayys.andalus.agent.spi.WorkflowTypes.WorkflowRunId;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Backend-neutral workflow operations for Andalus agents.
 *
 * <p>This service is the application-facing orchestration boundary. It depends
 * only on the Andalus workflow SPI; backend-specific clients and SDK response
 * types must remain inside their respective adapters.</p>
 */
@ApplicationScoped
public class AgentWorkflowService {

    private final WorkflowBackend workflowBackend;

    @Inject
    public AgentWorkflowService(WorkflowBackend workflowBackend) {
        this.workflowBackend = Objects.requireNonNull(workflowBackend, "workflowBackend");
    }

    /**
     * Creates a run and starts it only after the backend confirms creation.
     * The created run identifier is authoritative and is passed to startRun.
     */
    public Uni<RunResponse> createAndStart(
            String workflowId,
            String tenantId,
            String correlationId,
            Map<String, Object> inputs) {
        return createAndStart(workflowId, tenantId, correlationId, inputs, Map.of());
    }

    /** Creates and starts a run with distinct execution inputs and run metadata. */
    public Uni<RunResponse> createAndStart(
            String workflowId,
            String tenantId,
            String correlationId,
            Map<String, Object> inputs,
            Map<String, Object> metadata) {
        CreateRunRequest request = createRequest(workflowId, tenantId, correlationId, inputs, metadata);
        return workflowBackend.createRun(request)
                .flatMap(run -> workflowBackend.startRun(tenantId, run.runId(), Map.of()));
    }

    /** Creates a workflow run without starting it. */
    public Uni<WorkflowRun> create(
            String workflowId,
            String tenantId,
            String correlationId,
            Map<String, Object> inputs) {
        return create(workflowId, tenantId, correlationId, inputs, Map.of());
    }

    /** Creates a run with distinct execution inputs and descriptive metadata. */
    public Uni<WorkflowRun> create(
            String workflowId,
            String tenantId,
            String correlationId,
            Map<String, Object> inputs,
            Map<String, Object> metadata) {
        return workflowBackend.createRun(createRequest(
                workflowId, tenantId, correlationId, inputs, metadata));
    }

    /** Starts a previously created run. */
    public Uni<RunResponse> start(WorkflowRunId runId, Map<String, Object> inputs) {
        return workflowBackend.startRun(requireRunId(runId), inputs == null ? Map.of() : inputs);
    }

    /**
     * Starts a previously created run with an explicit tenant ownership check.
     * New tenant-scoped application code must use this overload.
     */
    public Uni<RunResponse> start(String tenantId, WorkflowRunId runId, Map<String, Object> inputs) {
        requireText(tenantId, "tenantId");
        return workflowBackend.startRun(tenantId, requireRunId(runId), inputs == null ? Map.of() : inputs);
    }

    public Uni<RunResponse> suspend(WorkflowRunId runId) {
        return workflowBackend.suspendRun(requireRunId(runId));
    }

    public Uni<RunResponse> suspend(WorkflowRunId runId, String reason) {
        return workflowBackend.suspendRun(requireRunId(runId), reason);
    }

    public Uni<RunResponse> suspend(String tenantId, WorkflowRunId runId, String reason) {
        requireText(tenantId, "tenantId");
        return workflowBackend.suspendRun(tenantId, requireRunId(runId), reason);
    }

    public Uni<RunResponse> resume(WorkflowRunId runId, Map<String, Object> inputs) {
        return workflowBackend.resumeRun(requireRunId(runId), inputs == null ? Map.of() : inputs);
    }

    public Uni<RunResponse> resume(String tenantId, WorkflowRunId runId, Map<String, Object> inputs) {
        requireText(tenantId, "tenantId");
        return workflowBackend.resumeRun(tenantId, requireRunId(runId), inputs == null ? Map.of() : inputs);
    }

    public Uni<RunResponse> cancel(WorkflowRunId runId, String reason) {
        return workflowBackend.cancelRun(requireRunId(runId), reason);
    }

    public Uni<RunResponse> cancel(String tenantId, WorkflowRunId runId, String reason) {
        requireText(tenantId, "tenantId");
        return workflowBackend.cancelRun(tenantId, requireRunId(runId), reason);
    }

    public Uni<RunResponse> signal(WorkflowRunId runId, Signal signal) {
        return workflowBackend.signalRun(requireRunId(runId), Objects.requireNonNull(signal, "signal"));
    }

    public Uni<RunResponse> signal(String tenantId, WorkflowRunId runId, Signal signal) {
        requireText(tenantId, "tenantId");
        return workflowBackend.signalRun(
                tenantId, requireRunId(runId), Objects.requireNonNull(signal, "signal"));
    }

    public Uni<RunStatus> status(WorkflowRunId runId) {
        return workflowBackend.getRunStatus(requireRunId(runId));
    }

    public Uni<RunStatus> status(String tenantId, WorkflowRunId runId) {
        requireText(tenantId, "tenantId");
        return workflowBackend.getRunStatus(tenantId, requireRunId(runId));
    }

    public Uni<RunHistory> history(WorkflowRunId runId) {
        return workflowBackend.getRunHistory(requireRunId(runId));
    }

    public Uni<RunHistory> history(String tenantId, WorkflowRunId runId) {
        requireText(tenantId, "tenantId");
        return workflowBackend.getRunHistory(tenantId, requireRunId(runId));
    }

    public Uni<List<WorkflowRun>> list(String tenantId, int page, int size) {
        requireText(tenantId, "tenantId");
        if (page < 0) {
            return Uni.createFrom().failure(new IllegalArgumentException("page must not be negative"));
        }
        if (size <= 0) {
            return Uni.createFrom().failure(new IllegalArgumentException("size must be greater than zero"));
        }
        return workflowBackend.listRuns(tenantId, page, size);
    }

    public Uni<Long> countActive(String tenantId) {
        requireText(tenantId, "tenantId");
        return workflowBackend.countActiveRuns(tenantId);
    }

    private static CreateRunRequest createRequest(
            String workflowId,
            String tenantId,
            String correlationId,
            Map<String, Object> inputs,
            Map<String, Object> metadata) {
        requireText(workflowId, "workflowId");
        requireText(tenantId, "tenantId");
        return new CreateRunRequest(
                workflowId,
                tenantId,
                correlationId,
                immutableCopy(inputs),
                immutableCopy(metadata));
    }

    private static Map<String, Object> immutableCopy(Map<String, Object> values) {
        return values == null
                ? Map.of()
                : Collections.unmodifiableMap(new HashMap<>(values));
    }

    private static WorkflowRunId requireRunId(WorkflowRunId runId) {
        Objects.requireNonNull(runId, "runId");
        requireText(runId.id(), "runId");
        return runId;
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
    }
}
