package tech.kayys.andalus.plugin;

import tech.kayys.andalus.spi.plugin.MutablePluginRegistry;
import tech.kayys.andalus.spi.plugin.Plugin;
import tech.kayys.andalus.spi.plugin.PluginLifecycleManager;
import tech.kayys.andalus.spi.plugin.PluginRegistry;

import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * High-level orchestration for runtime plugin installation, activation,
 * deactivation, uninstallation, and resource cleanup.
 */
public final class RuntimePluginManager {

    private final RuntimePluginLoader loader;
    private final MutablePluginRegistry registry;
    private final PluginLifecycleManager lifecycleManager;

    private final ConcurrentMap<String, RuntimePluginHandle> handles =
            new ConcurrentHashMap<>();

    public RuntimePluginManager(
            RuntimePluginLoader loader,
            PluginRegistry registry,
            PluginLifecycleManager lifecycleManager) {

        this.loader = Objects.requireNonNull(loader, "loader cannot be null");
        PluginRegistry requiredRegistry = Objects.requireNonNull(registry, "registry cannot be null");
        if (!(requiredRegistry instanceof MutablePluginRegistry mutableRegistry)) {
            throw new IllegalArgumentException(
                    "RuntimePluginManager requires a MutablePluginRegistry for installation");
        }
        this.registry = mutableRegistry;
        this.lifecycleManager = Objects.requireNonNull(lifecycleManager, "lifecycleManager cannot be null");
    }

    public Plugin install(Path jar) throws Exception {
        RuntimePluginHandle handle = loader.load(jar);
        Plugin plugin = handle.plugin();

        RuntimePluginHandle existing = handles.putIfAbsent(plugin.id(), handle);
        if (existing != null) {
            handle.close();
            throw new IllegalStateException("Runtime plugin already installed: " + plugin.id());
        }

        try {
            registry.register(plugin);
            return plugin;
        } catch (RuntimeException e) {
            handles.remove(plugin.id(), handle);
            try {
                handle.close();
            } catch (Exception closeFailure) {
                e.addSuppressed(closeFailure);
            }
            throw e;
        }
    }

    public void enable(String pluginId) throws Exception {
        requireHandle(pluginId);
        lifecycleManager.enablePlugin(pluginId);
    }

    public void disable(String pluginId) throws Exception {
        requireHandle(pluginId);
        lifecycleManager.disablePlugin(pluginId);
    }

    public void uninstall(String pluginId) throws Exception {
        RuntimePluginHandle handle = requireHandle(pluginId);
        lifecycleManager.unloadPlugin(pluginId);
        registry.unregister(pluginId);
        handles.remove(pluginId, handle);
        handle.close();
    }

    public Optional<RuntimePluginHandle> handle(String pluginId) {
        if (pluginId == null || pluginId.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(handles.get(pluginId));
    }

    private RuntimePluginHandle requireHandle(String pluginId) {
        if (pluginId == null || pluginId.isBlank()) {
            throw new IllegalArgumentException("pluginId cannot be null or blank");
        }
        RuntimePluginHandle handle = handles.get(pluginId);
        if (handle == null) {
            throw new IllegalStateException("Runtime plugin is not installed: " + pluginId);
        }
        return handle;
    }
}
