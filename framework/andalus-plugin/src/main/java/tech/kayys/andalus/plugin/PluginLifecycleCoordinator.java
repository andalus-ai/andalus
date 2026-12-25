package tech.kayys.andalus.plugin;

import tech.kayys.andalus.spi.plugin.Dependency;
import tech.kayys.andalus.spi.plugin.Plugin;
import tech.kayys.andalus.spi.plugin.PluginLifecycleManager;
import tech.kayys.andalus.spi.plugin.PluginRegistry;
import tech.kayys.andalus.spi.plugin.PluginState;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Coordinates plugin lifecycle transitions with capability publication and
 * host-owned lifecycle observers.
 *
 * <p>Observers run after activation and before shutdown. A host can use these
 * hooks to publish optional runtime adapters or withdraw/drain them without
 * making the plugin framework depend on those optional subsystems.</p>
 */
public final class PluginLifecycleCoordinator implements PluginLifecycleManager {

    private final PluginLifecycleManager delegate;
    private final PluginRegistry plugins;
    private final PluginCapabilityRegistrar capabilities;
    private final PluginLifecycleObserver observer;
    private final ConcurrentMap<String, ReentrantLock> locks = new ConcurrentHashMap<>();
    private final Set<String> publishedProviders = ConcurrentHashMap.newKeySet();
    private final Set<String> observedPlugins = ConcurrentHashMap.newKeySet();

    public PluginLifecycleCoordinator(
            PluginLifecycleManager delegate,
            PluginRegistry plugins,
            PluginCapabilityRegistrar capabilities) {
        this(delegate, plugins, capabilities, PluginLifecycleObserver.noop());
    }

    public PluginLifecycleCoordinator(
            PluginLifecycleManager delegate,
            PluginRegistry plugins,
            PluginCapabilityRegistrar capabilities,
            PluginLifecycleObserver observer) {
        this.delegate = Objects.requireNonNull(delegate, "delegate cannot be null");
        this.plugins = Objects.requireNonNull(plugins, "plugins cannot be null");
        this.capabilities = Objects.requireNonNull(capabilities, "capabilities cannot be null");
        this.observer = Objects.requireNonNull(observer, "observer cannot be null");
    }

    @Override
    public void enablePlugin(String id) throws Exception {
        withPluginLock(id, () -> {
            List<Plugin> candidates = plugins.getPlugins();
            requirePlugin(id);
            Exception lifecycleFailure = null;
            try {
                delegate.enablePlugin(id);
            } catch (Exception startupFailure) {
                lifecycleFailure = startupFailure;
            }

            try {
                observeActivePlugins(candidates);
                publishCapabilitiesForActivePlugins(candidates);
            } catch (Exception publicationFailure) {
                if (lifecycleFailure == null) {
                    lifecycleFailure = publicationFailure;
                } else {
                    lifecycleFailure.addSuppressed(publicationFailure);
                }
                List<Plugin> active = activePlugins(candidates);
                boolean safeToStop = true;
                try {
                    observer.beforeStopping(dependentFirst(active));
                } catch (Exception observerFailure) {
                    lifecycleFailure.addSuppressed(observerFailure);
                    safeToStop = false;
                }
                if (safeToStop) {
                    try {
                        delegate.disablePlugin(id);
                    } catch (Exception rollbackFailure) {
                        lifecycleFailure.addSuppressed(rollbackFailure);
                    }
                    try {
                        withdrawCapabilitiesForStoppedPlugins(candidates);
                        clearStoppedObservations(candidates);
                    } catch (Exception cleanupFailure) {
                        lifecycleFailure.addSuppressed(cleanupFailure);
                    }
                }
            }

            if (lifecycleFailure != null) {
                throw lifecycleFailure;
            }
        });
    }

    @Override
    public void disablePlugin(String id) throws Exception {
        withPluginLock(id, () -> {
            List<Plugin> candidates = plugins.getPlugins();
            requirePlugin(id);
            List<Plugin> affected = affectedActivePlugins(id, candidates);
            observer.beforeStopping(dependentFirst(affected));
            delegate.disablePlugin(id);
            withdrawCapabilitiesForStoppedPlugins(candidates);
            clearStoppedObservations(candidates);
        });
    }

    @Override
    public void unloadPlugin(String id) throws Exception {
        withPluginLock(id, () -> {
            List<Plugin> candidates = plugins.getPlugins();
            requirePlugin(id);
            List<Plugin> affected = affectedActivePlugins(id, candidates);
            observer.beforeStopping(dependentFirst(affected));
            delegate.unloadPlugin(id);
            withdrawCapabilitiesForStoppedPlugins(candidates);
            clearStoppedObservations(candidates);
        });
    }

    @Override
    public PluginState getPluginState(String id) throws Exception {
        return delegate.getPluginState(id);
    }

    private void observeActivePlugins(List<Plugin> candidates) throws Exception {
        for (Plugin candidate : candidates) {
            String pluginId = candidate.id();
            if (observedPlugins.contains(pluginId)
                    || delegate.getPluginState(pluginId) != PluginState.ACTIVE) {
                continue;
            }
            observer.afterStarted(candidate);
            observedPlugins.add(pluginId);
        }
    }

    private void publishCapabilitiesForActivePlugins(List<Plugin> candidates) throws Exception {
        for (Plugin candidate : candidates) {
            String providerId = candidate.id();
            if (publishedProviders.contains(providerId)
                    || delegate.getPluginState(providerId) != PluginState.ACTIVE) {
                continue;
            }
            capabilities.register(candidate);
            publishedProviders.add(providerId);
        }
    }

    private void withdrawCapabilitiesForStoppedPlugins(List<Plugin> candidates) throws Exception {
        RuntimeException cleanupFailure = null;
        for (Plugin candidate : candidates) {
            String providerId = candidate.id();
            if (!publishedProviders.contains(providerId)) {
                continue;
            }

            boolean removed = plugins.getPlugin(providerId).isEmpty();
            if (!removed) {
                PluginState state = delegate.getPluginState(providerId);
                removed = state == PluginState.STOPPED
                        || state == PluginState.LOADED
                        || state == PluginState.RESOLVED;
            }
            if (!removed) {
                continue;
            }

            try {
                capabilities.unregister(candidate);
                publishedProviders.remove(providerId);
            } catch (RuntimeException failure) {
                if (cleanupFailure == null) {
                    cleanupFailure = failure;
                } else {
                    cleanupFailure.addSuppressed(failure);
                }
            }
        }
        if (cleanupFailure != null) {
            throw cleanupFailure;
        }
    }

    private void clearStoppedObservations(List<Plugin> candidates) throws Exception {
        List<Plugin> stopped = new ArrayList<>();
        for (Plugin candidate : candidates) {
            String pluginId = candidate.id();
            boolean removed = plugins.getPlugin(pluginId).isEmpty();
            if (!removed) {
                PluginState state = delegate.getPluginState(pluginId);
                removed = state == PluginState.STOPPED
                        || state == PluginState.LOADED
                        || state == PluginState.RESOLVED;
            }
            if (removed) {
                stopped.add(candidate);
            }
        }
        if (!stopped.isEmpty()) {
            // Release host-owned resources only after the delegate confirms stop.
            observer.afterStopped(List.copyOf(stopped));
            stopped.forEach(plugin -> observedPlugins.remove(plugin.id()));
        }
    }

    private List<Plugin> activePlugins(List<Plugin> candidates) throws Exception {
        List<Plugin> active = new ArrayList<>();
        for (Plugin candidate : candidates) {
            if (delegate.getPluginState(candidate.id()) == PluginState.ACTIVE) {
                active.add(candidate);
            }
        }
        return List.copyOf(active);
    }

    private List<Plugin> affectedActivePlugins(String targetId, List<Plugin> candidates) throws Exception {
        List<Plugin> affected = new ArrayList<>();
        for (Plugin candidate : candidates) {
            if (delegate.getPluginState(candidate.id()) == PluginState.ACTIVE
                    && (candidate.id().equals(targetId)
                    || dependsTransitivelyOn(candidate, targetId, new LinkedHashSet<>()))) {
                affected.add(candidate);
            }
        }
        return List.copyOf(affected);
    }

    /**
     * Orders shutdown callbacks dependent-first. This order is independent of
     * registry enumeration order and follows declared, non-provided dependencies.
     */
    private List<Plugin> dependentFirst(List<Plugin> affected) throws Exception {
        List<Plugin> ordered = new ArrayList<>();
        Set<String> visited = new LinkedHashSet<>();
        for (Plugin plugin : affected) {
            appendDependents(plugin, affected, visited, ordered);
        }
        return List.copyOf(ordered);
    }

    private void appendDependents(
            Plugin dependency,
            List<Plugin> affected,
            Set<String> visited,
            List<Plugin> ordered) throws Exception {
        if (!visited.add(dependency.id())) {
            return;
        }
        for (Plugin candidate : affected) {
            if (!candidate.id().equals(dependency.id())
                    && dependsTransitivelyOn(candidate, dependency.id(), new LinkedHashSet<>())) {
                appendDependents(candidate, affected, visited, ordered);
            }
        }
        ordered.add(dependency);
    }

    private boolean dependsTransitivelyOn(Plugin plugin, String targetId, Set<String> visited) throws Exception {
        if (!visited.add(plugin.id()) || plugin.manifest() == null
                || plugin.manifest().dependencies() == null) {
            return false;
        }
        for (Dependency dependency : plugin.manifest().dependencies()) {
            if (dependency == null || dependency.isProvided()) {
                continue;
            }
            if (targetId.equals(dependency.id())) {
                return true;
            }
            Optional<Plugin> dependencyPlugin;
            try {
                dependencyPlugin = plugins.getPlugin(dependency.id());
            } catch (Exception lookupFailure) {
                throw new IllegalStateException(
                        "Unable to resolve plugin dependency '" + dependency.id()
                                + "' while preparing lifecycle transition", lookupFailure);
            }
            if (dependencyPlugin.isPresent()
                    && dependsTransitivelyOn(dependencyPlugin.get(), targetId, visited)) {
                return true;
            }
        }
        return false;
    }

    private Plugin requirePlugin(String id) throws Exception {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("pluginId cannot be null or blank");
        }
        Optional<Plugin> plugin = plugins.getPlugin(id);
        return plugin.orElseThrow(() ->
                new IllegalStateException("Plugin is not registered: " + id));
    }

    private void withPluginLock(String id, CheckedAction action) throws Exception {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("pluginId cannot be null or blank");
        }
        ReentrantLock lock = locks.computeIfAbsent(id, ignored -> new ReentrantLock());
        lock.lock();
        try {
            action.run();
        } finally {
            lock.unlock();
        }
    }

    @FunctionalInterface
    private interface CheckedAction {
        void run() throws Exception;
    }
}
