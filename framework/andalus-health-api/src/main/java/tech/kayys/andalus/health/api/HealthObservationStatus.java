package tech.kayys.andalus.health.api;

/**
 * State reported by an individual component probe.
 *
 * <p>This is an observation vocabulary, not an aggregate service-health
 * status. {@link #DEGRADED} preserves partial-service semantics from legacy
 * health results; the readiness evaluator treats it as non-UP and therefore
 * not ready for required components.</p>
 */
public enum HealthObservationStatus {
    UP,
    DEGRADED,
    DOWN,
    UNKNOWN,
    UNAVAILABLE,
    NOT_APPLICABLE
}
