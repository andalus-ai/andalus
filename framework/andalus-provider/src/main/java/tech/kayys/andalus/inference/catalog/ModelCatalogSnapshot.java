package tech.kayys.andalus.inference.catalog;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Immutable, deterministic view of model descriptors observed at one point in
 * time.
 *
 * <p>The key is the composite provider/model identity. A model ID shared by
 * multiple providers is therefore represented by multiple entries and remains
 * ambiguous to callers that do not specify a provider.</p>
 *
 * <p>This value type does not discover providers, refresh metadata, retain
 * provider instances, or define stale-data policy. Those lifecycle concerns
 * belong to the runtime composition root that already owns provider discovery.</p>
 */
public final class ModelCatalogSnapshot {

    private static final Comparator<ModelDescriptor> DESCRIPTOR_ORDER =
            Comparator.comparing(ModelDescriptor::providerId)
                    .thenComparing(ModelDescriptor::modelId);

    private final long generation;
    private final Instant capturedAt;
    private final List<ModelDescriptor> models;
    private final Map<ModelKey, ModelDescriptor> byKey;

    private ModelCatalogSnapshot(
            long generation,
            Instant capturedAt,
            Collection<ModelDescriptor> descriptors) {
        if (generation < 0) {
            throw new IllegalArgumentException("generation must not be negative");
        }
        this.generation = generation;
        this.capturedAt = Objects.requireNonNull(capturedAt, "capturedAt is required");

        List<ModelDescriptor> ordered = new ArrayList<>();
        Map<ModelKey, ModelDescriptor> index = new HashMap<>();
        for (ModelDescriptor descriptor : Objects.requireNonNull(descriptors, "descriptors are required")) {
            ModelDescriptor value = Objects.requireNonNull(descriptor, "descriptor must not be null");
            ModelKey key = new ModelKey(value.providerId(), value.modelId());
            if (index.putIfAbsent(key, value) != null) {
                throw new IllegalArgumentException(
                        "Duplicate model descriptor for provider '" + key.providerId()
                                + "' and model '" + key.modelId() + "'");
            }
            ordered.add(value);
        }
        ordered.sort(DESCRIPTOR_ORDER);
        this.models = List.copyOf(ordered);
        this.byKey = Map.copyOf(index);
    }

    /** Creates a snapshot from already discovered and validated descriptors. */
    public static ModelCatalogSnapshot of(
            long generation,
            Instant capturedAt,
            Collection<ModelDescriptor> descriptors) {
        return new ModelCatalogSnapshot(generation, capturedAt, descriptors);
    }

    public long generation() {
        return generation;
    }

    public Instant capturedAt() {
        return capturedAt;
    }

    /** Returns descriptors in stable provider-ID then model-ID order. */
    public List<ModelDescriptor> models() {
        return models;
    }

    public int modelCount() {
        return models.size();
    }

    public Optional<ModelDescriptor> find(String providerId, String modelId) {
        if (providerId == null || providerId.isBlank() || modelId == null || modelId.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(byKey.get(new ModelKey(providerId, modelId)));
    }

    /**
     * Returns every provider's declaration for a model ID. More than one
     * result is intentionally preserved; callers must not silently choose.
     */
    public List<ModelDescriptor> findAll(String modelId) {
        if (modelId == null || modelId.isBlank()) {
            return List.of();
        }
        return models.stream().filter(model -> model.modelId().equals(modelId)).toList();
    }

    public List<ModelDescriptor> modelsForProvider(String providerId) {
        if (providerId == null || providerId.isBlank()) {
            return List.of();
        }
        return models.stream().filter(model -> model.providerId().equals(providerId)).toList();
    }

    /** Composite identity for a descriptor within a snapshot. */
    public record ModelKey(String providerId, String modelId) {
        public ModelKey {
            providerId = requireIdentifier(providerId, "providerId");
            modelId = requireIdentifier(modelId, "modelId");
        }

        private static String requireIdentifier(String value, String field) {
            if (value == null || value.isBlank()) {
                throw new IllegalArgumentException(field + " must not be blank");
            }
            return value.trim();
        }
    }
}
