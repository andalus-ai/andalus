package tech.kayys.andalus.provider.routing;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Default in-memory registry seeded from explicitly configured model
 * specifications.
 *
 * <p>Lookup is exact. An unknown model is not synthesized from its name:
 * capabilities, context limits, pricing, latency, quality and deployment
 * location must come from an explicit catalog entry.</p>
 */
public class DefaultModelRegistry implements ModelRegistry {

    private final Map<String, ModelSpec> registry = new ConcurrentHashMap<>();

    public DefaultModelRegistry() {
        for (ModelSpec seed : DefaultModelCatalog.getSeedModels()) {
            registerModel(seed);
        }
    }

    @Override
    public List<ModelSpec> listModels() {
        return registry.values().stream()
                .sorted(java.util.Comparator.comparing(ModelSpec::modelId))
                .toList();
    }

    @Override
    public Optional<ModelSpec> findModel(String modelId) {
        if (modelId == null || modelId.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(registry.get(requireModelId(modelId)));
    }

    @Override
    public void registerModel(ModelSpec spec) {
        if (spec == null) {
            throw new IllegalArgumentException("model specification is required");
        }
        String key = requireModelId(spec.modelId());
        if (spec.providerId() == null || spec.providerId().isBlank()) {
            throw new IllegalArgumentException("model providerId must not be blank");
        }
        registry.put(key, spec);
    }

    private static String requireModelId(String modelId) {
        if (modelId == null || modelId.isBlank()) {
            throw new IllegalArgumentException("modelId must not be blank");
        }
        return modelId.strip();
    }
}
