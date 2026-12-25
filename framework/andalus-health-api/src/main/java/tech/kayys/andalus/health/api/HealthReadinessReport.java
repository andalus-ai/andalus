package tech.kayys.andalus.health.api;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Immutable readiness decision and per-component explanation.
 *
 * @param evaluatedAt single instant used for all freshness decisions
 * @param status aggregate readiness
 * @param components evaluations in descriptor input order
 */
public record HealthReadinessReport(
        Instant evaluatedAt,
        HealthReadinessStatus status,
        List<HealthComponentEvaluation> components) {

    public HealthReadinessReport {
        Objects.requireNonNull(evaluatedAt, "evaluatedAt");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(components, "components");
        components = List.copyOf(components);
        boolean hasBlocker = components.stream().anyMatch(HealthComponentEvaluation::blocksReadiness);
        if ((status == HealthReadinessStatus.NOT_READY) != hasBlocker) {
            throw new IllegalArgumentException("status must agree with component readiness blockers");
        }
    }

    public boolean isReady() {
        return status == HealthReadinessStatus.READY;
    }
}
