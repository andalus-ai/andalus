package tech.kayys.andalus.runtime.plugin;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;
import jakarta.enterprise.inject.Typed;
import tech.kayys.andalus.plugin.DefaultCapabilityRegistry;
import tech.kayys.andalus.plugin.DefaultPluginLifecycleManager;
import tech.kayys.andalus.plugin.DefaultPluginRegistry;
import tech.kayys.andalus.plugin.PluginCapabilityRegistrar;
import tech.kayys.andalus.plugin.PluginLifecycleCoordinator;
import tech.kayys.andalus.plugin.PluginLifecycleObserver;
import tech.kayys.andalus.plugin.RuntimePluginLoader;
import tech.kayys.andalus.plugin.RuntimePluginManager;
import tech.kayys.andalus.spi.capability.CapabilityRegistry;
import tech.kayys.andalus.spi.plugin.PluginLifecycleManager;
import tech.kayys.andalus.spi.plugin.PluginRegistry;

/**
 * Single CDI composition root for Runtime Core's dynamic plugin subsystem.
 *
 * <p>All plugin operations, source-aware inference composition and lifecycle
 * observation share the same application-scoped registry and runtime.</p>
 */
@ApplicationScoped
public class RuntimePluginComposition {

    @Produces
    @ApplicationScoped
    public DefaultPluginRegistry pluginRegistry() {
        return new DefaultPluginRegistry();
    }

    @Produces
    @ApplicationScoped
    @Typed(DefaultCapabilityRegistry.class)
    public DefaultCapabilityRegistry capabilityRegistry() {
        return new DefaultCapabilityRegistry();
    }

    @Produces
    @ApplicationScoped
    @Typed(DefaultPluginLifecycleManager.class)
    public DefaultPluginLifecycleManager delegateLifecycleManager(PluginRegistry registry) {
        return new DefaultPluginLifecycleManager(registry);
    }

    @Produces
    @ApplicationScoped
    @Typed(PluginCapabilityRegistrar.class)
    public PluginCapabilityRegistrar pluginCapabilityRegistrar(
            DefaultCapabilityRegistry registry) {
        return new PluginCapabilityRegistrar((CapabilityRegistry) registry);
    }

    @Produces
    @ApplicationScoped
    @Typed(RuntimePluginLoader.class)
    public RuntimePluginLoader runtimePluginLoader() {
        return new RuntimePluginLoader();
    }

    @Produces
    @ApplicationScoped
    @Typed(PluginLifecycleManager.class)
    public PluginLifecycleManager coordinatedLifecycleManager(
            DefaultPluginLifecycleManager delegate,
            PluginRegistry registry,
            PluginCapabilityRegistrar capabilityRegistrar,
            PluginLifecycleObserver observer) {
        return new PluginLifecycleCoordinator(delegate, registry, capabilityRegistrar, observer);
    }

    @Produces
    @ApplicationScoped
    @Typed(RuntimePluginManager.class)
    public RuntimePluginManager runtimePluginManager(
            RuntimePluginLoader loader,
            PluginRegistry registry,
            PluginLifecycleManager lifecycleManager) {
        return new RuntimePluginManager(loader, registry, lifecycleManager);
    }
}
