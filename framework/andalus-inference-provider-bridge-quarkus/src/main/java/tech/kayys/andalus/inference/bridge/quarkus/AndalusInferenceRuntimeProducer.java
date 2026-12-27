package tech.kayys.andalus.inference.bridge.quarkus;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.enterprise.inject.Produces;
import jakarta.enterprise.inject.Typed;
import jakarta.inject.Inject;
import tech.kayys.andalus.harness.inference.DefaultInferenceRuntime;
import tech.kayys.andalus.harness.inference.InferenceProviderAdapter;
import tech.kayys.andalus.harness.inference.InferenceRuntime;
import tech.kayys.andalus.inference.InferenceProvider;
import tech.kayys.andalus.inference.ModelInfo;
import tech.kayys.andalus.inference.bridge.AndalusInferenceProviderAdapter;
import tech.kayys.andalus.spi.plugin.Plugin;
import tech.kayys.andalus.spi.plugin.PluginRegistry;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Quarkus composition root for CDI inference providers.
 *
 * <p>Provider instances declared by a registered plugin are excluded from
 * global CDI composition. Their lifecycle belongs to the plugin runtime and
 * they must be published only by its lifecycle observer.</p>
 */
@ApplicationScoped
public class AndalusInferenceRuntimeProducer {

    private static final Logger LOG =
            Logger.getLogger(AndalusInferenceRuntimeProducer.class.getName());

    @Inject
    Instance<PluginRegistry> pluginRegistries;

    @Produces
    @ApplicationScoped
    @Typed(DefaultInferenceRuntime.class)
    public DefaultInferenceRuntime defaultInferenceRuntime(Instance<InferenceProvider> providers) {
        return createRuntime(providers, resolvePluginRegistry());
    }

    @Produces
    @ApplicationScoped
    @Typed(InferenceRuntime.class)
    public InferenceRuntime inferenceRuntime(DefaultInferenceRuntime runtime) {
        return runtime;
    }

    private PluginRegistry resolvePluginRegistry() {
        if (pluginRegistries == null || pluginRegistries.isUnsatisfied()) {
            return null;
        }
        if (pluginRegistries.isAmbiguous()) {
            throw new IllegalStateException("Multiple PluginRegistry beans are available");
        }
        return pluginRegistries.get();
    }

    static DefaultInferenceRuntime createRuntime(Iterable<InferenceProvider> providers) {
        return createRuntime(providers, null);
    }

    static DefaultInferenceRuntime createRuntime(
            Iterable<InferenceProvider> providers,
            PluginRegistry pluginRegistry) {
        Set<InferenceProvider> pluginOwned = pluginOwnedProviders(pluginRegistry);
        List<InferenceProvider> discovered = new ArrayList<>();
        if (providers != null) {
            providers.forEach(provider -> {
                if (provider != null && !pluginOwned.contains(provider)) {
                    discovered.add(provider);
                }
            });
        }
        discovered.sort(Comparator.comparing(provider -> provider.getClass().getName()));

        List<InferenceProviderAdapter> adapters = new ArrayList<>();
        Map<String, String> providerOwners = new LinkedHashMap<>();

        for (InferenceProvider provider : discovered) {
            Set<String> advertisedModels;
            try {
                advertisedModels = provider.listModels();
            } catch (RuntimeException unavailable) {
                LOG.log(Level.WARNING, "Skipping inference provider {0}: model inventory unavailable ({1})",
                        new Object[] { provider.getClass().getName(), unavailable.getClass().getSimpleName() });
                continue;
            }
            if (advertisedModels == null || advertisedModels.isEmpty()) {
                continue;
            }

            String providerId = resolveProviderId(provider, advertisedModels);
            String existingOwner = providerOwners.putIfAbsent(providerId, provider.getClass().getName());
            if (existingOwner != null) {
                List<String> owners = new ArrayList<>(List.of(existingOwner, provider.getClass().getName()));
                owners.sort(String::compareTo);
                throw new IllegalStateException(
                        "Multiple CDI inference providers advertise provider ID '" + providerId
                                + "': " + String.join(", ", owners));
            }
            adapters.add(new AndalusInferenceProviderAdapter(providerId, provider));
        }

        return new DefaultInferenceRuntime(List.copyOf(adapters));
    }

    private static Set<InferenceProvider> pluginOwnedProviders(PluginRegistry registry) {
        Set<InferenceProvider> owned = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        if (registry == null) {
            return owned;
        }
        try {
            List<Plugin> plugins = registry.getPlugins();
            if (plugins == null) {
                throw new IllegalStateException("PluginRegistry returned a null plugin list");
            }
            for (Plugin plugin : plugins) {
                if (plugin == null || plugin.extensions() == null) {
                    continue;
                }
                for (var extension : plugin.extensions()) {
                    if (extension instanceof InferenceProvider provider) {
                        owned.add(provider);
                    }
                }
            }
            return owned;
        } catch (Exception failure) {
            throw new IllegalStateException(
                    "Cannot establish plugin provider ownership; refusing global CDI composition", failure);
        }
    }

    private static String resolveProviderId(InferenceProvider provider, Set<String> models) {
        String resolved = null;
        for (String model : models.stream()
                .filter(candidate -> candidate != null && !candidate.isBlank())
                .sorted()
                .toList()) {
            ModelInfo info = provider.getModelInfo(model);
            String candidate = info == null ? null : info.provider();
            if (candidate == null || candidate.isBlank()) {
                throw new IllegalStateException(
                        "Provider '" + provider.getClass().getName()
                                + "' does not report a provider ID for model '" + model + "'");
            }
            if (resolved == null) {
                resolved = candidate.trim();
            } else if (!resolved.equals(candidate.trim())) {
                throw new IllegalStateException(
                        "Provider '" + provider.getClass().getName()
                                + "' reports inconsistent provider IDs across its models");
            }
        }
        if (resolved == null) {
            throw new IllegalStateException(
                    "Provider '" + provider.getClass().getName() + "' advertises no valid model identifiers");
        }
        return resolved;
    }
}
