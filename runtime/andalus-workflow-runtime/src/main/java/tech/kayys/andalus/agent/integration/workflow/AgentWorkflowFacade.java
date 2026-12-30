package tech.kayys.andalus.agent.integration.workflow;

import io.quarkus.arc.log.LoggerName;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.jboss.logging.Logger;
import tech.kayys.andalus.agent.core.memory.AgentMemoryService;
import tech.kayys.andalus.agent.spi.WorkflowTypes.RunResponse;
import tech.kayys.andalus.agent.spi.WorkflowTypes.RunStatus;
import tech.kayys.andalus.agent.spi.WorkflowTypes.Signal;
import tech.kayys.andalus.agent.spi.WorkflowTypes.WorkflowRun;
import tech.kayys.andalus.agent.spi.WorkflowTypes.WorkflowRunId;

import java.time.Instant;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Agent-aware workflow operations built on Andalus workflow contracts.
 *
 * <p>This facade owns agent attribution, memory enrichment and tenant resolution.
 * It deliberately has no dependency on a concrete workflow backend or SDK.</p>
 */
@ApplicationScoped
public class AgentWorkflowFacade {

    @LoggerName("tech.kayys.andalus.agent.workflow")
    Logger logger;

    private final AgentWorkflowService workflowService;
    private final AgentMemoryService memoryService;
    private final WorkflowTenantContext tenantContext;

    @Inject
    public AgentWorkflowFacade(
            AgentWorkflowService workflowService,
            AgentMemoryService memoryService,
            WorkflowTenantContext tenantContext) {
        this.workflowService = Objects.requireNonNull(workflowService, "workflowService");
        this.memoryService = Objects.requireNonNull(memoryService, "memoryService");
        this.tenantContext = Objects.requireNonNull(tenantContext, "tenantContext");
    }

    /**
     * Creates and starts a workflow with agent attribution and best-effort memory context.
     * Memory failures do not prevent workflow execution or change its result.
     */
    public Uni<RunResponse> createAndStart(
            String agentId,
            String workflowId,
            Map<String, Object> inputs) {
        requireAgentId(agentId);
        requireWorkflowId(workflowId);
        String tenantId = requireTenantId();
        Map<String, Object> enrichedInputs = new HashMap<>(inputs == null ? Map.of() : inputs);
        enrichedInputs.put("_agentId", agentId);
        String initiatedAt = Instant.now().toString();
        enrichedInputs.put("_initiatedAt", initiatedAt);

        return memoryService.getContextPrompt(agentId, 5)
                .map(context -> {
                    enrichedInputs.put("_agentContext", context);
                    return enrichedInputs;
                })
                .onFailure().recoverWithItem(failure -> {
                    logger.warnf("Could not enrich workflow with agent memory for %s", agentId);
                    return enrichedInputs;
                })
                .flatMap(finalInputs -> workflowService.createAndStart(
                        workflowId,
                        tenantId,
                        null,
                        finalInputs,
                        Map.of("agentId", agentId, "initiatedAt", initiatedAt)))
                .flatMap(response -> storeWorkflowInMemory(agentId, response).replaceWith(response))
                .onFailure().invoke(failure ->
                        logger.errorf(failure, "Failed to create workflow run for agent %s", agentId));
    }

    /** Creates a run without starting it, preserving agent attribution separately from inputs. */
    public Uni<WorkflowRun> create(
            String agentId,
            String workflowId,
            Map<String, Object> inputs) {
        requireAgentId(agentId);
        requireWorkflowId(workflowId);
        Map<String, Object> enrichedInputs = new HashMap<>(inputs == null ? Map.of() : inputs);
        String createdAt = Instant.now().toString();
        enrichedInputs.put("_agentId", agentId);
        enrichedInputs.put("_createdAt", createdAt);
        return workflowService.create(
                workflowId,
                requireTenantId(),
                null,
                enrichedInputs,
                Map.of("agentId", agentId, "createdAt", createdAt));
    }

    public Uni<RunResponse> start(WorkflowRunId runId, Map<String, Object> inputs) {
        return workflowService.start(requireTenantScopedRunId(runId), inputs);
    }

    public Uni<RunStatus> status(WorkflowRunId runId) {
        return workflowService.status(requireTenantScopedRunId(runId));
    }

    public Uni<tech.kayys.andalus.agent.spi.WorkflowTypes.RunHistory> history(WorkflowRunId runId) {
        return workflowService.history(requireTenantScopedRunId(runId));
    }

    public Uni<RunResponse> suspend(WorkflowRunId runId, String reason) {
        return workflowService.suspend(requireTenantScopedRunId(runId), reason);
    }

    public Uni<RunResponse> resume(WorkflowRunId runId, Map<String, Object> resumeData) {
        return workflowService.resume(requireTenantScopedRunId(runId), resumeData);
    }

    public Uni<RunResponse> cancel(WorkflowRunId runId, String reason) {
        return workflowService.cancel(requireTenantScopedRunId(runId), reason);
    }

    public Uni<RunResponse> signal(WorkflowRunId runId, String signalName, Map<String, Object> signalData) {
        if (signalName == null || signalName.isBlank()) {
            return Uni.createFrom().failure(new IllegalArgumentException("signalName must not be blank"));
        }
        return workflowService.signal(
                requireTenantScopedRunId(runId),
                new Signal(signalName, signalData == null
                        ? Map.of()
                        : Collections.unmodifiableMap(new HashMap<>(signalData))));
    }

    public Uni<Long> countActive() {
        final String tenantId;
        try {
            tenantId = requireTenantId();
        } catch (RuntimeException failure) {
            return Uni.createFrom().failure(failure);
        }
        return workflowService.countActive(tenantId)
                .onFailure().invoke(failure ->
                        logger.errorf(failure, "Failed to get active workflow count for tenant %s", tenantId));
    }

    /**
     * Preserves the historical bounded metric window: the first 100 tenant runs.
     * This is a windowed estimate, not a complete lifetime aggregate.
     */
    public Uni<AgentWorkflowMetrics> metrics(String agentId) {
        if (agentId == null || agentId.isBlank()) {
            return Uni.createFrom().failure(new IllegalArgumentException("agentId must not be blank"));
        }
        final String tenantId;
        try {
            tenantId = requireTenantId();
        } catch (RuntimeException failure) {
            return Uni.createFrom().failure(failure);
        }

        return workflowService.list(tenantId, 0, 100)
                .map(runs -> runs.stream()
                        .filter(run -> agentId.equals(agentMarker(run)))
                        .toList())
                .map(runs -> {
                    int completedRuns = (int) runs.stream()
                            .filter(run -> run.status() != null
                                    && "COMPLETED".equalsIgnoreCase(run.status().state()))
                            .count();
                    int failedRuns = (int) runs.stream()
                            .filter(run -> run.status() != null
                                    && "FAILED".equalsIgnoreCase(run.status().state()))
                            .count();
                    double averageDurationMs = runs.stream()
                            .mapToLong(run -> run.status() == null ? 0 : run.status().durationMs())
                            .average()
                            .orElse(0.0);
                    double successRate = runs.isEmpty() ? 0.0 : (double) completedRuns / runs.size();
                    return new AgentWorkflowMetrics(
                            runs.size(), completedRuns, failedRuns, averageDurationMs, successRate);
                })
                .onFailure().invoke(failure ->
                        logger.errorf(failure, "Could not calculate metrics for agent %s", agentId));
    }

    private Uni<Void> storeWorkflowInMemory(String agentId, RunResponse response) {
        RunStatus status = response.status();
        String message = String.format(
                "Workflow '%s' executed by agent. RunId: %s. Status: %s. Duration: %dms",
                response.workflowId(),
                response.runId(),
                status == null ? "unknown" : status.state(),
                response.durationMs());
        return memoryService.storeInteraction(
                        agentId, null, null,
                        "Workflow execution: " + response.workflowId(),
                        message)
                .onFailure().recoverWithItem((Void) null);
    }

    private String requireTenantId() {
        if (tenantContext == null) {
            throw new IllegalStateException("No WorkflowTenantContext is available for agent workflow operations");
        }
        String tenantId = tenantContext.requireTenantId();
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalStateException("WorkflowTenantContext returned a blank tenant identifier");
        }
        return tenantId;
    }

    /**
     * Requires an authenticated tenant before accepting run-ID operations.
     *
     * <p>The current WorkflowBackend lifecycle SPI does not carry tenantId;
     * backend-level tenant binding remains an explicit follow-up requirement.</p>
     */
    private WorkflowRunId requireTenantScopedRunId(WorkflowRunId runId) {
        requireTenantId();
        return requireRunId(runId);
    }

    private static WorkflowRunId requireRunId(WorkflowRunId runId) {
        if (runId == null || runId.id() == null || runId.id().isBlank()) {
            throw new IllegalArgumentException("runId must not be blank");
        }
        return runId;
    }

    private static void requireAgentId(String agentId) {
        if (agentId == null || agentId.isBlank()) {
            throw new IllegalArgumentException("agentId must not be blank");
        }
    }

    private static void requireWorkflowId(String workflowId) {
        if (workflowId == null || workflowId.isBlank()) {
            throw new IllegalArgumentException("workflowId must not be blank");
        }
    }

    private static String agentMarker(WorkflowRun run) {
        Object value = run.metadata() == null ? null : run.metadata().get("agentId");
        return value instanceof String marker ? marker : null;
    }
}
