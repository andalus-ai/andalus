package tech.kayys.andalus.api.rest.execution;

import io.quarkus.security.identity.SecurityIdentity;
import jakarta.ws.rs.core.Response;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class CheckpointResourceTest {

    private CheckpointResource resource;

    @BeforeEach
    void setUp() {
        resource = new CheckpointResource();
        resource.securityIdentity = tenantIdentity("tenant-a");
        resource.checkpointStore = new ExecutionProducer().produceCheckpointStore();
    }

    @Test
    void checkpointIdsAndExecutionHistoryAreIsolatedByTenant() {
        var request = new CheckpointResource.SaveCheckpointRequest(
                "cp-001", "exec-100", "att-001", 1L, null, "tenant-a-payload",
                List.of(), List.of(), Map.of());

        Response savedA = resource.saveCheckpoint(request);
        assertEquals(Response.Status.CREATED.getStatusCode(), savedA.getStatus());
        assertEquals(Response.Status.OK.getStatusCode(), resource.getCheckpoint("cp-001").getStatus());
        assertEquals(Response.Status.OK.getStatusCode(), resource.verifyCheckpoint("cp-001").getStatus());
        assertEquals("cp-001", ((Map<?, ?>) resource.getLatest("exec-100").getEntity()).get("checkpointId"));
        assertEquals(1, ((Map<?, ?>) resource.listByExecution("exec-100").getEntity()).get("total"));

        resource.securityIdentity = tenantIdentity("tenant-b");
        assertEquals(Response.Status.NOT_FOUND.getStatusCode(), resource.getCheckpoint("cp-001").getStatus());
        assertEquals(Response.Status.NOT_FOUND.getStatusCode(), resource.verifyCheckpoint("cp-001").getStatus());
        assertEquals(Response.Status.NOT_FOUND.getStatusCode(), resource.getLatest("exec-100").getStatus());
        assertEquals(0, ((Map<?, ?>) resource.listByExecution("exec-100").getEntity()).get("total"));

        var tenantBRequest = new CheckpointResource.SaveCheckpointRequest(
                "cp-001", "exec-100", "att-001", 1L, null, "tenant-b-payload",
                List.of(), List.of(), Map.of());
        Response savedB = resource.saveCheckpoint(tenantBRequest);
        assertEquals(Response.Status.CREATED.getStatusCode(), savedB.getStatus());
        assertEquals(Response.Status.OK.getStatusCode(), resource.getCheckpoint("cp-001").getStatus());
        assertEquals(Response.Status.OK.getStatusCode(), resource.verifyCheckpoint("cp-001").getStatus());
        assertEquals("cp-001", ((Map<?, ?>) resource.getLatest("exec-100").getEntity()).get("checkpointId"));
        assertEquals(1, ((Map<?, ?>) resource.listByExecution("exec-100").getEntity()).get("total"));

        resource.securityIdentity = tenantIdentity("tenant-a");
        assertEquals(Response.Status.OK.getStatusCode(), resource.getCheckpoint("cp-001").getStatus());
        assertEquals(1, ((Map<?, ?>) resource.listByExecution("exec-100").getEntity()).get("total"));
    }

    @Test
    void missingTenantClaimIsRejectedBeforeStoreAccess() {
        resource.securityIdentity = tenantIdentity(null);
        assertThrows(jakarta.ws.rs.ForbiddenException.class, () -> resource.getCheckpoint("cp-001"));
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
