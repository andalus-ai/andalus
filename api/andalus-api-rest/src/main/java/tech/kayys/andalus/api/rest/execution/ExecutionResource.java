package tech.kayys.andalus.api.rest.execution;

import jakarta.inject.Inject;
import io.quarkus.security.Authenticated;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.ws.rs.ForbiddenException;
import org.jboss.resteasy.reactive.server.ServerExceptionMapper;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import tech.kayys.andalus.execution.lifecycle.ExecutionState;
import tech.kayys.andalus.execution.lifecycle.ExecutionStateMachine;
import tech.kayys.andalus.execution.lifecycle.ExecutionTransition;
import tech.kayys.andalus.execution.lifecycle.TransitionResult;
import tech.kayys.andalus.execution.recovery.ExecutionRecoveryCoordinator;
import tech.kayys.andalus.execution.recovery.RecoveryAssessment;
import tech.kayys.andalus.execution.recovery.RecoveryPlan;
import tech.kayys.andalus.execution.recovery.RecoveryResult;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * REST Endpoint for managing execution lifecycles, state machine transitions,
 * and durable recovery workflows.
 */
@Authenticated
@Path("/api/v1/executions")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class ExecutionResource {

    @Inject
    SecurityIdentity securityIdentity;

    @Inject
    ExecutionStateMachine stateMachine;

    @Inject
    ExecutionRecoveryCoordinator recoveryCoordinator;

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

    /**
     * The REST lifecycle projection is not yet backed by the live runtime execution.
     * Keep the endpoint present for compatibility, but fail closed rather than
     * returning a fabricated default state from the standalone state-machine bean.
     */
    private Response lifecycleAuthorityUnavailable() {
        return Response.status(Response.Status.SERVICE_UNAVAILABLE)
                .entity(Map.of(
                        "code", "EXECUTION_LIFECYCLE_AUTHORITY_UNAVAILABLE",
                        "error", "Execution lifecycle queries and controls are unavailable until the REST API is connected to the authoritative runtime execution record"
                ))
                .build();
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
        tenantId();
        return lifecycleAuthorityUnavailable();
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

        tenantId();
        return lifecycleAuthorityUnavailable();
    }

    /**
     * Retrieves the transition history of an execution.
     */
    @GET
    @Path("/{executionId}/history")
    public Response getHistory(@PathParam("executionId") String executionId) {
        if (executionId == null || executionId.isBlank()) {
            return Response.status(Response.Status.BAD_REQUEST)
                    .entity(Map.of("error", "executionId cannot be blank"))
                    .build();
        }

        tenantId();
        return lifecycleAuthorityUnavailable();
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
        return lifecycleAuthorityUnavailable();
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
        return lifecycleAuthorityUnavailable();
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
        return lifecycleAuthorityUnavailable();
    }

    public record TransitionRequest(String to, String cause) {}
}
