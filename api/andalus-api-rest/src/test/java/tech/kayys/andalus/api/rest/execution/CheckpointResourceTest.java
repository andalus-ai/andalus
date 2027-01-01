package tech.kayys.andalus.api.rest.execution;

import io.quarkus.security.identity.SecurityIdentity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tech.kayys.andalus.execution.checkpoint.CheckpointStore;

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
    void legacyStoreCannotBeUsedThroughTenantScopedRestEndpoints() {
        var request = new CheckpointResource.SaveCheckpointRequest(
                "cp-001", "exec-100", "att-001", 1L, null, "payload",
                List.of(), List.of(), Map.of());

        assertThrows(UnsupportedOperationException.class, () -> resource.saveCheckpoint(request));
        assertThrows(UnsupportedOperationException.class, () -> resource.getCheckpoint("cp-001"));
        assertThrows(UnsupportedOperationException.class, () -> resource.verifyCheckpoint("cp-001"));
        assertThrows(UnsupportedOperationException.class, () -> resource.listByExecution("exec-100"));
        assertThrows(UnsupportedOperationException.class, () -> resource.getLatest("exec-100"));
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
