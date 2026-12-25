package tech.kayys.andalus.health.api;

/**
 * Whether a component is configured to participate in the current host
 * profile. This is independent of its aggregation policy and last observation.
 */
public enum HealthActivation {
    ENABLED,
    DISABLED,
    UNKNOWN
}
