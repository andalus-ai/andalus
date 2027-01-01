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
    void executionStateAndHistoryAreIsolatedByTenant() {
        Response transitioned = resource.transition(
                "exec-1", new ExecutionResource.TransitionRequest("ADMITTED", "tenant-a transition"));
        assertEquals(Response.Status.OK.getStatusCode(), transitioned.getStatus());
        assertEquals("ADMITTED", ((Map<?, ?>) resource.getState("exec-1").getEntity()).get("state"));
        assertEquals(1, ((Map<?, ?>) resource.getHistory("exec-1").getEntity()).get("totalTransitions"));

        Response repeated = resource.transition(
                "exec-1", new ExecutionResource.TransitionRequest("ADMITTED", "duplicate transition"));
        assertEquals(Response.Status.CONFLICT.getStatusCode(), repeated.getStatus());

        resource.securityIdentity = tenantIdentity("tenant-b");
        assertEquals("CREATED", ((Map<?, ?>) resource.getState("exec-1").getEntity()).get("state"));
        assertEquals(0, ((Map<?, ?>) resource.getHistory("exec-1").getEntity()).get("totalTransitions"));
    }

    @Test
    void legacyRecoveryCoordinatorCannotServeTenantScopedRestEndpoints() {
        assertThrows(UnsupportedOperationException.class, () -> resource.assessRecovery("exec-1"));
        assertThrows(UnsupportedOperationException.class, () -> resource.planRecovery("exec-1"));
        assertThrows(UnsupportedOperationException.class, () -> resource.executeRecovery("exec-1"));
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
