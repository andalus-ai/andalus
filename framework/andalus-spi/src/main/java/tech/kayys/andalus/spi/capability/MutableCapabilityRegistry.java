package tech.kayys.andalus.spi.capability;

/**
 * Registration-capable extension of the read-only {@link CapabilityRegistry}.
 *
 * <p>The provider ID scopes ownership, allowing a plugin to remove only its
 * own registrations without disturbing other providers of the same
 * capability.</p>
 */
public interface MutableCapabilityRegistry extends CapabilityRegistry {

    /**
     * Registers a capability for a provider.
     *
     * @throws IllegalStateException if the provider already registered this ID
     */
    void register(String capabilityId, String providerId, Capability capability);

    /** Removes one capability registration owned by the provider. */
    void unregister(String capabilityId, String providerId);

    /** Removes every capability registration owned by the provider. */
    void unregisterAll(String providerId);
}
