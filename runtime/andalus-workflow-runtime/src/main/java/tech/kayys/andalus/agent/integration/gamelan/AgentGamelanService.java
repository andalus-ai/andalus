package tech.kayys.andalus.agent.integration.gamelan;

import io.quarkus.arc.log.LoggerName;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.jboss.logging.Logger;
import tech.kayys.gamelan.engine.execution.ExecutionHistory;
import tech.kayys.gamelan.engine.run.RunResponse;
import tech.kayys.gamelan.sdk.client.GamelanClient;
import tech.kayys.andalus.agent.core.memory.AgentMemoryService;
import tech.kayys.andalus.agent.integration.workflow.AgentWorkflowService;

import java.time.Instant;
import java.util.*;

/**
 * Legacy compatibility bridge connecting Gamelan workflow orchestration with Andalus agents.
 *
 * <p>New application code should use {@code AgentWorkflowService} and Andalus-owned
 * workflow contracts. This bridge retains SDK-typed methods and agent-memory
 * enrichment for existing integrations.</p>
 *
 * Enables agents to:
 * - Create and execute workflows as part of reasoning
 * - Monitor workflow progress and retrieve results
 * - Send signals to running workflows
 * - Store workflow interactions in agent memory
 *
 * Thread-safe and reactive (Mutiny-based).
 * All operations are non-blocking and support composition.
 */
@ApplicationScoped
public class AgentGamelanService {

    @LoggerName("tech.kayys.andalus.agent.core.gamelan")
    Logger logger;

    @Inject
    GamelanClient gamelanClient;

    @Inject
    AgentMemoryService memoryService;

    @Inject
    AgentWorkflowService workflowService;

    /**
     * Creates and starts a workflow run through the backend-neutral Andalus facade.
     * This is the preferred entry point for new integrations; the legacy SDK-typed
     * overload remains available for compatibility.
     */
    public Uni<tech.kayys.andalus.agent.spi.WorkflowTypes.RunResponse> createAndStartWorkflow(
            String agentId, String workflowId, String tenantId, Map<String, Object> inputs) {
        if (agentId == null || agentId.isBlank()) {
            return Uni.createFrom().failure(new IllegalArgumentException("agentId must not be blank"));
        }
        if (workflowId == null || workflowId.isBlank()) {
            return Uni.createFrom().failure(new IllegalArgumentException("workflowId must not be blank"));
        }
        if (tenantId == null || tenantId.isBlank()) {
            return Uni.createFrom().failure(new IllegalArgumentException("tenantId must not be blank"));
        }
        if (workflowService == null) {
            return Uni.createFrom().failure(new IllegalStateException(
                    "No AgentWorkflowService is available for backend-neutral workflow execution"));
        }

        String initiatedAt = Instant.now().toString();
        Map<String, Object> enrichedInputs = new HashMap<>(inputs != null ? inputs : Map.of());
        enrichedInputs.put("_agentId", agentId);
        enrichedInputs.put("_initiatedAt", initiatedAt);

        Uni<String> contextPrompt = memoryService == null
                ? Uni.createFrom().nullItem()
                : memoryService.getContextPrompt(agentId, 5)
                        .onFailure().recoverWithItem(failure -> {
                            logger.warnf("Could not enrich workflow with agent memory for %s", agentId);
                            return null;
                        });

        return contextPrompt
                .map(context -> {
                    if (context != null) {
                        enrichedInputs.put("_agentContext", context);
                    }
                    return enrichedInputs;
                })
                .flatMap(finalInputs -> workflowService.createAndStart(
                        workflowId, tenantId, null, finalInputs,
                        Map.of("agentId", agentId, "initiatedAt", initiatedAt)))
                .flatMap(response -> storeWorkflowInMemory(agentId, workflowId, response)
                        .replaceWith(response))
                .onFailure().invoke(failure -> logger.errorf(
                        failure, "Failed to create workflow run for agent %s", agentId));
    }

    /**
     * Creates and starts a workflow run with agent context.
     *
     * Injects agent ID and other context into workflow inputs, creating
     * a rich execution environment where the workflow knows it was invoked
     * by an agent.
     *
     * @param agentId agent invoking the workflow
     * @param workflowId workflow definition to execute
     * @param inputs workflow inputs/parameters
     * @return workflow run response with run ID and initial status
     */
    public Uni<RunResponse> createAndStartWorkflow(
            String agentId,
            String workflowId,
            Map<String, Object> inputs) {

        logger.infof("Agent %s creating workflow run for %s", agentId, workflowId);

        // Enrich inputs with agent context
        Map<String, Object> enrichedInputs = new HashMap<>(inputs != null ? inputs : Map.of());
        enrichedInputs.put("_agentId", agentId);
        enrichedInputs.put("_initiatedAt", Instant.now().toString());

        // Get agent memory context if available
        return memoryService.getContextPrompt(agentId, 5)
            .map(context -> {
                enrichedInputs.put("_agentContext", context);
                return enrichedInputs;
            })
            .onFailure().recoverWithItem(() -> {
                // Proceed without memory context if error
                logger.warnf("Could not enrich workflow with agent memory for %s", agentId);
                return enrichedInputs;
            })
            // Create and start workflow
            .flatMap(finalInputs -> gamelanClient.runs()
                .create(workflowId)
                .inputs(finalInputs)
                .label("agentId", agentId)
                .label("initiatedAt", Instant.now().toString())
                .executeAndStart())
            // Store in agent memory
            .flatMap(runResponse -> {
                logger.infof("Workflow %s started with runId=%s by agent %s",
                    workflowId, runResponse.getRunId(), agentId);

                // Store in memory for audit/learning
                return storeWorkflowInMemory(agentId, runResponse)
                    .map(v -> runResponse);
            })
            .onFailure().invoke(failure ->
                logger.errorf(failure, "Failed to create workflow run for agent %s", agentId)
            );
    }

    /**
     * Creates a workflow run but does not start it.
     * Use {@link #startWorkflow(String)} to begin execution.
     *
     * @param agentId agent creating the workflow
     * @param workflowId workflow definition
     * @param inputs workflow inputs
     * @return created but not-yet-started workflow run
     */
    public Uni<RunResponse> createWorkflow(
            String agentId,
            String workflowId,
            Map<String, Object> inputs) {

        Map<String, Object> enrichedInputs = new HashMap<>(inputs != null ? inputs : Map.of());
        enrichedInputs.put("_agentId", agentId);
        enrichedInputs.put("_createdAt", Instant.now().toString());

        return gamelanClient.runs()
            .create(workflowId)
            .inputs(enrichedInputs)
            .label("agentId", agentId)
            .execute()
            .onFailure().invoke(failure ->
                logger.errorf(failure, "Failed to create workflow %s for agent %s", workflowId, agentId)
            );
    }

    /**
     * Starts a previously created workflow run.
     *
     * @param runId ID of the workflow run to start
     * @return updated workflow run response
     */
    public Uni<RunResponse> startWorkflow(String runId) {
        logger.infof("Starting workflow run %s", runId);

        return gamelanClient.runs()
            .start(runId)
            .onFailure().invoke(failure ->
                logger.errorf(failure, "Failed to start workflow run %s", runId)
            );
    }

    /**
     * Retrieves the current status and details of a workflow run.
     *
     * @param runId ID of the workflow run
     * @return current run response with status, progress, etc.
     */
    public Uni<RunResponse> getWorkflowStatus(String runId) {
        return gamelanClient.runs()
            .get(runId)
            .onFailure().invoke(failure ->
                logger.errorf(failure, "Failed to get status for workflow run %s", runId)
            );
    }

    /**
     * Retrieves the complete execution history (event log) of a workflow run.
     * Useful for debugging, auditing, and understanding workflow execution flow.
     *
     * @param runId ID of the workflow run
     * @return execution history containing all events in order
     */
    public Uni<ExecutionHistory> getWorkflowHistory(String runId) {
        logger.infof("Retrieving execution history for workflow run %s", runId);

        return gamelanClient.runs()
            .getHistory(runId)
            .onFailure().invoke(failure ->
                logger.errorf(failure, "Failed to get history for workflow run %s", runId)
            );
    }

    /**
     * Suspends a running workflow execution.
     * The workflow can later be resumed with {@link #resumeWorkflow(String, Map)}.
     *
     * @param runId ID of the workflow run to suspend
     * @param reason reason for suspension (stored in audit trail)
     * @return void completion uni
     */
    public Uni<Void> suspendWorkflow(String runId, String reason) {
        logger.infof("Suspending workflow run %s. Reason: %s", runId, reason);

        return gamelanClient.runs()
            .suspend(runId)
            .reason(reason)
            .execute()
            .replaceWithVoid()
            .onFailure().invoke(failure ->
                logger.errorf(failure, "Failed to suspend workflow run %s", runId)
            );
    }

    /**
     * Resumes a suspended workflow execution.
     * Optionally provide data to be injected back into the workflow.
     *
     * @param runId ID of the workflow run to resume
     * @param resumeData data to inject into the workflow
     * @return updated workflow run response
     */
    public Uni<RunResponse> resumeWorkflow(String runId, Map<String, Object> resumeData) {
        logger.infof("Resuming workflow run %s", runId);

        return gamelanClient.runs()
            .resume(runId)
            .data(resumeData == null ? Map.of() : resumeData)
            .execute()
            .onFailure().invoke(failure ->
                logger.errorf(failure, "Failed to resume workflow run %s", runId)
            );
    }

    /**
     * Cancels a running or suspended workflow execution.
     * Cannot be undone; use with caution.
     *
     * @param runId ID of the workflow run to cancel
     * @param reason reason for cancellation (stored in audit trail)
     * @return void completion uni
     */
    public Uni<Void> cancelWorkflow(String runId, String reason) {
        logger.infof("Cancelling workflow run %s. Reason: %s", runId, reason);

        return gamelanClient.runs()
            .cancel(runId, reason)
            .onFailure().invoke(failure ->
                logger.errorf(failure, "Failed to cancel workflow run %s", runId)
            );
    }

    /**
     * Sends a signal to a running workflow.
     * Signals are used for workflow-agent communication and can trigger
     * specific actions or resume suspended workflows.
     *
     * @param runId ID of the workflow run
     * @param signalName name of the signal
     * @param signalData data to send with the signal
     * @return void completion uni
     */
    public Uni<Void> signalWorkflow(
            String runId,
            String signalName,
            Map<String, Object> signalData) {

        logger.infof("Sending signal '%s' to workflow run %s", signalName, runId);

        return gamelanClient.runs()
            .signal(runId)
            .name(signalName)
            .payload(signalData == null ? Map.of() : signalData)
            .execute()
            .onFailure().invoke(failure ->
                logger.errorf(failure, "Failed to signal workflow run %s", runId)
            );
    }

    /**
     * Creates and starts a workflow through the Andalus-owned workflow contract.
     *
     * <p>This is the preferred API for new agent integrations. Agent context is
     * persisted as run metadata while prompt/context data remains execution input.
     * Memory enrichment remains best-effort, matching the legacy method.</p>
     */
    public Uni<tech.kayys.andalus.agent.spi.WorkflowTypes.RunResponse> createAndStartWorkflowRun(
            String agentId,
            String workflowId,
            Map<String, Object> inputs) {
        requireAgentId(agentId);
        Map<String, Object> enrichedInputs = new HashMap<>(inputs != null ? inputs : Map.of());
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
                        requireTenantId(),
                        null,
                        finalInputs,
                        Map.of("agentId", agentId, "initiatedAt", initiatedAt)))
                .flatMap(response -> storeWorkflowInMemory(agentId, response).replaceWith(response))
                .onFailure().invoke(failure ->
                        logger.errorf(failure, "Failed to create workflow run for agent %s", agentId));
    }

    /** Creates, but does not start, a backend-neutral workflow run. */
    public Uni<tech.kayys.andalus.agent.spi.WorkflowTypes.WorkflowRun> createWorkflowRun(
            String agentId,
            String workflowId,
            Map<String, Object> inputs) {
        requireAgentId(agentId);
        Map<String, Object> enrichedInputs = new HashMap<>(inputs != null ? inputs : Map.of());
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

    /** Starts a previously created run using the backend-neutral workflow contract. */
    public Uni<tech.kayys.andalus.agent.spi.WorkflowTypes.RunResponse> startWorkflowRun(
            String runId,
            Map<String, Object> inputs) {
        return workflowService.start(workflowRunId(runId), inputs);
    }

    /** Retrieves backend-neutral run status. */
    public Uni<tech.kayys.andalus.agent.spi.WorkflowTypes.RunStatus> getWorkflowRunStatus(String runId) {
        return workflowService.status(workflowRunId(runId));
    }

    /** Retrieves backend-neutral execution history. */
    public Uni<tech.kayys.andalus.agent.spi.WorkflowTypes.RunHistory> getWorkflowRunHistory(String runId) {
        return workflowService.history(workflowRunId(runId));
    }

    /** Suspends a run through the backend-neutral workflow contract. */
    public Uni<tech.kayys.andalus.agent.spi.WorkflowTypes.RunResponse> suspendWorkflowRun(
            String runId,
            String reason) {
        return workflowService.suspend(workflowRunId(runId), reason);
    }

    /** Resumes a run through the backend-neutral workflow contract. */
    public Uni<tech.kayys.andalus.agent.spi.WorkflowTypes.RunResponse> resumeWorkflowRun(
            String runId,
            Map<String, Object> resumeData) {
        return workflowService.resume(workflowRunId(runId), resumeData);
    }

    /** Cancels a run through the backend-neutral workflow contract. */
    public Uni<tech.kayys.andalus.agent.spi.WorkflowTypes.RunResponse> cancelWorkflowRun(
            String runId,
            String reason) {
        return workflowService.cancel(workflowRunId(runId), reason);
    }

    /** Sends a signal through the backend-neutral workflow contract. */
    public Uni<tech.kayys.andalus.agent.spi.WorkflowTypes.RunResponse> signalWorkflowRun(
            String runId,
            String signalName,
            Map<String, Object> signalData) {
        if (signalName == null || signalName.isBlank()) {
            return Uni.createFrom().failure(new IllegalArgumentException("signalName must not be blank"));
        }
        return workflowService.signal(
                workflowRunId(runId),
                new tech.kayys.andalus.agent.spi.WorkflowTypes.Signal(
                        signalName, signalData == null ? Map.of() : Collections.unmodifiableMap(new HashMap<>(signalData))));
    }

    private Uni<Void> storeWorkflowInMemory(
            String agentId,
            tech.kayys.andalus.agent.spi.WorkflowTypes.RunResponse response) {
        var status = response.status();
        String message = String.format(
                "Workflow '%s' executed by agent. RunId: %s. Status: %s. Duration: %dms",
                response.workflowId(),
                response.runId(),
                status == null ? "unknown" : status.state(),
                response.durationMs());
        return memoryService.storeInteraction(
                agentId,
                null,
                null,
                "Workflow execution: " + response.workflowId(),
                message)
                .onFailure().recoverWithItem((Void) null);
    }

    private static void requireAgentId(String agentId) {
        if (agentId == null || agentId.isBlank()) {
            throw new IllegalArgumentException("agentId must not be blank");
        }
    }

    private String requireTenantId() {
        var clientConfig = gamelanClient.config();
        String tenantId = clientConfig == null ? null : clientConfig.tenantId();
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalStateException(
                    "The configured workflow backend has no tenant scope for agent workflow operations");
        }
        return tenantId;
    }

    private static tech.kayys.andalus.agent.spi.WorkflowTypes.WorkflowRunId workflowRunId(String runId) {
        if (runId == null || runId.isBlank()) {
            throw new IllegalArgumentException("runId must not be blank");
        }
        return new tech.kayys.andalus.agent.spi.WorkflowTypes.WorkflowRunId(runId);
    }

    /**
     * Retrieves the current count of active (running or suspended) workflows.
     *
     * @return count of active workflow runs
     */
    public Uni<Long> getActiveWorkflowCount() {
        if (workflowService == null) {
            return Uni.createFrom().failure(new IllegalStateException(
                "No AgentWorkflowService is available for active workflow counting"));
        }

        var clientConfig = gamelanClient.config();
        String tenantId = clientConfig == null ? null : clientConfig.tenantId();
        if (tenantId == null || tenantId.isBlank()) {
            return Uni.createFrom().failure(new IllegalStateException(
                "The configured Gamelan client has no tenant scope for active workflow counting"));
        }

        return workflowService.countActive(tenantId)
            .onFailure().invoke(failure ->
                logger.errorf(failure, "Failed to get active workflow count for tenant %s", tenantId)
            );
    }

    /**
     * Stores a workflow execution in agent memory for learning and audit.
     *
     * @param agentId agent that executed the workflow
     * @param runResponse the workflow run response
     * @return void completion uni
     */
    private Uni<Void> storeWorkflowInMemory(String agentId, RunResponse runResponse) {
        String message = String.format(
            "Workflow '%s' (v%s) executed by agent. RunId: %s. Status: %s. Duration: %dms",
            runResponse.getWorkflowId(),
            runResponse.getWorkflowVersion(),
            runResponse.getRunId(),
            runResponse.getStatus(),
            runResponse.getDurationMs() != null ? runResponse.getDurationMs() : 0
        );

        return memoryService.storeInteraction(
            agentId,
            null,  // No specific session
            null,  // No specific user
            "Workflow execution: " + runResponse.getWorkflowId(),
            message
        ).onFailure().recoverWithItem((Void) null);
    }

    /** Best-effort memory audit for a backend-neutral workflow response. */
    private Uni<Void> storeWorkflowInMemory(
            String agentId,
            String workflowId,
            tech.kayys.andalus.agent.spi.WorkflowTypes.RunResponse runResponse) {
        if (memoryService == null) {
            return Uni.createFrom().voidItem();
        }
        String runId = runResponse.runId() == null ? "unknown" : runResponse.runId().id();
        String status = runResponse.status() == null ? "unknown" : runResponse.status().state();
        String message = String.format(
                "Workflow '%s' executed by agent. RunId: %s. Status: %s. Duration: %dms",
                workflowId, runId, status, runResponse.durationMs());
        return memoryService.storeInteraction(
                agentId, null, null, "Workflow execution: " + workflowId, message)
                .onFailure().recoverWithItem((Void) null);
    }

    /**
     * Legacy placeholder for an agent-to-workflow association.
     *
     * <p>No association repository is currently part of this integration. This method
     * remains only for source/binary compatibility and does not create a binding.
     *
     * @deprecated Use an application-owned association repository until a dedicated
     *             backend-neutral association capability is introduced.
     * @param agentId agent ID
     * @param workflowId workflow ID
     * @throws UnsupportedOperationException always; this operation is not implemented
     */
    @Deprecated(forRemoval = false)
    public void bindAgentToWorkflow(String agentId, String workflowId) {
        throw new UnsupportedOperationException(
            "Agent-to-workflow bindings are not supported: no association repository is configured");
    }

    /**
     * Legacy placeholder for removing an agent-to-workflow association.
     *
     * <p>No association repository is currently part of this integration. This method
     * remains only for source/binary compatibility and does not remove a binding.
     *
     * @deprecated Use an application-owned association repository until a dedicated
     *             backend-neutral association capability is introduced.
     * @param agentId agent ID
     * @param workflowId workflow ID
     * @throws UnsupportedOperationException always; this operation is not implemented
     */
    @Deprecated(forRemoval = false)
    public void unbindAgentFromWorkflow(String agentId, String workflowId) {
        throw new UnsupportedOperationException(
            "Agent-to-workflow bindings are not supported: no association repository is configured");
    }

    /**
     * Legacy placeholder for listing agent-to-workflow associations.
     *
     * <p>Returning an empty list falsely implied that the association lookup had
     * succeeded. The operation now fails explicitly until a repository is provided.
     *
     * @deprecated Use an application-owned association repository until a dedicated
     *             backend-neutral association capability is introduced.
     * @param agentId agent ID
     * @return failed Uni because association lookup is not implemented
     */
    @Deprecated(forRemoval = false)
    public Uni<List<String>> getBoundWorkflows(String agentId) {
        return Uni.createFrom().failure(new UnsupportedOperationException(
            "Agent-to-workflow bindings are not supported: no association repository is configured"));
    }

    /**
     * Gets metrics about workflow execution for an agent.
     * Useful for learning and optimization.
     *
     * @param agentId agent ID
     * @return workflow metrics (success rate, avg duration, etc.)
     */
    public Uni<WorkflowMetrics> getMetrics(String agentId) {
        if (agentId == null || agentId.isBlank()) {
            return Uni.createFrom().failure(
                new IllegalArgumentException("agentId must not be blank"));
        }
        if (workflowService == null) {
            return Uni.createFrom().failure(new IllegalStateException(
                "No AgentWorkflowService is available for workflow metrics"));
        }

        logger.infof("Getting workflow metrics for agent %s", agentId);

        // Preserve the legacy metric window: first page, at most 100 tenant-scoped runs.
        // Attribution comes from persisted backend labels mapped into WorkflowRun.metadata.
        var clientConfig = gamelanClient.config();
        String tenantId = clientConfig == null ? null : clientConfig.tenantId();
        if (tenantId == null || tenantId.isBlank()) {
            return Uni.createFrom().failure(new IllegalStateException(
                "The configured Gamelan client has no tenant scope for workflow metrics"));
        }

        return workflowService.list(tenantId, 0, 100)
            .map(runs -> runs.stream()
                .filter(run -> agentId.equals(agentMarker(run)))
                .toList())
            .map(runs -> {
                WorkflowMetrics metrics = new WorkflowMetrics();
                metrics.setTotalRuns(runs.size());
                metrics.setCompletedRuns((int) runs.stream()
                    .filter(run -> run.status() != null
                        && "COMPLETED".equalsIgnoreCase(run.status().state()))
                    .count());
                metrics.setFailedRuns((int) runs.stream()
                    .filter(run -> run.status() != null
                        && "FAILED".equalsIgnoreCase(run.status().state()))
                    .count());
                metrics.setAverageDurationMs(runs.stream()
                    .mapToLong(run -> run.status() == null ? 0 : run.status().durationMs())
                    .average()
                    .orElse(0.0));
                metrics.setSuccessRate(metrics.getTotalRuns() > 0
                    ? (double) metrics.getCompletedRuns() / metrics.getTotalRuns()
                    : 0.0);
                return metrics;
            })
            .onFailure().invoke(failure ->
                logger.errorf(failure, "Could not calculate metrics for agent %s", agentId));
    }

    private String agentMarker(tech.kayys.andalus.agent.spi.WorkflowTypes.WorkflowRun run) {
        Object value = run.metadata() == null ? null : run.metadata().get("agentId");
        return value instanceof String agentMarker ? agentMarker : null;
    }

    private String agentMarker(RunResponse run) {
        Map<String, String> labels = run.getLabels();
        return labels == null ? null : labels.get("agentId");
    }
}
