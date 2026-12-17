package tech.kayys.andalus.plugin;

import org.junit.jupiter.api.Test;
import tech.kayys.andalus.extension.Extension;
import tech.kayys.andalus.spi.plugin.Manifest;
import tech.kayys.andalus.spi.plugin.ManifestId;
import tech.kayys.andalus.spi.plugin.PluginState;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DefaultPluginWrapperTest {

    @Test
    void initializesThenStopsExtensionsInReverseOrderAndIsIdempotent() throws Exception {
        List<String> calls = new ArrayList<>();
        Extension first = extension("first", calls, false, false);
        Extension second = extension("second", calls, false, false);
        DefaultPluginWrapper plugin = plugin(first, second);

        plugin.initialize();
        plugin.initialize();
        assertEquals(PluginState.RESOLVED, plugin.state());

        plugin.start();
        plugin.start();
        assertEquals(PluginState.ACTIVE, plugin.state());

        plugin.stop();
        plugin.stop();

        assertEquals(List.of("init:first", "init:second", "stop:second", "stop:first"), calls);
        assertEquals(PluginState.STOPPED, plugin.state());
    }

    @Test
    void rollsBackOnlySuccessfullyInitializedExtensionsWhenInitializationFails() {
        List<String> calls = new ArrayList<>();
        Extension first = extension("first", calls, false, false);
        Extension failing = extension("failing", calls, true, false);
        DefaultPluginWrapper plugin = plugin(first, failing);

        assertThrows(IllegalStateException.class, plugin::initialize);

        assertEquals(List.of("init:first", "init:failing", "stop:first"), calls);
        assertEquals(PluginState.ERROR, plugin.state());
    }

    @Test
    void attemptsEveryShutdownAndReportsFailures() throws Exception {
        List<String> calls = new ArrayList<>();
        DefaultPluginWrapper plugin = plugin(
                extension("first", calls, false, true),
                extension("second", calls, false, true));

        plugin.initialize();
        plugin.start();

        Exception failure = assertThrows(Exception.class, plugin::stop);
        assertEquals(2, failure.getSuppressed().length);
        assertEquals(List.of("init:first", "init:second", "stop:second", "stop:first"), calls);
        assertEquals(PluginState.ERROR, plugin.state());
    }

    @Test
    void rejectsStartingBeforeInitializationAndAllowsEmptyPlugin() throws Exception {
        DefaultPluginWrapper plugin = plugin();
        assertThrows(IllegalStateException.class, plugin::start);
        plugin.initialize();
        plugin.start();
        plugin.stop();
        assertEquals(PluginState.STOPPED, plugin.state());
    }

    private static DefaultPluginWrapper plugin(Extension... extensions) {
        Manifest manifest = (Manifest) Proxy.newProxyInstance(
                Manifest.class.getClassLoader(),
                new Class<?>[]{Manifest.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("id")) {
                        return ManifestId.fromString("plugin-test");
                    }
                    return null;
                });
        return new DefaultPluginWrapper(manifest, DefaultPluginWrapperTest.class.getClassLoader(),
                List.of(extensions));
    }

    private static Extension extension(
            String id, List<String> calls, boolean failInitialize, boolean failShutdown) {
        return (Extension) Proxy.newProxyInstance(
                Extension.class.getClassLoader(),
                new Class<?>[]{Extension.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("initialize")) {
                        calls.add("init:" + id);
                        if (failInitialize) throw new IllegalStateException("init failed: " + id);
                        return null;
                    }
                    if (method.getName().equals("shutdown")) {
                        calls.add("stop:" + id);
                        if (failShutdown) throw new IllegalStateException("stop failed: " + id);
                        return null;
                    }
                    if (method.getName().equals("toString")) return id;
                    return null;
                });
    }
}
