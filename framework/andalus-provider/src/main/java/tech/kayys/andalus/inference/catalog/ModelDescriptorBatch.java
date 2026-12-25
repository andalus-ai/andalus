package tech.kayys.andalus.inference.catalog;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * One complete, immutable response from a {@link ModelDescriptorSource}.
 *
 * <p>An empty descriptor list is a valid, authoritative empty result. A source
 * that cannot produce a complete result must complete its stage exceptionally;
 * callers can then retain their last-known-good catalog rather than publishing
 * a partial response as if it were complete.</p>
 */
public record ModelDescriptorBatch(
        String sourceId,
        Instant capturedAt,
        List<ModelDescriptor> descriptors
) {
    public ModelDescriptorBatch {
        sourceId = requireIdentifier(sourceId, "sourceId");
        Objects.requireNonNull(capturedAt, "capturedAt is required");
        Objects.requireNonNull(descriptors, "descriptors are required");

        List<ModelDescriptor> copy = new ArrayList<>(descriptors.size());
        Set<ModelCatalogSnapshot.ModelKey> identities = new HashSet<>();
        for (ModelDescriptor descriptor : descriptors) {
            ModelDescriptor value = Objects.requireNonNull(descriptor, "descriptor must not be null");
            ModelCatalogSnapshot.ModelKey key =
                    new ModelCatalogSnapshot.ModelKey(value.providerId(), value.modelId());
            if (!identities.add(key)) {
                throw new IllegalArgumentException(
                        "Duplicate model descriptor for provider '" + key.providerId()
                                + "' and model '" + key.modelId() + "'");
            }
            copy.add(value);
        }
        copy.sort(Comparator.comparing(ModelDescriptor::providerId)
                .thenComparing(ModelDescriptor::modelId));
        descriptors = List.copyOf(copy);
    }

    private static String requireIdentifier(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value.trim();
    }
}
