package tech.kayys.andalus.inference.bridge;

import org.junit.jupiter.api.Test;
import tech.kayys.andalus.extension.Extension;
import tech.kayys.andalus.inference.InferenceProvider;
import tech.kayys.andalus.inference.ModelInfo;
import tech.kayys.andalus.spi.plugin.Plugin;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PluginInferenceProviderResolverTest {

    private final PluginInferenceProviderResolver resolver = new PluginInferenceProviderResolver();

    @Test
    void resolvesOnlyInferenceProvidersDeclaredByPluginExtensions() {
        Plugin plugin = mock(Plugin.class);
        InferenceProvider owned = provider("logical-openai", Set.of("model-a"));
        Extension unrelated = mock(Extension.class);
        when(plugin.id()).thenReturn("plugin.ai.openai");
        when(plugin.extensions()).thenReturn(List.of(unrelated, owned));

        List<PluginInferenceProviderResolver.OwnedProvider> result = resolver.resolve(plugin);

        assertEquals(1, result.size());
        assertEquals("plugin.ai.openai", result.getFirst().pluginId());
        assertEquals("logical-openai", result.getFirst().providerId());
        assertSame(owned, result.getFirst().provider());
        assertSame(owned, delegateOf(result.getFirst()));
    }

    @Test
    void emptyExtensionSetProducesNoProviders() {
        Plugin plugin = mock(Plugin.class);
        when(plugin.id()).thenReturn("plugin.no-inference");
        when(plugin.extensions()).thenReturn(List.of());

        assertTrue(resolver.resolve(plugin).isEmpty());
    }

    @Test
    void rejectsDuplicateLogicalProviderIdsWithinPlugin() {
        Plugin plugin = mock(Plugin.class);
        InferenceProvider first = provider("shared", Set.of("model-a"));
        InferenceProvider second = provider("shared", Set.of("model-b"));
        when(plugin.id()).thenReturn("plugin.duplicate");
        when(plugin.extensions()).thenReturn(List.of(first, second));

        assertThrows(IllegalStateException.class, () -> resolver.resolve(plugin));
    }

    @Test
    void rejectsMissingOrInconsistentLogicalProviderIdentity() {
        Plugin missing = mock(Plugin.class);
        InferenceProvider missingIdProvider = provider(null, Set.of("model-a"));
        when(missing.id()).thenReturn("plugin.missing-id");
        when(missing.extensions()).thenReturn(List.of(missingIdProvider));
        assertThrows(IllegalStateException.class, () -> resolver.resolve(missing));

        Plugin inconsistent = mock(Plugin.class);
        InferenceProvider provider = mock(InferenceProvider.class);
        when(inconsistent.id()).thenReturn("plugin.inconsistent");
        when(inconsistent.extensions()).thenReturn(List.of(provider));
        when(provider.listModels()).thenReturn(Set.of("model-a", "model-b"));
        when(provider.getModelInfo("model-a")).thenReturn(info("provider-a"));
        when(provider.getModelInfo("model-b")).thenReturn(info("provider-b"));
        assertThrows(IllegalStateException.class, () -> resolver.resolve(inconsistent));
    }

    @Test
    void rejectsProviderWithoutModelInventory() {
        Plugin plugin = mock(Plugin.class);
        InferenceProvider provider = mock(InferenceProvider.class);
        when(plugin.id()).thenReturn("plugin.empty-provider");
        when(plugin.extensions()).thenReturn(List.of(provider));
        when(provider.listModels()).thenReturn(Set.of());

        assertThrows(IllegalStateException.class, () -> resolver.resolve(plugin));
    }

    private static InferenceProvider provider(String providerId, Set<String> models) {
        InferenceProvider provider = mock(InferenceProvider.class);
        when(provider.listModels()).thenReturn(models);
        for (String model : models) {
            when(provider.getModelInfo(model)).thenReturn(info(providerId));
        }
        return provider;
    }

    private static ModelInfo info(String providerId) {
        return new ModelInfo("model", "Model", providerId, Set.of(), Map.of());
    }

    private static InferenceProvider delegateOf(PluginInferenceProviderResolver.OwnedProvider owned) {
        // The adapter is intentionally opaque; identity is exposed through the
        // owned provider record and adapter provider ID is the dispatch identity.
        assertEquals(owned.providerId(), owned.adapter().providerId());
        return owned.provider();
    }
}
