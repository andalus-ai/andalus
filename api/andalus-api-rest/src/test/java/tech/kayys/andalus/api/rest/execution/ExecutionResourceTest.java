package tech.kayys.andalus.api.rest.execution;

import io.quarkus.security.identity.SecurityIdentity;
import jakarta.ws.rs.core.Response;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ExecutionResourceTest {

    private ExecutionResource resource;

    @BeforeEach
    void setUp() {
        ExecutionProducer producer = new ExecutionProducer();
        resource = new ExecutionResource();
        resource.securityIdentity = tenantIdentity("tenant-a");
        resource.stateMachine = producer.produceExecutionStateMachine();
        var checkpointStore = producer.produceCheckpointStore();
        var recoveryManager = producer.produceRecoveryManager(checkpointStore);
        resource.recoveryCoordinator = producer.produceExecutionRecoveryCoordinator(recoveryManager);
    }

    @Test
    void detachedLifecycleProjectionFailsClosedInsteadOfClaimingRuntimeState() {
        assertLifecycleAuthorityUnavailable(resource.getState("exec-1"));
        assertLifecycleAuthorityUnavailable(resource.getHistory("exec-1"));
        assertLifecycleAuthorityUnavailable(resource.transition(
                "exec-1", new ExecutionResource.TransitionRequest("COMPLETED", "untrusted client transition")));

        // A client request must not mutate the standalone state-machine bean.
        assertEquals(tech.kayys.andalus.execution.lifecycle.ExecutionState.CREATED,
                resource.stateMachine.state("tenant-a", "exec-1"));
    }

    @Test
    void recoveryEndpointsFailClosedUntilTheyShareTheRuntimeCheckpointAuthority() {
        assertLifecycleAuthorityUnavailable(resource.assessRecovery("exec-1"));
        assertLifecycleAuthorityUnavailable(resource.planRecovery("exec-1"));
        assertLifecycleAuthorityUnavailable(resource.executeRecovery("exec-1"));
    }

    private static void assertLifecycleAuthorityUnavailable(Response response) {
        assertEquals(Response.Status.SERVICE_UNAVAILABLE.getStatusCode(), response.getStatus());
        Map<?, ?> body = (Map<?, ?>) response.getEntity();
        assertEquals("EXECUTION_LIFECYCLE_AUTHORITY_UNAVAILABLE", body.get("code"));
    }

    @Test
    void missingTenantClaimIsRejectedBeforeStateAccess() {
        resource.securityIdentity = tenantIdentity(null);
        assertThrows(jakarta.ws.rs.ForbiddenException.class, () -> resource.getState("exec-1"));
    }

    private static SecurityIdentity tenantIdentity(String tenantId) {
        return (SecurityIdentity) Proxy.newProxyInstance(
                SecurityIdentity.class.getClassLoader(),
                new Class<?>[]{SecurityIdentity.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "isAnonymous" -> false;
                    case "getAttribute" -> "tenantId".equals(args[0]) ? tenantId : null;
                    case "getPrincipal" -> (java.security.Principal) () -> "test-user";
                    default -> null;
                });
    }
}
