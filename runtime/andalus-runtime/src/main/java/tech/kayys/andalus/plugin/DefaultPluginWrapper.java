package tech.kayys.andalus.plugin;

import tech.kayys.andalus.core.Version;
import tech.kayys.andalus.extension.Extension;
import tech.kayys.andalus.spi.plugin.Manifest;
import tech.kayys.andalus.spi.plugin.Plugin;
import tech.kayys.andalus.spi.plugin.PluginState;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Runtime implementation of the Framework plugin lifecycle contract.
 *
 * <p>Extensions currently expose initialize/shutdown hooks only. Plugin start
 * therefore marks the successfully initialized plugin active; it does not
 * invent a separate extension start hook.</p>
 */
final class DefaultPluginWrapper implements Plugin {
    private final String id;
    private final Manifest manifest;
    private final ClassLoader classLoader;
    private final List<Extension> extensions;
    private final List<Extension> initializedExtensions = new ArrayList<>();
    private volatile PluginState state = PluginState.LOADED;

    public DefaultPluginWrapper(String id, Path path) {
        this.id = requireId(id);
        this.manifest = new Manifest(
                id, Version.VERSION_1_0_0, id, null, null,
                List.of(), List.of(), List.of(), List.of(),
                Map.of(), List.of(), null, null, null, Map.of());
        this.classLoader = Thread.currentThread().getContextClassLoader();
        this.extensions = List.of();
    }

    public DefaultPluginWrapper(Manifest manifest, ClassLoader classLoader, List<Extension> extensions) {
        this.manifest = Objects.requireNonNull(manifest, "manifest cannot be null");
        this.id = requireId(manifest.id());
        this.classLoader = Objects.requireNonNull(classLoader, "classLoader cannot be null");
        this.extensions = List.copyOf(Objects.requireNonNull(extensions, "extensions cannot be null"));
        if (this.extensions.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("extensions cannot contain null");
        }
    }

    @Override public String id() { return id; }
    @Override public Manifest manifest() { return manifest; }
    @Override public PluginState state() { return state; }
    @Override public ClassLoader classLoader() { return classLoader; }
    @Override public List<Extension> extensions() { return extensions; }

    @Override
    public synchronized void initialize() throws Exception {
        if (state == PluginState.RESOLVED || state == PluginState.ACTIVE) {
            return;
        }
        requireState(PluginState.LOADED, "initialize");
        try {
            for (Extension extension : extensions) {
                extension.initialize();
                initializedExtensions.add(extension);
            }
            state = PluginState.RESOLVED;
        } catch (Exception initializationFailure) {
            rollbackInitialized(initializationFailure);
            state = PluginState.ERROR;
            throw initializationFailure;
        }
    }

    @Override
    public synchronized void start() {
        if (state == PluginState.ACTIVE) {
            return;
        }
        requireState(PluginState.RESOLVED, "start");
        state = PluginState.STARTING;
        // Extension currently has no start() hook; initialization is its
        // activation preparation phase. Do not claim ACTIVE before it succeeds.
        state = PluginState.ACTIVE;
    }

    @Override
    public synchronized void stop() throws Exception {
        if (state == PluginState.STOPPED) {
            return;
        }
        if (state != PluginState.ACTIVE && state != PluginState.RESOLVED && state != PluginState.ERROR
                && state != PluginState.LOADED) {
            throw new IllegalStateException("Cannot stop plugin " + id + " from state " + state);
        }

        state = PluginState.STOPPING;
        Exception shutdownFailure = shutdownInitializedInReverseOrder();
        state = shutdownFailure == null ? PluginState.STOPPED : PluginState.ERROR;
        if (shutdownFailure != null) {
            throw shutdownFailure;
        }
    }

    private void rollbackInitialized(Exception originalFailure) {
        Exception rollbackFailure = shutdownInitializedInReverseOrder();
        if (rollbackFailure != null) {
            originalFailure.addSuppressed(rollbackFailure);
        }
    }

    private Exception shutdownInitializedInReverseOrder() {
        Exception firstFailure = null;
        for (int i = initializedExtensions.size() - 1; i >= 0; i--) {
            try {
                initializedExtensions.get(i).shutdown();
            } catch (Exception failure) {
                if (firstFailure == null) {
                    firstFailure = new Exception("One or more extensions failed to shut down for plugin " + id);
                }
                firstFailure.addSuppressed(failure);
            }
        }
        initializedExtensions.clear();
        return firstFailure;
    }

    private void requireState(PluginState expected, String operation) {
        if (state != expected) {
            throw new IllegalStateException("Cannot " + operation + " plugin " + id
                    + " from state " + state + "; expected " + expected);
        }
    }

    private static String requireId(String id) {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("plugin id cannot be null or blank");
        }
        return id;
    }
}
