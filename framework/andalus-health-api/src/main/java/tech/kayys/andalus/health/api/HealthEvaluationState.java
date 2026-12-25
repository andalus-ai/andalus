package tech.kayys.andalus.health.api;

/**
 * Deterministic evaluation state for one declared health component.
 *
 * <p>{@link #OBSERVED} means a fresh observation exists, but does not imply
 * that the component is healthy. Consult the observation status and
 * {@link HealthComponentEvaluation#blocksReadiness()}.</p>
 */
public enum HealthEvaluationState {
    SATISFIED,
    OBSERVED,
    MISSING,
    STALE,
    ACTIVATION_UNKNOWN,
    EXCLUDED
}
