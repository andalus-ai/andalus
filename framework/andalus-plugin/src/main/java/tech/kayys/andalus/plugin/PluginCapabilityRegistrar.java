package tech.kayys.andalus.plugin;

import tech.kayys.andalus.spi.capability.Capability;
import tech.kayys.andalus.spi.capability.CapabilityRegistry;
import tech.kayys.andalus.spi.capability.MutableCapabilityRegistry;
import tech.kayys.andalus.spi.plugin.Plugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public final class PluginCapabilityRegistrar {

    private final MutableCapabilityRegistry registry;
    private final PluginCapabilityDiscovery discovery;

    public PluginCapabilityRegistrar(CapabilityRegistry registry) {
        this(registry, new PluginCapabilityDiscovery());
    }

    public PluginCapabilityRegistrar(
            CapabilityRegistry registry,
            PluginCapabilityDiscovery discovery) {
        CapabilityRegistry requiredRegistry = Objects.requireNonNull(registry, "registry cannot be null");
        if (!(requiredRegistry instanceof MutableCapabilityRegistry mutableRegistry)) {
            throw new IllegalArgumentException(
                    "PluginCapabilityRegistrar requires a MutableCapabilityRegistry");
        }
        this.registry = mutableRegistry;
        this.discovery = Objects.requireNonNull(discovery, "discovery cannot be null");
    }

    public List<Capability> register(Plugin plugin) {
        Objects.requireNonNull(plugin, "plugin cannot be null");
        String providerId = Objects.requireNonNull(plugin.id(), "plugin.id() cannot be null");
        if (providerId.isBlank()) {
            throw new IllegalArgumentException("plugin.id() cannot be blank");
        }

        CapabilityDiscoveryResult result = discovery.discover(plugin);
        List<Capability> registered = new ArrayList<>();
        try {
            for (Capability capability : result.capabilities()) {
                registry.register(capability.id(), providerId, capability);
                registered.add(capability);
            }
            return List.copyOf(registered);
        } catch (RuntimeException registrationFailure) {
            for (Capability capability : registered) {
                try {
                    registry.unregister(capability.id(), providerId);
                } catch (RuntimeException rollbackFailure) {
                    registrationFailure.addSuppressed(rollbackFailure);
                }
            }
            throw registrationFailure;
        }
    }

    public void unregister(Plugin plugin) {
        if (plugin == null) {
            return;
        }
        registry.unregisterAll(plugin.id());
    }
}
