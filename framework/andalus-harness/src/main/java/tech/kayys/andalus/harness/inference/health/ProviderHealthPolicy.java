package tech.kayys.andalus.harness.inference.health;

/**
 * Runtime enforcement policy for provider health observations.
 *
 * <p>Health policy never changes exact provider identity or enables fallback.
 * It only determines whether the already-resolved provider may be dispatched.</p>
 */
public enum ProviderHealthPolicy {
    /** Preserve legacy behavior; health observations are not consulted. */
    DISABLED,
    /** Require a fresh observation and allow HEALTHY or DEGRADED providers. */
    REQUIRE_KNOWN,
    /** Require a fresh HEALTHY observation. */
    REQUIRE_HEALTHY;

    public boolean permits(ProviderHealthState state) {
        return switch (this) {
            case DISABLED -> true;
            case REQUIRE_KNOWN -> state == ProviderHealthState.HEALTHY || state == ProviderHealthState.DEGRADED;
            case REQUIRE_HEALTHY -> state == ProviderHealthState.HEALTHY;
        };
    }
}
