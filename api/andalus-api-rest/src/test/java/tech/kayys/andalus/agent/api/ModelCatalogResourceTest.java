package tech.kayys.andalus.agent.api;

import org.junit.jupiter.api.Test;
import tech.kayys.andalus.inference.catalog.ModelDescriptor;
import tech.kayys.andalus.inference.catalog.ModelLimits;
import tech.kayys.andalus.inference.catalog.ModelMetadataProvenance;
import tech.kayys.andalus.inference.catalog.ModelMetadataSource;
import tech.kayys.andalus.model.catalog.ModelCatalogManager;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class ModelCatalogResourceTest {

    private static final Instant OBSERVED_AT = Instant.parse("2026-12-10T12:00:00Z");

    @Test
    void summaryPreservesExactCompositeIdentityAndDeclaredMetadata() {
        ModelDescriptor descriptor = new ModelDescriptor(
                "provider-a",
                "shared/model-v2",
                Optional.of("Friendly model"),
                Optional.of("revision-7"),
                Set.of("text-generation", "tool-calling"),
                Optional.of(new ModelLimits(128_000, 8_000)),
                Optional.of(ModelDescriptor.DeploymentLocation.REMOTE),
                Optional.of(true),
                Optional.empty(),
                new ModelMetadataProvenance(
                        ModelMetadataSource.VERIFIED_REGISTRY,
                        OBSERVED_AT,
                        Optional.empty(),
                        Optional.of("internal-registry-record")));

        ModelCatalogResource.ModelSummary summary = ModelCatalogResource.summarize(descriptor);

        assertEquals("provider-a", summary.providerId());
        assertEquals("shared/model-v2", summary.modelId());
        assertEquals("Friendly model", summary.displayName());
        assertEquals("revision-7", summary.revision());
        assertEquals(java.util.List.of("text-generation", "tool-calling"), summary.capabilities());
        assertEquals(128_000, summary.limits().contextTokens());
        assertEquals("REMOTE", summary.deploymentLocation());
        assertEquals(Boolean.TRUE, summary.streamingSupported());
        assertNull(summary.structuredOutputSupported());
        assertEquals("VERIFIED_REGISTRY", summary.provenance().source());
        assertEquals(OBSERVED_AT, summary.provenance().observedAt());
        assertNull(summary.provenance().expiresAt());
    }

    @Test
    void summaryDoesNotExposeProvenanceReferenceOrCredentials() {
        ModelDescriptor descriptor = new ModelDescriptor(
                "provider-b",
                "model-1",
                Optional.empty(),
                Optional.empty(),
                Set.of(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                new ModelMetadataProvenance(
                        ModelMetadataSource.OPERATOR,
                        OBSERVED_AT,
                        Optional.empty(),
                        Optional.of("secret-or-internal-reference")));

        ModelCatalogResource.ModelSummary summary = ModelCatalogResource.summarize(descriptor);

        assertNull(summary.displayName());
        assertNull(summary.limits());
        assertNull(summary.deploymentLocation());
        assertNull(summary.streamingSupported());
        assertNull(summary.structuredOutputSupported());
        assertEquals("OPERATOR", summary.provenance().source());
    }

    @Test
    void discoverySummaryDistinguishesUnconfiguredEmptyAndUnavailable() {
        assertEquals("NOT_CONFIGURED",
                ModelCatalogResource.summarizeDiscovery(Map.of(), 0).status());

        ModelCatalogManager.SourceStatus notRefreshed =
                new ModelCatalogManager.SourceStatus(null, null, null, false);
        assertEquals("NOT_REFRESHED",
                ModelCatalogResource.summarizeDiscovery(Map.of("source-a", notRefreshed), 0).status());

        ModelCatalogManager.SourceStatus failed =
                new ModelCatalogManager.SourceStatus(null, OBSERVED_AT, "TimeoutException", false);
        assertEquals("UNAVAILABLE",
                ModelCatalogResource.summarizeDiscovery(Map.of("source-a", failed), 0).status());

        ModelCatalogManager.SourceStatus emptySuccess =
                new ModelCatalogManager.SourceStatus(OBSERVED_AT, null, null, true);
        assertEquals("EMPTY",
                ModelCatalogResource.summarizeDiscovery(Map.of("source-a", emptySuccess), 0).status());
    }

    @Test
    void discoverySummaryReportsDegradedLastKnownGoodCatalog() {
        ModelCatalogManager.SourceStatus degraded =
                new ModelCatalogManager.SourceStatus(
                        OBSERVED_AT.minusSeconds(60), OBSERVED_AT, "TimeoutException", true);

        ModelCatalogResource.DiscoverySummary summary =
                ModelCatalogResource.summarizeDiscovery(Map.of("source-a", degraded), 2);

        assertEquals("DEGRADED", summary.status());
        assertEquals(1, summary.sourceCount());
        assertEquals(0, summary.healthySourceCount());
        assertEquals(1, summary.degradedSourceCount());
        assertEquals(0, summary.failedSourceCount());
        assertEquals(OBSERVED_AT, summary.lastAttemptAt());
    }
}
