package tech.kayys.andalus.runtime.plugin;

import io.quarkus.test.component.QuarkusComponentTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;
import tech.kayys.andalus.harness.inference.DefaultInferenceRuntime;
import tech.kayys.andalus.harness.inference.InferenceRuntime;
import tech.kayys.andalus.inference.bridge.quarkus.AndalusInferenceRuntimeProducer;
import tech.kayys.andalus.plugin.DefaultPluginLifecycleManager;
import tech.kayys.andalus.plugin.PluginCapabilityRegistrar;
import tech.kayys.andalus.plugin.PluginLifecycleCoordinator;
import tech.kayys.andalus.plugin.RuntimePluginLoader;
import tech.kayys.andalus.plugin.RuntimePluginManager;
import tech.kayys.andalus.spi.plugin.MutablePluginRegistry;
import tech.kayys.andalus.spi.plugin.PluginLifecycleManager;
import tech.kayys.andalus.spi.plugin.PluginRegistry;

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
        assertInstanceOf(PluginLifecycleCoordinator.class, lifecycleManager);
        assertNotNull(delegateLifecycleManager);
    }

    @Test
    void exposesOneInferenceRuntimeThroughConcreteAndPortableTypes() {
        assertNotNull(concreteInferenceRuntime);
        assertSame(concreteInferenceRuntime, inferenceRuntime,
                "InferenceRuntime must be an alias of the concrete dispatch runtime");
    }
}
