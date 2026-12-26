package tech.kayys.andalus.runtime.plugin;

import org.junit.jupiter.api.Test;
import tech.kayys.andalus.harness.inference.DefaultInferenceRuntime;
import tech.kayys.andalus.inference.InferenceProvider;
import tech.kayys.andalus.inference.ModelInfo;
import tech.kayys.andalus.spi.plugin.Plugin;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RuntimePluginInferenceLifecycleObserverTest {

    @Test
    void registersPluginProviderOnlyAfterActivationAndDrainsBeforeRelease() throws Exception {
        DefaultInferenceRuntime runtime = new DefaultInferenceRuntime(List.of());
        RuntimePluginInferenceLifecycleObserver observer =
                new RuntimePluginInferenceLifecycleObserver(
                        runtime, new tech.kayys.andalus.inference.bridge.PluginInferenceProviderResolver(),
                        Duration.ofSeconds(1));

        Plugin plugin = mock(Plugin.class);
        InferenceProvider provider = mock(InferenceProvider.class);
        when(plugin.id()).thenReturn("plugin-a");
        when(plugin.extensions()).thenReturn(List.of((tech.kayys.andalus.extension.Extension) provider));
        when(provider.listModels()).thenReturn(Set.of("model-a"));
        when(provider.getModelInfo("model-a")).thenReturn(
                new ModelInfo("model-a", "Model A", "provider-a", Set.of(), Map.of()));

        assertFalse(runtime.findProvider("provider-a").isPresent());

        observer.afterStarted(plugin);
        assertTrue(runtime.findProvider("provider-a").isPresent());

        observer.beforeStopping(List.of(plugin));
        assertFalse(runtime.findProvider("provider-a").isPresent());

        observer.afterStopped(List.of(plugin));
    }

    @Test
    void pluginWithoutInferenceExtensionsDoesNotChangeGlobalDispatch() throws Exception {
        DefaultInferenceRuntime runtime = new DefaultInferenceRuntime(List.of());
        RuntimePluginInferenceLifecycleObserver observer =
                new RuntimePluginInferenceLifecycleObserver(
                        runtime, new tech.kayys.andalus.inference.bridge.PluginInferenceProviderResolver(),
                        Duration.ofSeconds(1));
        Plugin plugin = mock(Plugin.class);
        when(plugin.id()).thenReturn("plugin-empty");
        when(plugin.extensions()).thenReturn(List.of());

        observer.afterStarted(plugin);
        observer.beforeStopping(List.of(plugin));
        observer.afterStopped(List.of(plugin));

        assertTrue(runtime.findProvider("missing").isEmpty());
    }
}
