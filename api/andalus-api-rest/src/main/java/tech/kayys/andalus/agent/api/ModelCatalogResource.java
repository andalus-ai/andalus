package tech.kayys.andalus.agent.api;

import io.quarkus.security.identity.SecurityIdentity;
import jakarta.inject.Inject;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.ForbiddenException;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import tech.kayys.andalus.inference.catalog.ModelCatalogSnapshot;
import tech.kayys.andalus.inference.catalog.ModelDescriptor;
import tech.kayys.andalus.model.catalog.ModelCatalogManager;

import java.security.Principal;
import java.util.List;
import java.util.Objects;

/**
 * Authenticated, read-only view of the deployment-wide model metadata catalog.
 *
 * <p>The current descriptor contract is deployment-scoped rather than
 * tenant-scoped. The authenticated tenant is required at this boundary, but
 * this endpoint does not claim per-tenant provider visibility filtering.
 * Provider credentials, endpoint references, and runtime readiness are never
 * exposed by this resource.</p>
 */
@Path("/api/v1/models")
@Produces(MediaType.APPLICATION_JSON)
public class ModelCatalogResource {

    @Inject
    ModelCatalogManager catalogManager;

    @Inject
    SecurityIdentity securityIdentity;

    @GET
    public ModelCatalogResponse list(
            @QueryParam("providerId") String providerId,
            @QueryParam("capability") String capability,
            @QueryParam("offset") @DefaultValue("0") int offset,
            @QueryParam("limit") @DefaultValue("100") int limit) {
        requireTenantIdentity();
        if (offset < 0) {
            throw new BadRequestException("offset must not be negative");
        }
        if (limit < 1 || limit > 200) {
            throw new BadRequestException("limit must be between 1 and 200");
        }
        if (providerId != null && providerId.isBlank()) {
            throw new BadRequestException("providerId must not be blank when supplied");
        }
        if (capability != null && capability.isBlank()) {
            throw new BadRequestException("capability must not be blank when supplied");
        }

        ModelCatalogSnapshot snapshot = Objects.requireNonNull(catalogManager, "catalogManager is required")
                .snapshot();
        List<ModelSummary> matching = snapshot.models().stream()
                .filter(model -> providerId == null || model.providerId().equals(providerId))
                .filter(model -> capability == null || model.capabilities().contains(capability))
                .map(ModelCatalogResource::summarize)
                .toList();

        int from = Math.min(offset, matching.size());
        int to = Math.min(from + limit, matching.size());
        return new ModelCatalogResponse(
                snapshot.generation(),
                snapshot.capturedAt(),
                matching.size(),
                offset,
                limit,
                matching.subList(from, to));
    }

    private void requireTenantIdentity() {
        SecurityIdentity identity = securityIdentity;
        if (identity == null || identity.isAnonymous() || identity.getPrincipal() == null) {
            throw new ForbiddenException("Authenticated tenant identity is required");
        }
        Principal principal = identity.getPrincipal();
        if (principal.getName() == null || principal.getName().isBlank()) {
            throw new ForbiddenException("Authenticated principal identity is required");
        }
        Object tenantId = identity.getAttribute("tenantId");
        if (!(tenantId instanceof String value) || value.isBlank()) {
            throw new ForbiddenException("Authenticated model catalog requests require a trusted tenantId");
        }
    }

    static ModelSummary summarize(ModelDescriptor descriptor) {
        ModelLimitsSummary limits = descriptor.limits()
                .map(value -> new ModelLimitsSummary(value.contextTokens(), value.outputTokens()))
                .orElse(null);
        ModelProvenanceSummary provenance = new ModelProvenanceSummary(
                descriptor.provenance().source().name(),
                descriptor.provenance().observedAt(),
                descriptor.provenance().expiresAt().orElse(null));

        return new ModelSummary(
                descriptor.providerId(),
                descriptor.modelId(),
                descriptor.displayName().orElse(null),
                descriptor.revision().orElse(null),
                descriptor.capabilities().stream().sorted().toList(),
                limits,
                descriptor.deploymentLocation().map(Enum::name).orElse(null),
                descriptor.streamingSupported().orElse(null),
                descriptor.structuredOutputSupported().orElse(null),
                provenance);
    }

    public record ModelCatalogResponse(
            long catalogGeneration,
            java.time.Instant capturedAt,
            int totalCount,
            int offset,
            int limit,
            List<ModelSummary> models) {
        public ModelCatalogResponse {
            models = List.copyOf(models);
        }
    }

    public record ModelSummary(
            String providerId,
            String modelId,
            String displayName,
            String revision,
            List<String> capabilities,
            ModelLimitsSummary limits,
            String deploymentLocation,
            Boolean streamingSupported,
            Boolean structuredOutputSupported,
            ModelProvenanceSummary provenance) {
        public ModelSummary {
            capabilities = List.copyOf(capabilities);
        }
    }

    public record ModelLimitsSummary(int contextTokens, int outputTokens) {}

    public record ModelProvenanceSummary(
            String source,
            java.time.Instant observedAt,
            java.time.Instant expiresAt) {}
}
