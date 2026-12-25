package tech.kayys.andalus.plugin;

import tech.kayys.andalus.spi.plugin.Plugin;

import java.util.List;

/**
 * Host-owned side-effect hook around plugin lifecycle transitions.
 *
 * <p>Observers may publish host capabilities after activation or withdraw and
 * drain host resources before shutdown. The plugin framework does not depend
 * on inference, transport, storage, or other optional runtime subsystems.</p>
 */
public interface PluginLifecycleObserver {

    /**
     * Called after the delegate has successfully activated a plugin.
     */
    default void afterStarted(Plugin plugin) throws Exception {
    }

    /**
     * Called before any plugin in the supplied shutdown set is stopped.
     *
     * <p>The list is ordered dependent-first. Implementations must complete
     * withdrawal/draining for the entire set or throw; the coordinator will
     * not proceed with plugin shutdown after an observer failure.</p>
     */
    default void beforeStopping(List<Plugin> dependentFirst) throws Exception {
    }

    /**
     * Called after the delegate has successfully stopped or unloaded the supplied
     * plugins. Hosts may release retained handles only for plugins in this list.
     */
    default void afterStopped(List<Plugin> stopped) throws Exception {
    }

    static PluginLifecycleObserver noop() {
        return new PluginLifecycleObserver() {
        };
    }
}
