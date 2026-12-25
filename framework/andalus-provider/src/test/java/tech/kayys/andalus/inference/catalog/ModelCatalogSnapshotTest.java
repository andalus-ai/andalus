package tech.kayys.andalus.inference.catalog;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class ModelCatalogSnapshotTest {

    private static final Instant CAPTURED_AT = Instant.parse("2026-11-29T03:00:00Z");

    @Test
    void sortsDescriptorsAndLooksUpByCompositeIdentity() {
        ModelDescriptor providerB = descriptor("provider-b", "shared-model");
        ModelDescriptor providerA = descriptor("provider-a", "shared-model");
        ModelDescriptor other = descriptor("provider-a", "model-z");

        ModelCatalogSnapshot snapshot = ModelCatalogSnapshot.of(
                7, CAPTURED_AT, List.of(other, providerB, providerA));

        assertEquals(7, snapshot.generation());
        assertEquals(CAPTURED_AT, snapshot.capturedAt());
        assertEquals(List.of(other, providerA, providerB), snapshot.models());
        assertEquals(Optional.of(providerA), snapshot.find("provider-a", "shared-model"));
        assertEquals(List.of(providerA, providerB), snapshot.findAll("shared-model"));
        assertEquals(List.of(other, providerA), snapshot.modelsForProvider("provider-a"));
    }

    @Test
    void permitsSameModelIdAcrossProvidersButRejectsDuplicateCompositeIdentity() {
        assertEquals(2, ModelCatalogSnapshot.of(
                1, CAPTURED_AT,
                List.of(descriptor("provider-a", "shared"), descriptor("provider-b", "shared")))
                .modelCount());

        assertThrows(IllegalArgumentException.class, () -> ModelCatalogSnapshot.of(
                1, CAPTURED_AT,
                List.of(descriptor("provider-a", "same"), descriptor("provider-a", "same"))));
    }

    @Test
    void snapshotAndReturnedCollectionsAreImmutable() {
        var descriptors = new java.util.ArrayList<>(List.of(descriptor("provider-a", "model-a")));
        ModelCatalogSnapshot snapshot = ModelCatalogSnapshot.of(1, CAPTURED_AT, descriptors);
        descriptors.clear();

        assertEquals(1, snapshot.modelCount());
        assertThrows(UnsupportedOperationException.class,
                () -> snapshot.models().add(descriptor("provider-b", "model-b")));
        assertThrows(UnsupportedOperationException.class,
                () -> snapshot.modelsForProvider("provider-a").clear());
    }

    @Test
    void rejectsInvalidGenerationAndNullInputs() {
        assertThrows(IllegalArgumentException.class,
                () -> ModelCatalogSnapshot.of(-1, CAPTURED_AT, List.of()));
        assertThrows(NullPointerException.class,
                () -> ModelCatalogSnapshot.of(1, null, List.of()));
        assertThrows(NullPointerException.class,
                () -> ModelCatalogSnapshot.of(1, CAPTURED_AT, null));
        assertThrows(IllegalArgumentException.class,
                () -> new ModelCatalogSnapshot.ModelKey(" ", "model"));
    }

    @Test
    void invalidLookupInputsReturnEmptyResults() {
        ModelCatalogSnapshot snapshot = ModelCatalogSnapshot.of(
                1, CAPTURED_AT, List.of(descriptor("provider-a", "model-a")));

        assertTrue(snapshot.find(null, "model-a").isEmpty());
        assertTrue(snapshot.find("provider-a", " ").isEmpty());
        assertTrue(snapshot.findAll(null).isEmpty());
        assertTrue(snapshot.modelsForProvider(" ").isEmpty());
    }

    private static ModelDescriptor descriptor(String providerId, String modelId) {
        return new ModelDescriptor(
                providerId, modelId, Optional.empty(), Optional.empty(), Set.of(),
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
                ModelMetadataProvenance.observedFromProvider(CAPTURED_AT));
    }
}
