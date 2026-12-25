package tech.kayys.andalus.inference.bridge;

import tech.kayys.andalus.inference.InferenceProvider;
import tech.kayys.andalus.inference.ModelInfo;
import tech.kayys.andalus.spi.plugin.Plugin;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Resolves inference providers explicitly owned by a plugin.
 *
 * <p>Ownership is defined only by membership in {@link Plugin#extensions()}.
 * This resolver does not scan ServiceLoader, classloaders, CDI, or global
 * provider inventories. Logical provider IDs come from model metadata and
 * remain distinct from the owning plugin ID.</p>
 */
public final class PluginInferenceProviderResolver {

    /**
     * A provider together with the exact plugin that owns its extension instance.
     */
    public record OwnedProvider(
            String pluginId,
            String providerId,
            InferenceProvider provider,
            AndalusInferenceProviderAdapter adapter) {
    }

    /**
     * Resolves and validates all inference provider extensions declared by a plugin.
     *
     * @throws IllegalArgumentException when plugin identity or extension ownership is invalid
     * @throws IllegalStateException when model inventory or logical provider identity is invalid
     */
    public List<OwnedProvider> resolve(Plugin plugin) {
        if (plugin == null) {
            throw new IllegalArgumentException("plugin cannot be null");
        }
        String pluginId = plugin.id();
        if (pluginId == null || pluginId.isBlank()) {
            throw new IllegalArgumentException("plugin ID must not be blank");
        }
        List<InferenceProvider> providers = new ArrayList<>();
        List<tech.kayys.andalus.extension.Extension> extensions = plugin.extensions();
        if (extensions == null) {
            return List.of();
        }
        for (tech.kayys.andalus.extension.Extension extension : extensions) {
            if (extension instanceof InferenceProvider provider) {
                providers.add(provider);
            }
        }
        providers.sort(Comparator.comparing(provider -> provider.getClass().getName()));

        Map<String, InferenceProvider> identities = new LinkedHashMap<>();
        List<OwnedProvider> resolved = new ArrayList<>();
        for (InferenceProvider provider : providers) {
            String providerId = resolveProviderId(provider);
            InferenceProvider existing = identities.putIfAbsent(providerId, provider);
            if (existing != null) {
                if (existing != provider) {
                    throw new IllegalStateException(
                            "Plugin '" + pluginId + "' contains multiple inference providers with logical ID '"
                                    + providerId + "'");
                }
                continue;
            }
            resolved.add(new OwnedProvider(pluginId, providerId, provider,
                    new AndalusInferenceProviderAdapter(providerId, provider)));
        }
        return List.copyOf(resolved);
    }

    private String resolveProviderId(InferenceProvider provider) {
        Set<String> models;
        try {
            models = provider.listModels();
        } catch (RuntimeException failure) {
            throw new IllegalStateException(
                    "Unable to read model inventory for plugin inference provider "
                            + provider.getClass().getName(), failure);
        }
        if (models == null || models.isEmpty()) {
            throw new IllegalStateException(
                    "Plugin inference provider advertises no models: " + provider.getClass().getName());
        }

        String resolved = null;
        for (String model : models.stream()
                .filter(candidate -> candidate != null && !candidate.isBlank())
                .sorted()
                .toList()) {
            ModelInfo info = provider.getModelInfo(model);
            String candidate = info == null ? null : info.provider();
            if (candidate == null || candidate.isBlank()) {
                throw new IllegalStateException(
                        "Plugin inference provider does not report a logical provider ID for model '"
                                + model + "'");
            }
            candidate = candidate.trim();
            if (resolved == null) {
                resolved = candidate;
            } else if (!resolved.equals(candidate)) {
                throw new IllegalStateException(
                        "Plugin inference provider reports inconsistent logical provider IDs");
            }
        }
        if (resolved == null) {
            throw new IllegalStateException(
                    "Plugin inference provider advertises no valid model identifiers");
        }
        return resolved;
    }
}
