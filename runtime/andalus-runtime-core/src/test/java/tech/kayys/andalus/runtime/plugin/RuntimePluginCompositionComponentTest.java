package tech.kayys.andalus.runtime.plugin;

import io.quarkus.test.component.QuarkusComponentTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;
import tech.kayys.andalus.harness.inference.DefaultInferenceRuntime;
import tech.kayys.andalus.harness.inference.InferenceRuntime;
import tech.kayys.andalus.inference.InferenceProvider;
import tech.kayys.andalus.inference.ModelInfo;
import tech.kayys.andalus.inference.bridge.quarkus.AndalusInferenceRuntimeProducer;
import tech.kayys.andalus.plugin.DefaultManifest;
import tech.kayys.andalus.plugin.DefaultPluginLifecycleManager;
import tech.kayys.andalus.plugin.PluginCapabilityRegistrar;
import tech.kayys.andalus.plugin.PluginLifecycleCoordinator;
import tech.kayys.andalus.plugin.RuntimePluginLoader;
import tech.kayys.andalus.plugin.RuntimePluginManager;
import tech.kayys.andalus.spi.plugin.MutablePluginRegistry;
import tech.kayys.andalus.spi.plugin.PluginLifecycleManager;
import tech.kayys.andalus.spi.plugin.PluginRegistry;
import tech.kayys.andalus.spi.plugin.ManifestId;
import tech.kayys.andalus.spi.plugin.Plugin;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Verifies the host CDI graph, including the Framework inference producer.
 */
@QuarkusComponentTest(value = {
        RuntimePluginComposition.class,
        RuntimePluginInferenceLifecycleObserver.class,
        AndalusInferenceRuntimeProducer.class
})
class RuntimePluginCompositionComponentTest {

    @Inject
    PluginRegistry pluginRegistry;

    @Inject
    MutablePluginRegistry mutablePluginRegistry;

    @Inject
    DefaultPluginLifecycleManager delegateLifecycleManager;

    @Inject
    PluginLifecycleManager lifecycleManager;

    @Inject
    RuntimePluginLoader pluginLoader;

    @Inject
    RuntimePluginManager pluginManager;

    @Inject
    PluginCapabilityRegistrar capabilityRegistrar;

    @Inject
    DefaultInferenceRuntime concreteInferenceRuntime;

    @Inject
    InferenceRuntime inferenceRuntime;

    @Test
    void composesOneAuthoritativeRegistryAndLifecycleGraph() {
        assertNotNull(pluginManager);
        assertNotNull(pluginLoader);
        assertNotNull(capabilityRegistrar);
        assertSame(pluginRegistry, mutablePluginRegistry,
                "PluginRegistry and MutablePluginRegistry must be the same instance");
        assertInstanceOf(PluginLifecycleCoordinator.class,
                io.quarkus.arc.ClientProxy.unwrap(lifecycleManager));
        assertNotNull(delegateLifecycleManager);
    }

    @Test
    void exposesOneInferenceRuntimeThroughConcreteAndPortableTypes() {
        assertNotNull(concreteInferenceRuntime);
        assertSame(
                unwrap(concreteInferenceRuntime),
                unwrap(inferenceRuntime),
                "InferenceRuntime must be an alias of the concrete dispatch runtime");
    }

    private static Object unwrap(Object instance) {
        while (instance instanceof io.quarkus.arc.ClientProxy proxy) {
            instance = proxy.arc_contextualInstance();
        }
        return instance;
    }

    @Test
    void pluginActivationPublishesOwnedInferenceProviderAndDisableDrainsIt() throws Exception {
        Plugin plugin = mock(Plugin.class);
        InferenceProvider provider = mock(InferenceProvider.class);
        when(plugin.id()).thenReturn("component-plugin");
        when(plugin.manifest()).thenReturn(DefaultManifest.builder()
                .id(ManifestId.random())
                .name("component-plugin")
                .build());
        when(plugin.classLoader()).thenReturn(getClass().getClassLoader());
        when(plugin.extensions()).thenReturn(List.of((tech.kayys.andalus.extension.Extension) provider));
        when(provider.listModels()).thenReturn(Set.of("component-model"));
        when(provider.getModelInfo("component-model")).thenReturn(
                new ModelInfo("component-model", "Component model", "component-provider", Set.of(), Map.of()));

        mutablePluginRegistry.register(plugin);
        lifecycleManager.enablePlugin("component-plugin");

        assertTrue(concreteInferenceRuntime.findProvider("component-provider").isPresent(),
                "Plugin provider must be published after successful activation");

        lifecycleManager.disablePlugin("component-plugin");

        assertFalse(concreteInferenceRuntime.findProvider("component-provider").isPresent(),
                "Plugin provider must be withdrawn before plugin resources are stopped");
    }
}
