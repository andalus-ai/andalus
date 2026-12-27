package tech.kayys.andalus.health.api;

/**
 * How an activated component contributes to aggregate readiness.
 */
public enum HealthAggregationPolicy {
    /** A current successful observation is required for readiness. */
    REQUIRED,
    /** The component is visible but does not block readiness. */
    OPTIONAL,
    /** The component is excluded from readiness aggregation. */
    DISABLED,
    /** The component is observable for diagnostics only. */
    DIAGNOSTIC_ONLY
}
