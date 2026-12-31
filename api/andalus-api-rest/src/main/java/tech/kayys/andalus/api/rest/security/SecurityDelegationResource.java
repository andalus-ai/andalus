package tech.kayys.andalus.api.rest.security;

import io.quarkus.security.Authenticated;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import tech.kayys.andalus.security.delegation.DelegationAudience;
import tech.kayys.andalus.security.delegation.DelegationConstraints;
import tech.kayys.andalus.security.delegation.DelegationContext;
import tech.kayys.andalus.security.delegation.DelegationRequest;
import tech.kayys.andalus.security.delegation.DelegationService;
import tech.kayys.andalus.security.identity.Principal;
import tech.kayys.andalus.security.propagation.SecurityContextSnapshot;
import tech.kayys.andalus.security.tenant.TenantContext;

import java.time.Duration;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * REST endpoint for creating attenuated Andalus security delegations.
 *
 * <p>Caller and tenant headers are retained for wire compatibility only. They
 * are deliberately ignored: authority is derived from the authenticated
 * Quarkus SecurityIdentity.</p>
 */
@Path("/api/v1/security")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class SecurityDelegationResource {

    @Inject
    DelegationService delegationService;

    @Inject
    SecurityIdentity securityIdentity;

    /**
     * Creates an attenuated child delegation.
     *
     * @param ignoredTenantHeader untrusted legacy header; never used for identity
     * @param ignoredCallerHeader untrusted legacy header; never used for identity
     */
    @POST
    @Authenticated
    @Path("/delegations")
    public Response createDelegation(
            @HeaderParam("X-Tenant-Id") String ignoredTenantHeader,
            @HeaderParam("X-Caller-Id") String ignoredCallerHeader,
            CreateDelegationRequest request) {

        if (request == null || request.audience() == null || request.audience().isBlank()) {
            return Response.status(Response.Status.BAD_REQUEST)
                    .entity(Map.of("error", "audience is required"))
                    .build();
        }

        try {
            SecurityContextSnapshot parent = trustedParent();
            DelegationConstraints constraints = new DelegationConstraints(
                    request.allowedCapabilities(),
                    request.allowedActions(),
                    request.maxHops());

            long ttlSeconds = request.lifetimeSeconds() > 0 ? request.lifetimeSeconds() : 3600;
            if (ttlSeconds > 3600) {
                return Response.status(Response.Status.BAD_REQUEST)
                        .entity(Map.of("error", "lifetimeSeconds must not exceed 3600"))
                        .build();
            }

            DelegationRequest delegationRequest = new DelegationRequest(
                    DelegationAudience.of(request.audience().trim()),
                    constraints,
                    Duration.ofSeconds(ttlSeconds),
                    Map.of());

            DelegationContext result = delegationService.delegate(parent, delegationRequest)
                    .toCompletableFuture()
                    .join();

            DelegationResponse response = new DelegationResponse(
                    result.id().value(),
                    result.audience().targetAgentIds(),
                    result.constraints().allowedCapabilities(),
                    result.constraints().allowedActions(),
                    result.constraints().maxHops(),
                    result.issuedAt().toString(),
                    result.expiresAt().toString(),
                    result.parent().map(value -> value.value()).orElse(null));

            return Response.status(Response.Status.CREATED).entity(response).build();
        } catch (SecurityException error) {
            return Response.status(Response.Status.FORBIDDEN)
                    .entity(Map.of("error", "Delegation denied"))
                    .build();
        } catch (Exception error) {
            return Response.status(Response.Status.FORBIDDEN)
                    .entity(Map.of("error", "Delegation denied"))
                    .build();
        }
    }

    private SecurityContextSnapshot trustedParent() {
        SecurityIdentity identity = securityIdentity;
        if (identity == null || identity.isAnonymous() || identity.getPrincipal() == null) {
            throw new SecurityException("An authenticated caller is required");
        }

        String principalId = identity.getPrincipal().getName();
        if (principalId == null || principalId.isBlank()) {
            throw new SecurityException("Authenticated principal is missing a stable name");
        }

        Object tenantClaim = identity.getAttribute("tenantId");
        if (!(tenantClaim instanceof String tenantId) || tenantId.isBlank()) {
            throw new SecurityException("Authenticated caller has no trusted tenant");
        }

        Set<String> roles = identity.getRoles() == null ? Set.of() : Set.copyOf(identity.getRoles());
        Set<String> permissions = concreteClaims(identity.getAttribute("permissions"));
        Principal principal = Principal.user(principalId, roles);

        return new SecurityContextSnapshot(
                principal,
                TenantContext.of(tenantId),
                Optional.empty(),
                Map.of("permissions", permissions));
    }

    private Set<String> concreteClaims(Object value) {
        if (value == null) {
            return Set.of();
        }
        if (!(value instanceof Collection<?> claims)) {
            throw new SecurityException("Authenticated permissions claim must be a collection");
        }

        Set<String> result = new LinkedHashSet<>();
        for (Object claim : claims) {
            if (!(claim instanceof String permission)
                    || permission.isBlank()
                    || "*".equals(permission.trim())) {
                throw new SecurityException("Authenticated permissions must be concrete non-blank values");
            }
            result.add(permission.trim());
        }
        return Set.copyOf(result);
    }

    @GET
    @Path("/status")
    public Response status() {
        return Response.ok(Map.of(
                "security", "Andalus Multi-Tenant Attenuated Security",
                "version", "0.1.3",
                "delegationEnabled", true
        )).build();
    }

    public record CreateDelegationRequest(
            String audience,
            List<String> allowedCapabilities,
            List<String> allowedActions,
            int maxHops,
            long lifetimeSeconds
    ) {}

    public record DelegationResponse(
            String delegationId,
            List<String> targetAgentIds,
            List<String> allowedCapabilities,
            List<String> allowedActions,
            int maxHops,
            String issuedAt,
            String expiresAt,
            String parentDelegationId
    ) {}
}
