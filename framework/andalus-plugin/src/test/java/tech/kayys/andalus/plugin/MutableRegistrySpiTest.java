package tech.kayys.andalus.plugin;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tech.kayys.andalus.extension.Extension;
import tech.kayys.andalus.spi.capability.Capability;
import tech.kayys.andalus.spi.capability.CapabilityProviderRegistration;
import tech.kayys.andalus.spi.capability.CapabilityType;
import tech.kayys.andalus.spi.capability.MutableCapabilityRegistry;
import tech.kayys.andalus.spi.plugin.MutablePluginRegistry;
import tech.kayys.andalus.spi.plugin.Plugin;
import tech.kayys.andalus.spi.plugin.PluginLifecycleManager;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.nio.file.Files;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MutableRegistrySpiTest {

    @Test
    void runtimePluginManagerSupportsAlternativeMutablePluginRegistry(@TempDir Path tempDir) throws Exception {
        Path jar = tempDir.resolve("plugin.jar");
        createPluginJar(jar, RuntimePluginLoaderTest.ValidTestPlugin.class.getName());

        MutablePluginRegistry registry = new DelegatingPluginRegistry();
        PluginLifecycleManager lifecycle = new DefaultPluginLifecycleManager(registry);
        RuntimePluginManager manager = new RuntimePluginManager(new RuntimePluginLoader(), registry, lifecycle);

        Plugin installed = manager.install(jar);
        assertEquals("valid.test.plugin", installed.id());
        assertTrue(registry.getPlugin(installed.id()).isPresent());

        manager.uninstall(installed.id());
        assertTrue(registry.getPlugin(installed.id()).isEmpty());
    }

    @Test
    void capabilityRegistrarSupportsAlternativeMutableCapabilityRegistry() {
        MutableCapabilityRegistry registry = new DelegatingCapabilityRegistry();
        Plugin plugin = new PluginJarCapabilityLifecycleIntegrationTest.SentimentAnalysisPlugin();
        PluginCapabilityRegistrar registrar = new PluginCapabilityRegistrar(registry);

        List<Capability> registered = registrar.register(plugin);
        assertEquals(1, registered.size());
        assertTrue(registry.contains("capability.nlp.sentiment"));

        registrar.unregister(plugin);
        assertFalse(registry.contains("capability.nlp.sentiment"));
    }

    private static void createPluginJar(Path jar, String providerClass) throws IOException {
        try (JarOutputStream output = new JarOutputStream(Files.newOutputStream(jar))) {
            output.putNextEntry(new JarEntry("META-INF/services/tech.kayys.andalus.spi.plugin.Plugin"));
            output.write(providerClass.getBytes(StandardCharsets.UTF_8));
            output.closeEntry();
        }
    }

    private static final class DelegatingPluginRegistry implements MutablePluginRegistry {
        private final DefaultPluginRegistry delegate = new DefaultPluginRegistry();

        @Override public void register(Plugin plugin) { delegate.register(plugin); }
        @Override public Optional<Plugin> unregister(String id) { return delegate.unregister(id); }
        @Override public Optional<Plugin> getPlugin(String id) { return delegate.getPlugin(id); }
        @Override public List<Plugin> getPlugins() { return delegate.getPlugins(); }
        @Override public List<Extension> getExtensions(String pluginId) { return delegate.getExtensions(pluginId); }
        @Override public <T extends Extension> List<T> getExtensions(Class<T> type) { return delegate.getExtensions(type); }
    }

    private static final class DelegatingCapabilityRegistry implements MutableCapabilityRegistry {
        private final DefaultCapabilityRegistry delegate = new DefaultCapabilityRegistry();

        @Override public void register(String id, String providerId, Capability capability) {
            delegate.register(id, providerId, capability);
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
