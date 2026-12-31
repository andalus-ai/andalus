package tech.kayys.andalus.api.rest.security;

import io.quarkus.security.identity.SecurityIdentity;
import jakarta.ws.rs.core.Response;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tech.kayys.andalus.security.delegation.DelegationService;
import tech.kayys.andalus.security.propagation.SecurityContextSnapshot;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class SecurityDelegationResourceTest {

    private static final Set<String> DELEGATION_ROLE = Set.of(SecurityProducer.DELEGATION_ROLE);
    private static final Set<String> PERMISSIONS = Set.of("workspace.read", "code.analyze", "execute");

    private SecurityDelegationResource resource;
    private SecurityProducer producer;

    @BeforeEach
    void setUp() {
        producer = new SecurityProducer();
        resource = new SecurityDelegationResource();
        resource.delegationService = producer.produceDelegationService(
                producer.produceAttenuator(),
                producer.producePolicy());
        resource.securityIdentity = identity("supervisor-agent", "tenant-alpha", DELEGATION_ROLE, PERMISSIONS);
    }

    @Test
    void createsDelegationFromAuthenticatedIdentityAndIgnoresSpoofedHeaders() {
        SecurityDelegationResource.CreateDelegationRequest request = new SecurityDelegationResource.CreateDelegationRequest(
                "agent-worker-1",
                List.of("workspace.read", "code.analyze"),
                List.of("execute"),
                2,
                1800);

        AtomicReference<SecurityContextSnapshot> capturedParent = new AtomicReference<>();
        DelegationService delegate = resource.delegationService;
        resource.delegationService = new DelegationService() {
            @Override
            public CompletionStage<tech.kayys.andalus.security.delegation.DelegationContext> delegate(
                    SecurityContextSnapshot parent,
                    tech.kayys.andalus.security.delegation.DelegationRequest delegationRequest) {
                capturedParent.set(parent);
                return delegate.delegate(parent, delegationRequest);
            }

            @Override
            public boolean canDelegate(
                    SecurityContextSnapshot parent,
                    tech.kayys.andalus.security.delegation.DelegationRequest delegationRequest) {
                return delegate.canDelegate(parent, delegationRequest);
            }
        };

        Response response = resource.createDelegation("attacker-tenant", "attacker-caller", request);

        assertEquals(201, response.getStatus());
        SecurityDelegationResource.DelegationResponse entity =
                (SecurityDelegationResource.DelegationResponse) response.getEntity();

        assertNotNull(entity);
        assertNotNull(entity.delegationId());
        assertTrue(entity.delegationId().startsWith("del-"));
        assertEquals(List.of("agent-worker-1"), entity.targetAgentIds());
        assertEquals(List.of("workspace.read", "code.analyze"), entity.allowedCapabilities());
        assertEquals(List.of("execute"), entity.allowedActions());
        assertEquals(2, entity.maxHops());
        assertNotNull(entity.issuedAt());
        assertNotNull(entity.expiresAt());

        assertEquals("tenant-alpha", capturedParent.get().tenant().tenantId());
        assertEquals("supervisor-agent", capturedParent.get().principal().id());
        assertEquals(PERMISSIONS, capturedParent.get().attributes().get("permissions"));
    }

    @Test
    void rejectsMissingAuthenticatedIdentity() {
        resource.securityIdentity = null;
        Response response = resource.createDelegation(null, null, validRequest());
        assertEquals(403, response.getStatus());
    }

    @Test
    void rejectsAuthenticatedIdentityWithoutTenant() {
        resource.securityIdentity = identity("supervisor-agent", null, DELEGATION_ROLE, PERMISSIONS);
        Response response = resource.createDelegation(null, null, validRequest());
        assertEquals(403, response.getStatus());
    }

    @Test
    void rejectsCallerWithoutExplicitDelegationRole() {
        resource.securityIdentity = identity("supervisor-agent", "tenant-alpha", Set.of("user"), PERMISSIONS);
        Response response = resource.createDelegation(null, null, validRequest());
        assertEquals(403, response.getStatus());
    }

    @Test
    void rejectsCapabilitiesNotGrantedToCaller() {
        SecurityDelegationResource.CreateDelegationRequest request =
                new SecurityDelegationResource.CreateDelegationRequest(
                        "agent-worker-1", List.of("workspace.admin"), List.of("execute"), 2, 300);
        Response response = resource.createDelegation(null, null, request);
        assertEquals(403, response.getStatus());
    }

    @Test
    void rejectsWildcardDelegationRequests() {
        SecurityDelegationResource.CreateDelegationRequest request =
                new SecurityDelegationResource.CreateDelegationRequest(
                        "agent-worker-1", List.of("*"), List.of("execute"), 2, 300);
        Response response = resource.createDelegation(null, null, request);
        assertEquals(403, response.getStatus());
    }

    @Test
    void rejectsEmptyAudience() {
        SecurityDelegationResource.CreateDelegationRequest request = new SecurityDelegationResource.CreateDelegationRequest(
                "",
                List.of("*"),
                List.of("*"),
                1,
                300);

        Response response = resource.createDelegation(null, null, request);
        assertEquals(400, response.getStatus());
    }

    @Test
    void statusEndpointReturnsSecurityInfo() {
        Response response = resource.status();
        assertEquals(200, response.getStatus());

        Map<?, ?> map = (Map<?, ?>) response.getEntity();
        assertEquals(true, map.get("delegationEnabled"));
    }

    private static SecurityDelegationResource.CreateDelegationRequest validRequest() {
        return new SecurityDelegationResource.CreateDelegationRequest(
                "agent-worker-1", List.of("workspace.read"), List.of("execute"), 2, 300);
    }

    private static SecurityIdentity identity(
            String principalName,
            String tenantId,
            Set<String> roles,
            Set<String> permissions) {
        Map<String, Object> attributes = tenantId == null
                ? Map.of("permissions", permissions)
                : Map.of("tenantId", tenantId, "permissions", permissions);

        return (SecurityIdentity) Proxy.newProxyInstance(
                SecurityIdentity.class.getClassLoader(),
                new Class<?>[] { SecurityIdentity.class },
                (proxy, method, args) -> switch (method.getName()) {
                    case "getPrincipal" -> (java.security.Principal) () -> principalName;
                    case "getRoles" -> roles;
                    case "isAnonymous" -> false;
                    case "getAttribute" -> attributes.get((String) args[0]);
                    case "getAttributes" -> attributes;
                    case "toString" -> "TestSecurityIdentity[" + principalName + "]";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> null;
                });
    }
}
