package tech.kayys.andalus.harness.inference.health;

/** Operational state reported for an inference provider. */
public enum ProviderHealthState {
    HEALTHY,
    DEGRADED,
    UNAVAILABLE,
    UNKNOWN
}
