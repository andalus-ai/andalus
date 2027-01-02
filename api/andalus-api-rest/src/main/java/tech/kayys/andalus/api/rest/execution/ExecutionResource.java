package tech.kayys.andalus.api.rest.execution;

import jakarta.inject.Inject;
import io.quarkus.security.Authenticated;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.ws.rs.ForbiddenException;
import org.jboss.resteasy.reactive.server.ServerExceptionMapper;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import tech.kayys.andalus.execution.AgentExecution;
import tech.kayys.andalus.execution.AgentExecutionService;
import tech.kayys.andalus.execution.ExecutionStatus;
import tech.kayys.andalus.execution.AgentExecutionState;
import tech.kayys.andalus.execution.ExecutionLifecycleRecord;
import tech.kayys.andalus.execution.event.EventLedger;
import tech.kayys.andalus.execution.event.ExecutionEvent;
import tech.kayys.andalus.execution.event.ExecutionEventPage;

import java.util.List;

import java.util.Map;

/**
 * REST surface for tenant-scoped execution status, cooperative controls, and event history.
 * Durable state reads do not imply that a live execution can be reconstructed or resumed.
 */
@Authenticated
@Path("/api/v1/executions")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class ExecutionResource {

    @Inject
    SecurityIdentity securityIdentity;

    @Inject
    AgentExecutionService agentExecutionService;

    @Inject
    EventLedger eventLedger;

    private String tenantId() {
        if (securityIdentity == null || securityIdentity.isAnonymous()) {
            throw new ForbiddenException("Authenticated tenant identity is required");
        }
        Object value = securityIdentity.getAttribute("tenantId");
        if (!(value instanceof String tenantId) || tenantId.isBlank()) {
            throw new ForbiddenException("Authenticated tenant identity is required");
        }
        return tenantId.trim();
    }

    @ServerExceptionMapper
    public Response tenantScopeUnavailable(UnsupportedOperationException exception) {
        return Response.status(Response.Status.SERVICE_UNAVAILABLE)
                .entity(Map.of("error", "Tenant-scoped execution storage is not available"))
                .build();
    }

    private Response lifecycleUnavailable(String code, String message) {
        return Response.status(Response.Status.SERVICE_UNAVAILABLE)
                .entity(Map.of("code", code, "error", message))
                .build();
    }

    private Response executionNotFound(String executionId) {
        return Response.status(Response.Status.NOT_FOUND)
                .entity(Map.of("code", "EXECUTION_NOT_FOUND", "executionId", executionId,
                        "error", "No live execution is registered for this tenant on this runtime instance"))
                .build();
    }

    private java.util.Optional<AgentExecution> findExecution(String tenantId, String executionId) {
        return agentExecutionService.findExecution(tenantId, executionId);
    }

    /**
     * Gets current state of an execution.
     */
    @GET
    @Path("/{executionId}/state")
    public Response getState(@PathParam("executionId") String executionId) {
        if (executionId == null || executionId.isBlank()) {
            return Response.status(Response.Status.BAD_REQUEST)
                    .entity(Map.of("error", "executionId cannot be blank"))
                    .build();
        }
        String tenant = tenantId();
        AgentExecution execution = findExecution(tenant, executionId).orElse(null);
        if (execution != null) {
            return Response.ok(Map.of(
                    "executionId", executionId,
                    "state", execution.status().name(),
                    "source", "LIVE_RUNTIME"
            )).build();
        }

        try {
            ExecutionLifecycleRecord durable = agentExecutionService
                    .findDurableState(tenant, executionId.trim()).orElse(null);
            if (durable == null) {
                return executionNotFound(executionId);
            }
            AgentExecutionState state = durable.state();
            return Response.ok(new DurableStateResponse(
                    durable.executionId(),
                    state.status(),
                    state.phase(),
                    state.attempt(),
                    state.iteration(),
                    state.updatedAt(),
                    durable.version(),
                    "DURABLE_PROJECTION"
            )).build();
        } catch (IllegalStateException storageFailure) {
            return lifecycleUnavailable("EXECUTION_STATE_UNAVAILABLE",
                    "The durable execution state could not be read");
        }
    }

    /**
     * Triggers a validated state transition on the execution state machine.
     */
    @POST
    @Path("/{executionId}/transitions")
    public Response transition(
            @PathParam("executionId") String executionId,
            TransitionRequest request) {
        if (executionId == null || executionId.isBlank()) {
            return Response.status(Response.Status.BAD_REQUEST)
                    .entity(Map.of("error", "executionId cannot be blank"))
                    .build();
        }
        if (request == null || request.to() == null) {
            return Response.status(Response.Status.BAD_REQUEST)
                    .entity(Map.of("error", "Target state 'to' is required"))
                    .build();
        }

        String tenant = tenantId();
        AgentExecution execution = findExecution(tenant, executionId).orElse(null);
        if (execution == null) {
            return executionNotFound(executionId);
        }

        final ExecutionStatus target;
        try {
            target = ExecutionStatus.valueOf(request.to().trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException invalidState) {
            return Response.status(Response.Status.BAD_REQUEST)
                    .entity(Map.of("error", "Unsupported execution state: " + request.to(),
                            "supportedTargets", java.util.List.of("PAUSED", "CANCELLED")))
                    .build();
        }
        if (target != ExecutionStatus.PAUSED && target != ExecutionStatus.CANCELLED) {
            return Response.status(Response.Status.BAD_REQUEST)
                    .entity(Map.of("error", "Only cooperative PAUSED and CANCELLED controls are supported",
                            "supportedTargets", java.util.List.of("PAUSED", "CANCELLED")))
                    .build();
        }

        ExecutionStatus current = execution.status();
        if (current == null || current.isTerminal()) {
            return Response.status(Response.Status.CONFLICT)
                    .entity(Map.of("executionId", executionId, "state", current != null ? current.name() : "UNKNOWN",
                            "error", "Terminal executions cannot be controlled"))
                    .build();
        }
        if (target == ExecutionStatus.PAUSED && current != ExecutionStatus.RUNNING) {
            return Response.status(Response.Status.CONFLICT)
                    .entity(Map.of("executionId", executionId, "state", current.name(),
                            "error", "Only a running execution can be paused"))
                    .build();
        }

        try {
            if (target == ExecutionStatus.PAUSED) {
                execution.pause();
            } else {
                execution.cancel();
            }
            ExecutionStatus actual = execution.status();
            if (actual != target) {
                return Response.status(Response.Status.CONFLICT)
                        .entity(Map.of("executionId", executionId, "state", actual.name(),
                                "error", "The runtime did not confirm the requested lifecycle transition"))
                        .build();
            }
            return Response.ok(Map.of("executionId", executionId, "success", true, "state", actual.name())).build();
        } catch (RuntimeException failure) {
            return Response.status(Response.Status.CONFLICT)
                    .entity(Map.of("executionId", executionId, "state", execution.status().name(),
                            "error", failure.getMessage() != null ? failure.getMessage() : "Lifecycle control failed"))
                    .build();
        }
    }

    /**
     * Retrieves a bounded page of tenant-scoped execution events.
     */
    @GET
    @Path("/{executionId}/history")
    public Response getHistory(
            @PathParam("executionId") String executionId,
            @QueryParam("cursor") String cursor,
            @QueryParam("limit") @DefaultValue("50") int limit) {
        if (executionId == null || executionId.isBlank()) {
            return Response.status(Response.Status.BAD_REQUEST)
                    .entity(Map.of("error", "executionId cannot be blank"))
                    .build();
        }
        if (limit < 1 || limit > EventLedger.MAX_PAGE_SIZE) {
            return Response.status(Response.Status.BAD_REQUEST)
                    .entity(Map.of("code", "INVALID_HISTORY_PAGE_SIZE",
                            "error", "limit must be between 1 and " + EventLedger.MAX_PAGE_SIZE))
                    .build();
        }

        String tenant = tenantId();
        try {
            ExecutionEventPage page = eventLedger.page(tenant, executionId.trim(), cursor, limit);
            return Response.ok(new HistoryResponse(
                    executionId.trim(),
                    page.events(),
                    page.nextCursor(),
                    page.hasMore(),
                    eventLedger.durable() ? "DURABLE" : "PROCESS_LOCAL"
            )).build();
        } catch (IllegalArgumentException invalidCursorOrScope) {
            return Response.status(Response.Status.BAD_REQUEST)
                    .entity(Map.of("code", "INVALID_HISTORY_CURSOR",
                            "error", invalidCursorOrScope.getMessage() != null
                                    ? invalidCursorOrScope.getMessage() : "Invalid history request"))
                    .build();
        } catch (UnsupportedOperationException unavailableLedger) {
            return lifecycleUnavailable("EXECUTION_HISTORY_UNAVAILABLE",
                    "The configured event ledger does not support bounded tenant-scoped history");
        } catch (IllegalStateException storageFailure) {
            return lifecycleUnavailable("EXECUTION_HISTORY_UNAVAILABLE",
                    "Execution history could not be read from the configured event ledger");
        }
    }

    /**
     * Assesses recoverability and recommends a recovery mode for an execution.
     */
    @POST
    @Path("/{executionId}/recovery/assess")
    public Response assessRecovery(@PathParam("executionId") String executionId) {
        if (executionId == null || executionId.isBlank()) {
            return Response.status(Response.Status.BAD_REQUEST)
                    .entity(Map.of("error", "executionId cannot be blank"))
                    .build();
        }
        tenantId();
        return lifecycleUnavailable("EXECUTION_RECOVERY_UNAVAILABLE",
                "Recovery assessment is not yet connected to the runtime continuation authority");
    }

    /**
     * Generates a concrete recovery plan for an execution.
     */
    @POST
    @Path("/{executionId}/recovery/plan")
    public Response planRecovery(@PathParam("executionId") String executionId) {
        if (executionId == null || executionId.isBlank()) {
            return Response.status(Response.Status.BAD_REQUEST)
                    .entity(Map.of("error", "executionId cannot be blank"))
                    .build();
        }
        tenantId();
        return lifecycleUnavailable("EXECUTION_RECOVERY_UNAVAILABLE",
                "Recovery planning is not yet connected to the runtime continuation authority");
    }

    /**
     * Executes the recovery plan for an execution.
     */
    @POST
    @Path("/{executionId}/recovery/execute")
    public Response executeRecovery(@PathParam("executionId") String executionId) {
        if (executionId == null || executionId.isBlank()) {
            return Response.status(Response.Status.BAD_REQUEST)
                    .entity(Map.of("error", "executionId cannot be blank"))
                    .build();
        }
        tenantId();
        return lifecycleUnavailable("EXECUTION_RECOVERY_UNAVAILABLE",
                "Recovery execution is not yet connected to the runtime continuation authority");
    }

    public record TransitionRequest(String to, String cause) {}

    public record DurableStateResponse(
            String executionId,
            ExecutionStatus state,
            tech.kayys.andalus.execution.ExecutionPhase phase,
            int attempt,
            int iteration,
            java.time.Instant updatedAt,
            long version,
            String source) {}

    public record HistoryResponse(
            String executionId,
            List<ExecutionEvent> events,
            String nextCursor,
            boolean hasMore,
            String durability) {}
}
