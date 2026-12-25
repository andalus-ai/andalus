package tech.kayys.andalus.inference.catalog;

import org.junit.jupiter.api.Test;
import tech.kayys.andalus.inference.ModelInfo;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class ModelDescriptorTest {

    private static final Instant OBSERVED_AT = Instant.parse("2026-11-29T02:00:00Z");

    @Test
    void adaptsLegacyModelInfoWithoutInventingOperationalMetadata() {
        ModelInfo legacy = new ModelInfo(
                "model-a", "Model A", "provider-a",
                Set.of("text-generation"), Map.of("vendor", "example"));

        ModelDescriptor descriptor = ModelDescriptor.fromLegacy(legacy, OBSERVED_AT);

        assertEquals("provider-a", descriptor.providerId());
        assertEquals("model-a", descriptor.modelId());
        assertEquals(Optional.of("Model A"), descriptor.displayName());
        assertEquals(Set.of("text-generation"), descriptor.capabilities());
        assertTrue(descriptor.limits().isEmpty());
        assertTrue(descriptor.deploymentLocation().isEmpty());
        assertTrue(descriptor.streamingSupported().isEmpty());
        assertTrue(descriptor.structuredOutputSupported().isEmpty());
        assertEquals(ModelMetadataSource.PROVIDER, descriptor.provenance().source());
        assertEquals(OBSERVED_AT, descriptor.provenance().observedAt());
    }

    @Test
    void rejectsMissingProviderOrModelIdentity() {
        assertThrows(IllegalArgumentException.class,
                () -> ModelDescriptor.fromLegacy(
                        new ModelInfo("model-a", "Model A", null, Set.of(), Map.of()), OBSERVED_AT));
        assertThrows(IllegalArgumentException.class,
                () -> ModelDescriptor.fromLegacy(
                        new ModelInfo(" ", "Model A", "provider-a", Set.of(), Map.of()), OBSERVED_AT));
    }

    @Test
    void explicitLimitsMustBePositiveAndConsistent() {
        assertThrows(IllegalArgumentException.class, () -> new ModelLimits(0, 1));
        assertThrows(IllegalArgumentException.class, () -> new ModelLimits(1024, 2048));
        assertEquals(new ModelLimits(8192, 2048), new ModelLimits(8192, 2048));
    }

    @Test
    void descriptorDefensivelyCopiesCapabilities() {
        var mutable = new java.util.HashSet<>(Set.of("text-generation"));
        ModelDescriptor descriptor = new ModelDescriptor(
                "provider-a", "model-a", Optional.empty(), Optional.empty(), mutable,
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
                ModelMetadataProvenance.observedFromProvider(OBSERVED_AT));

        mutable.add("image-input");

        assertEquals(Set.of("text-generation"), descriptor.capabilities());
        assertThrows(UnsupportedOperationException.class,
                () -> descriptor.capabilities().add("audio-input"));
    }

    @Test
    void rejectsExpiredBeforeObservedProvenance() {
        assertThrows(IllegalArgumentException.class, () -> new ModelMetadataProvenance(
                ModelMetadataSource.OPERATOR,
                OBSERVED_AT,
                Optional.of(OBSERVED_AT.minusSeconds(1)),
                Optional.empty()));
    }
}
