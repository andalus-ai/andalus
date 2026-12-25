package tech.kayys.andalus.plugin;

import org.junit.jupiter.api.Test;
import tech.kayys.andalus.spi.plugin.Plugin;
import tech.kayys.andalus.spi.plugin.PluginLifecycleManager;
import tech.kayys.andalus.spi.plugin.PluginState;
import tech.kayys.andalus.spi.capability.Capability;
import tech.kayys.andalus.spi.capability.CapabilityProvider;
import tech.kayys.andalus.spi.capability.CapabilityType;
import tech.kayys.andalus.spi.capability.CapabilityProviderRegistration;
import tech.kayys.andalus.spi.capability.MutableCapabilityRegistry;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PluginLifecycleCoordinatorTest {

    @Test
    void publishesCapabilitiesOnlyAfterSuccessfulEnableAndWithdrawsAfterStop() throws Exception {
        DefaultPluginRegistry plugins = new DefaultPluginRegistry();
        Plugin plugin = new PluginJarCapabilityLifecycleIntegrationTest.SentimentAnalysisPlugin();
        plugins.register(plugin);

        DefaultCapabilityRegistry capabilityRegistry = new DefaultCapabilityRegistry();
        PluginCapabilityRegistrar registrar = new PluginCapabilityRegistrar(capabilityRegistry);
        RecordingLifecycle lifecycle = new RecordingLifecycle();
        PluginLifecycleCoordinator coordinator =
                new PluginLifecycleCoordinator(lifecycle, plugins, registrar);

        assertFalse(capabilityRegistry.contains("capability.nlp.sentiment"));
        coordinator.enablePlugin(plugin.id());
        assertEquals(1, capabilityRegistry.providersOf("capability.nlp.sentiment").size());
        assertEquals(PluginState.ACTIVE, coordinator.getPluginState(plugin.id()));

        coordinator.enablePlugin(plugin.id());
        assertEquals(1, capabilityRegistry.providersOf("capability.nlp.sentiment").size());

        coordinator.disablePlugin(plugin.id());
        assertFalse(capabilityRegistry.contains("capability.nlp.sentiment"));
        assertEquals(PluginState.STOPPED, coordinator.getPluginState(plugin.id()));
    }

    @Test
    void failedStopKeepsCapabilitiesPublishedForStillRunningPlugin() throws Exception {
        DefaultPluginRegistry plugins = new DefaultPluginRegistry();
        Plugin plugin = new PluginJarCapabilityLifecycleIntegrationTest.SentimentAnalysisPlugin();
        plugins.register(plugin);
        DefaultCapabilityRegistry capabilityRegistry = new DefaultCapabilityRegistry();

        PluginLifecycleCoordinator coordinator = new PluginLifecycleCoordinator(
                new RecordingLifecycle() {
                    @Override public void disablePlugin(String id) {
                        throw new IllegalStateException("stop failed");
                    }
                }, plugins, new PluginCapabilityRegistrar(capabilityRegistry));

        coordinator.enablePlugin(plugin.id());
        assertThrows(IllegalStateException.class, () -> coordinator.disablePlugin(plugin.id()));
        assertTrue(capabilityRegistry.contains("capability.nlp.sentiment"));
    }

    @Test
    void doesNotNotifyAfterStoppedWhenDelegateShutdownFails() throws Exception {
        DefaultPluginRegistry plugins = new DefaultPluginRegistry();
        Plugin plugin = pluginWithId("plugin.stop-failure-observer");
        plugins.register(plugin);
        List<String> events = new java.util.ArrayList<>();
        PluginLifecycleCoordinator coordinator = new PluginLifecycleCoordinator(
                new RecordingLifecycle() {
                    @Override public void disablePlugin(String id) {
                        throw new IllegalStateException("stop failed");
                    }
                },
                plugins,
                new PluginCapabilityRegistrar(new DefaultCapabilityRegistry()),
                new PluginLifecycleObserver() {
                    @Override public void afterStopped(List<Plugin> stopped) {
                        events.add("after-stopped");
                    }
                });

        coordinator.enablePlugin(plugin.id());
        assertThrows(IllegalStateException.class, () -> coordinator.disablePlugin(plugin.id()));
        assertTrue(events.isEmpty());
    }

    @Test
    void registrationFailureTriggersPluginStopRollback() throws Exception {
        DefaultPluginRegistry plugins = new DefaultPluginRegistry();
        Plugin plugin = new PluginJarCapabilityLifecycleIntegrationTest.SentimentAnalysisPlugin();
        plugins.register(plugin);
        RecordingLifecycle lifecycle = new RecordingLifecycle();

        PluginLifecycleCoordinator coordinator = new PluginLifecycleCoordinator(
                lifecycle, plugins, new PluginCapabilityRegistrar(new FailingCapabilityRegistry()));

        assertThrows(IllegalStateException.class, () -> coordinator.enablePlugin(plugin.id()));
        assertEquals(1, lifecycle.disableCalls);
        assertEquals(PluginState.STOPPED, coordinator.getPluginState(plugin.id()));
    }

    @Test
    void publishesSuccessfullyStartedDependenciesWhenLaterActivationFails() throws Exception {
        DefaultPluginRegistry plugins = new DefaultPluginRegistry();
        Plugin root = pluginWithId("plugin.failing-root");
        Plugin dependency = pluginWithId("plugin.started-dependency");
        plugins.register(root);
        plugins.register(dependency);

        DefaultCapabilityRegistry capabilityRegistry = new DefaultCapabilityRegistry();
        PluginLifecycleCoordinator coordinator = new PluginLifecycleCoordinator(
                new PartialActivationFailureLifecycle(root.id(), dependency.id()),
                plugins, new PluginCapabilityRegistrar(capabilityRegistry));

        assertThrows(IllegalStateException.class, () -> coordinator.enablePlugin(root.id()));

        assertEquals(1, capabilityRegistry.providersOf("capability.nlp.sentiment").size());
        assertEquals(dependency.id(),
                capabilityRegistry.providersOf("capability.nlp.sentiment").getFirst().providerId());
        assertEquals(PluginState.ERROR, coordinator.getPluginState(root.id()));
        assertEquals(PluginState.ACTIVE, coordinator.getPluginState(dependency.id()));
    }

    @Test
    void publishesCapabilitiesForDependenciesActivatedByLifecycleManager() throws Exception {
        DefaultPluginRegistry plugins = new DefaultPluginRegistry();
        Plugin first = pluginWithId("plugin.root");
        Plugin dependency = pluginWithId("plugin.required");
        plugins.register(first);
        plugins.register(dependency);

        DefaultCapabilityRegistry capabilityRegistry = new DefaultCapabilityRegistry();
        DependencyActivatingLifecycle lifecycle =
                new DependencyActivatingLifecycle(List.of(first.id(), dependency.id()));
        PluginLifecycleCoordinator coordinator = new PluginLifecycleCoordinator(
                lifecycle, plugins, new PluginCapabilityRegistrar(capabilityRegistry));

        coordinator.enablePlugin(first.id());

        assertEquals(2, capabilityRegistry.providersOf("capability.nlp.sentiment").size());
        assertEquals(PluginState.ACTIVE, coordinator.getPluginState(first.id()));
        assertEquals(PluginState.ACTIVE, coordinator.getPluginState(dependency.id()));
    }

    @Test
    void withdrawsCapabilitiesForDependentsStoppedByLifecycleManager() throws Exception {
        DefaultPluginRegistry plugins = new DefaultPluginRegistry();
        Plugin first = pluginWithId("plugin.first");
        Plugin dependent = pluginWithId("plugin.dependent");
        plugins.register(first);
        plugins.register(dependent);

        DefaultCapabilityRegistry capabilityRegistry = new DefaultCapabilityRegistry();
        CascadingLifecycle lifecycle = new CascadingLifecycle();
        PluginLifecycleCoordinator coordinator = new PluginLifecycleCoordinator(
                lifecycle, plugins, new PluginCapabilityRegistrar(capabilityRegistry));

        coordinator.enablePlugin(first.id());
        coordinator.enablePlugin(dependent.id());
        assertEquals(2, capabilityRegistry.providersOf("capability.nlp.sentiment").size());

        // The delegate models dependency shutdown: stopping the first plugin also
        // stops the dependent. Both provider publications must be withdrawn.
        coordinator.disablePlugin(first.id());

        assertFalse(capabilityRegistry.contains("capability.nlp.sentiment"));
        assertEquals(PluginState.STOPPED, coordinator.getPluginState(first.id()));
        assertEquals(PluginState.STOPPED, coordinator.getPluginState(dependent.id()));
    }


    @Test
    void invokesHostObserverAfterActivationAndBeforeShutdown() throws Exception {
        DefaultPluginRegistry plugins = new DefaultPluginRegistry();
        Plugin plugin = pluginWithId("plugin.observed");
        plugins.register(plugin);
        List<String> events = new java.util.ArrayList<>();
        RecordingLifecycle lifecycle = new RecordingLifecycle() {
            @Override public void disablePlugin(String id) {
                events.add("delegate-stop");
                super.disablePlugin(id);
            }
        };
        PluginLifecycleObserver observer = new PluginLifecycleObserver() {
            @Override public void afterStarted(Plugin started) {
                events.add("after-start:" + started.id());
            }
            @Override public void beforeStopping(List<Plugin> stopping) {
                events.add("before-stop:" + stopping.getFirst().id());
            }
            @Override public void afterStopped(List<Plugin> stopped) {
                events.add("after-stop:" + stopped.getFirst().id());
            }
        };
        PluginLifecycleCoordinator coordinator = new PluginLifecycleCoordinator(
                lifecycle, plugins, new PluginCapabilityRegistrar(new DefaultCapabilityRegistry()), observer);

        coordinator.enablePlugin(plugin.id());
        coordinator.disablePlugin(plugin.id());

        assertEquals(List.of("after-start:" + plugin.id(),
                "before-stop:" + plugin.id(), "delegate-stop", "after-stop:" + plugin.id()), events);
    }

    @Test
    void observerFailurePreventsPluginShutdown() throws Exception {
        DefaultPluginRegistry plugins = new DefaultPluginRegistry();
        Plugin plugin = pluginWithId("plugin.drain-timeout");
        plugins.register(plugin);
        RecordingLifecycle lifecycle = new RecordingLifecycle();
        PluginLifecycleCoordinator coordinator = new PluginLifecycleCoordinator(
                lifecycle,
                plugins,
                new PluginCapabilityRegistrar(new DefaultCapabilityRegistry()),
                new PluginLifecycleObserver() {
                    @Override public void beforeStopping(List<Plugin> stopping) {
                        throw new IllegalStateException("drain timed out");
                    }
                });

        coordinator.enablePlugin(plugin.id());

        assertThrows(IllegalStateException.class, () -> coordinator.disablePlugin(plugin.id()));
        assertEquals(0, lifecycle.disableCalls);
        assertEquals(PluginState.ACTIVE, coordinator.getPluginState(plugin.id()));
    }

    private static Plugin pluginWithId(String id) {
        SentimentAnalysisPluginDelegate delegate = new SentimentAnalysisPluginDelegate();
        return (Plugin) Proxy.newProxyInstance(
                PluginLifecycleCoordinatorTest.class.getClassLoader(),
                new Class<?>[] { Plugin.class, CapabilityProvider.class },
                (proxy, method, args) -> {
                    if ("id".equals(method.getName())) {
                        return id;
                    }
                    if ("providerId".equals(method.getName())) {
                        return id;
                    }
                    try {
                        return method.invoke(delegate.plugin, args);
                    } catch (InvocationTargetException failure) {
                        throw failure.getCause();
                    }
                });
    }

    private static final class SentimentAnalysisPluginDelegate {
        private final Plugin plugin = new PluginJarCapabilityLifecycleIntegrationTest.SentimentAnalysisPlugin();
    }

    private static final class PartialActivationFailureLifecycle implements PluginLifecycleManager {
        private final String rootId;
        private final String dependencyId;
        private final Map<String, PluginState> states = new ConcurrentHashMap<>();

        private PartialActivationFailureLifecycle(String rootId, String dependencyId) {
            this.rootId = rootId;
            this.dependencyId = dependencyId;
            states.put(rootId, PluginState.LOADED);
            states.put(dependencyId, PluginState.LOADED);
        }

        @Override public void enablePlugin(String id) {
            states.put(dependencyId, PluginState.ACTIVE);
            states.put(rootId, PluginState.ERROR);
            throw new IllegalStateException("root plugin failed after dependency startup");
        }
        @Override public void disablePlugin(String id) {
            states.replaceAll((provider, state) ->
                    state == PluginState.ACTIVE ? PluginState.STOPPED : state);
        }
        @Override public void unloadPlugin(String id) { states.remove(id); }
        @Override public PluginState getPluginState(String id) {
            return states.getOrDefault(id, PluginState.LOADED);
        }
    }

    private static final class DependencyActivatingLifecycle implements PluginLifecycleManager {
        private final Map<String, PluginState> states = new ConcurrentHashMap<>();

        private DependencyActivatingLifecycle(List<String> pluginIds) {
            pluginIds.forEach(id -> states.put(id, PluginState.LOADED));
        }

        @Override public void enablePlugin(String id) {
            // Model dependency resolution: enabling the requested root starts
            // every plugin in the resolved dependency closure.
            states.replaceAll((provider, state) -> PluginState.ACTIVE);
        }
        @Override public void disablePlugin(String id) {
            states.replaceAll((provider, state) -> PluginState.STOPPED);
        }
        @Override public void unloadPlugin(String id) { states.remove(id); }
        @Override public PluginState getPluginState(String id) {
            return states.getOrDefault(id, PluginState.LOADED);
        }
    }

    private static final class CascadingLifecycle implements PluginLifecycleManager {
        private final Map<String, PluginState> states = new ConcurrentHashMap<>();

        @Override public void enablePlugin(String id) { states.put(id, PluginState.ACTIVE); }
        @Override public void disablePlugin(String id) {
            states.replaceAll((provider, state) -> PluginState.STOPPED);
        }
        @Override public void unloadPlugin(String id) { states.remove(id); }
        @Override public PluginState getPluginState(String id) {
            return states.getOrDefault(id, PluginState.LOADED);
        }
    }

    private static class RecordingLifecycle implements PluginLifecycleManager {
        private PluginState state = PluginState.LOADED;
        private int disableCalls;

        @Override public void enablePlugin(String id) { state = PluginState.ACTIVE; }
        @Override public void disablePlugin(String id) { disableCalls++; state = PluginState.STOPPED; }
        @Override public void unloadPlugin(String id) { state = PluginState.STOPPED; }
        @Override public PluginState getPluginState(String id) { return state; }
    }

    private static final class FailingCapabilityRegistry implements MutableCapabilityRegistry {
        private final DefaultCapabilityRegistry delegate = new DefaultCapabilityRegistry();

        @Override public void register(String id, String providerId, Capability capability) {
            throw new IllegalStateException("registration failed");
        }
        @Override public void unregister(String id, String providerId) { delegate.unregister(id, providerId); }
        @Override public void unregisterAll(String providerId) { delegate.unregisterAll(providerId); }
        @Override public boolean contains(String id) { return delegate.contains(id); }
        @Override public Optional<Capability> find(String id) { return delegate.find(id); }
        @Override public List<Capability> findAll() { return delegate.findAll(); }
        @Override public List<Capability> findByType(CapabilityType type) { return delegate.findByType(type); }
        @Override public Optional<String> providerOf(String id) { return delegate.providerOf(id); }
        @Override public List<String> capabilitiesOf(String providerId) { return delegate.capabilitiesOf(providerId); }
        @Override public List<CapabilityProviderRegistration> providersOf(String id) { return delegate.providersOf(id); }
        @Override public List<CapabilityProviderRegistration> allProviderRegistrations() {
            return delegate.allProviderRegistrations();
        }
    }
}
