package tech.kayys.andalus.agent.api;

import org.junit.jupiter.api.Test;
import tech.kayys.andalus.inference.catalog.ModelDescriptor;
import tech.kayys.andalus.inference.catalog.ModelLimits;
import tech.kayys.andalus.inference.catalog.ModelMetadataProvenance;
import tech.kayys.andalus.inference.catalog.ModelMetadataSource;

import java.time.Instant;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class ModelCatalogResourceTest {

    @Test
    void summaryPreservesExactCompositeIdentityAndDeclaredMetadata() {
        Instant observedAt = Instant.parse("2026-12-10T12:00:00Z");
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
                        observedAt,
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
        assertEquals(observedAt, summary.provenance().observedAt());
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
                        Instant.parse("2026-12-10T12:00:00Z"),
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
}
