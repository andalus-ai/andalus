package tech.kayys.andalus.model.catalog;

import org.junit.jupiter.api.Test;
import tech.kayys.andalus.harness.inference.planning.InferenceCandidate;
import tech.kayys.andalus.inference.catalog.ModelDescriptor;
import tech.kayys.andalus.inference.catalog.ModelLimits;
import tech.kayys.andalus.inference.catalog.ModelMetadataProvenance;
import tech.kayys.andalus.inference.catalog.ModelMetadataSource;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class ModelCatalogCandidateFactoryTest {

    private static final Instant OBSERVED_AT = Instant.parse("2026-11-29T00:00:00Z");

    @Test
    void preservesExactProviderAndModelIdentityAndStableOrdering() {
        ModelDescriptor zulu = descriptor("zulu", "shared-model", Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty());
        ModelDescriptor alpha = descriptor("alpha", "shared-model", Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty());

        List<InferenceCandidate> candidates =
                ModelCatalogCandidateFactory.fromDescriptors(List.of(zulu, alpha));

        assertEquals(
                List.of(
                        InferenceCandidate.candidateIdFor("alpha", "shared-model"),
                        InferenceCandidate.candidateIdFor("zulu", "shared-model")),
                candidates.stream().map(InferenceCandidate::candidateId).toList());
        assertEquals("alpha", candidates.get(0).providerId());
        assertEquals("shared-model", candidates.get(0).modelId());
    }

    @Test
    void candidateIdentityDoesNotCollideWhenIdsContainSeparators() {
        ModelDescriptor first = descriptor("a:b", "c", Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty());
        ModelDescriptor second = descriptor("a", "b:c", Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty());

        List<InferenceCandidate> candidates =
                ModelCatalogCandidateFactory.fromDescriptors(List.of(first, second));

        assertEquals(2, candidates.size());
        assertNotEquals(candidates.get(0).candidateId(), candidates.get(1).candidateId());
    }

    @Test
    void keepsUnknownMetadataUnknownAndPreservesProvenance() {
        ModelDescriptor descriptor = descriptor("local-provider", "model-a",
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());

        InferenceCandidate candidate = ModelCatalogCandidateFactory
                .fromDescriptors(List.of(descriptor)).getFirst();

        assertTrue(candidate.declaredMetadata().isPresent());
        assertTrue(candidate.declaredMetadata().orElseThrow().local().isEmpty());
        assertTrue(candidate.declaredMetadata().orElseThrow().maxContextTokens().isEmpty());
        assertTrue(candidate.declaredMetadata().orElseThrow().supportsStreaming().isEmpty());
        assertEquals("OPERATOR", candidate.metadata().get("catalog.provenance.source"));
    }

    @Test
    void mapsOnlyExplicitDeploymentLimitsAndFeatureDeclarations() {
        ModelDescriptor descriptor = descriptor("aqli", "model-b",
                Optional.of(ModelDescriptor.DeploymentLocation.LOCAL),
                Optional.of(new ModelLimits(32768, 4096)),
                Optional.of(false), Optional.of(true));

        InferenceCandidate candidate = ModelCatalogCandidateFactory
                .fromDescriptors(List.of(descriptor)).getFirst();

        var metadata = candidate.declaredMetadata().orElseThrow();
        assertEquals(Optional.of(true), metadata.local());
        assertEquals(Optional.of(32768L), metadata.maxContextTokens());
        assertEquals(Optional.of(4096L), metadata.maxOutputTokens());
        assertEquals(Optional.of(false), metadata.supportsStreaming());
        assertEquals(Optional.of(true), metadata.supportsStructuredOutput());
    }

    @Test
    void excludesDescriptorsWhoseProvenanceHasExpired() {
        ModelDescriptor expired = new ModelDescriptor(
                "provider-a", "expired-model", Optional.empty(), Optional.empty(),
                Set.of("text-generation"), Optional.of(new ModelLimits(8192, 2048)),
                Optional.of(ModelDescriptor.DeploymentLocation.LOCAL),
                Optional.of(true), Optional.of(true),
                new ModelMetadataProvenance(ModelMetadataSource.OPERATOR, OBSERVED_AT,
                        Optional.of(OBSERVED_AT.plusSeconds(60)), Optional.of("expired-fixture")));
        ModelDescriptor current = descriptor("provider-b", "current-model",
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());

        List<InferenceCandidate> candidates = ModelCatalogCandidateFactory.fromDescriptors(
                List.of(expired, current), OBSERVED_AT.plusSeconds(60));

        assertEquals(1, candidates.size());
        assertEquals("current-model", candidates.getFirst().modelId());
    }

    @Test
    void retainsNonExpiringAndNotYetExpiredDescriptors() {
        ModelDescriptor noExpiry = descriptor("provider-a", "no-expiry",
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
        ModelDescriptor futureExpiry = new ModelDescriptor(
                "provider-b", "future-expiry", Optional.empty(), Optional.empty(),
                Set.of("text-generation"), Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty(),
                new ModelMetadataProvenance(ModelMetadataSource.OPERATOR, OBSERVED_AT,
                        Optional.of(OBSERVED_AT.plusSeconds(120)), Optional.of("future-fixture")));

        List<InferenceCandidate> candidates = ModelCatalogCandidateFactory.fromDescriptors(
                List.of(noExpiry, futureExpiry), OBSERVED_AT.plusSeconds(60));

        assertEquals(2, candidates.size());
    }

    @Test
    void rejectsNullDescriptorCollectionAndEntries() {
        assertThrows(NullPointerException.class,
                () -> ModelCatalogCandidateFactory.fromDescriptors(null));
        assertThrows(IllegalArgumentException.class,
                () -> ModelCatalogCandidateFactory.fromDescriptors(
                        java.util.Arrays.asList((ModelDescriptor) null)));
    }

    private static ModelDescriptor descriptor(
            String providerId,
            String modelId,
            Optional<ModelDescriptor.DeploymentLocation> location,
            Optional<ModelLimits> limits,
            Optional<Boolean> streaming,
            Optional<Boolean> structured) {
        return new ModelDescriptor(
                providerId, modelId, Optional.empty(), Optional.empty(),
                Set.of("text-generation"), limits, location, streaming, structured,
                new ModelMetadataProvenance(ModelMetadataSource.OPERATOR, OBSERVED_AT,
                        Optional.empty(), Optional.of("test-fixture")));
    }
}
