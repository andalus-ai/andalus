package tech.kayys.andalus.inference.catalog;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class ModelDescriptorBatchTest {

    private static final Instant CAPTURED_AT = Instant.parse("2026-11-29T03:15:00Z");

    @Test
    void sortsAndDefensivelyCopiesDescriptors() {
        var input = new ArrayList<>(List.of(
                descriptor("provider-b", "model-a"),
                descriptor("provider-a", "model-z"),
                descriptor("provider-a", "model-a")));

        ModelDescriptorBatch batch = new ModelDescriptorBatch("operator-config", CAPTURED_AT, input);
        input.clear();

        assertEquals(List.of(
                descriptor("provider-a", "model-a"),
                descriptor("provider-a", "model-z"),
                descriptor("provider-b", "model-a")), batch.descriptors());
        assertThrows(UnsupportedOperationException.class,
                () -> batch.descriptors().add(descriptor("provider-c", "model-c")));
    }

    @Test
    void permitsEmptyCompleteBatch() {
        assertTrue(new ModelDescriptorBatch("provider-api", CAPTURED_AT, List.of())
                .descriptors().isEmpty());
    }

    @Test
    void rejectsInvalidSourceAndDuplicateModelIdentity() {
        assertThrows(IllegalArgumentException.class,
                () -> new ModelDescriptorBatch(" ", CAPTURED_AT, List.of()));
        assertThrows(NullPointerException.class,
                () -> new ModelDescriptorBatch("source", null, List.of()));
        assertThrows(NullPointerException.class,
                () -> new ModelDescriptorBatch("source", CAPTURED_AT, null));
        assertThrows(IllegalArgumentException.class,
                () -> new ModelDescriptorBatch("source", CAPTURED_AT, List.of(
                        descriptor("provider-a", "same"),
                        descriptor("provider-a", "same"))));
    }

    private static ModelDescriptor descriptor(String providerId, String modelId) {
        return new ModelDescriptor(
                providerId, modelId, Optional.empty(), Optional.empty(), Set.of(),
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
                ModelMetadataProvenance.observedFromProvider(CAPTURED_AT));
    }
}
