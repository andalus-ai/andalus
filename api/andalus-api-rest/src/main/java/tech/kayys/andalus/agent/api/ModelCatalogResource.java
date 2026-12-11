package tech.kayys.andalus.agent.api;

import io.quarkus.security.identity.SecurityIdentity;
import org.eclipse.microprofile.config.inject.ConfigProperty;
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
import java.time.Instant;
import java.util.List;
import java.util.Map;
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

    @ConfigProperty(name = "andalus.model-catalog.visibility", defaultValue = "disabled")
    String visibilityMode;

    @GET
    public ModelCatalogResponse list(
            @QueryParam("providerId") String providerId,
            @QueryParam("capability") String capability,
            @QueryParam("offset") @DefaultValue("0") int offset,
            @QueryParam("limit") @DefaultValue("100") int limit) {
        requireTenantIdentity();
        if (!"deployment".equalsIgnoreCase(visibilityMode)) {
            throw new ForbiddenException("Model catalog API is disabled; configure deployment visibility explicitly");
        }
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

        ModelCatalogManager manager = Objects.requireNonNull(catalogManager, "catalogManager is required");
        ModelCatalogSnapshot snapshot = manager.snapshot();
        List<ModelSummary> matching = snapshot.models().stream()
                .filter(model -> providerId == null || model.providerId().equals(providerId))
                .filter(model -> capability == null || model.capabilities().contains(capability))
                .map(ModelCatalogResource::summarize)
                .toList();

        int from = Math.min(offset, matching.size());
        int to = (int) Math.min((long) from + limit, matching.size());
        return new ModelCatalogResponse(
                snapshot.generation(),
                snapshot.capturedAt(),
                matching.size(),
                offset,
                limit,
                summarizeDiscovery(manager.sourceStatuses(), snapshot.modelCount()),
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
                descriptor.deploymentLocation().map(location -> location.name()).orElse(null),
                descriptor.streamingSupported().orElse(null),
                descriptor.structuredOutputSupported().orElse(null),
                provenance);
    }

    static DiscoverySummary summarizeDiscovery(
            Map<String, ModelCatalogManager.SourceStatus> sources,
            int modelCount) {
        int sourceCount = sources.size();
        if (sourceCount == 0) {
            return new DiscoverySummary("NOT_CONFIGURED", 0, 0, 0, 0, null);
        }

        int healthy = 0;
        int degraded = 0;
        int failed = 0;
        Instant lastAttemptAt = null;
        int neverAttempted = 0;
        for (ModelCatalogManager.SourceStatus source : sources.values()) {
            Instant successfulAt = source.lastSuccessfulAt();
            Instant failedAt = source.lastFailureAt();
            if (successfulAt == null && failedAt == null) {
                neverAttempted++;
            } else if (failedAt != null && source.hasLastKnownGood()) {
                degraded++;
            } else if (failedAt != null) {
                failed++;
            } else if (successfulAt != null) {
                healthy++;
            }
            if (successfulAt != null && (lastAttemptAt == null || successfulAt.isAfter(lastAttemptAt))) {
                lastAttemptAt = successfulAt;
            }
            if (failedAt != null && (lastAttemptAt == null || failedAt.isAfter(lastAttemptAt))) {
                lastAttemptAt = failedAt;
            }
        }

        String status;
        if (neverAttempted == sourceCount) {
            status = "NOT_REFRESHED";
        } else if (healthy == 0 && degraded == 0) {
            status = "UNAVAILABLE";
        } else if (failed > 0 || degraded > 0 || neverAttempted > 0) {
            status = "DEGRADED";
        } else if (modelCount == 0) {
            status = "EMPTY";
        } else {
            status = "AVAILABLE";
        }
        return new DiscoverySummary(status, sourceCount, healthy, degraded, failed, lastAttemptAt);
    }

    public record ModelCatalogResponse(
            long catalogGeneration,
            Instant capturedAt,
            int totalCount,
            int offset,
            int limit,
            DiscoverySummary discovery,
            List<ModelSummary> models) {
        public ModelCatalogResponse {
            models = List.copyOf(models);
        }
    }

    public record DiscoverySummary(
            String status,
            int sourceCount,
            int healthySourceCount,
            int degradedSourceCount,
            int failedSourceCount,
            Instant lastAttemptAt) {}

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
            Instant observedAt,
            Instant expiresAt) {}
}
