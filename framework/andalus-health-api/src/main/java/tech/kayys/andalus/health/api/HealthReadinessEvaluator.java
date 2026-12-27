package tech.kayys.andalus.health.api;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Pure, deterministic readiness evaluator over declared components and
 * their latest observations.
 *
 * <p>This class performs no probing, scheduling, clock access, I/O or
 * registration. The host supplies one evaluation instant and one observation
 * snapshot. Inputs are validated before any result is produced.</p>
 */
public final class HealthReadinessEvaluator {

    private HealthReadinessEvaluator() {
    }

    /**
     * Evaluates one immutable view of component descriptors and observations.
     *
     * <p>Duplicate descriptor IDs, duplicate observation IDs and observations
     * for undeclared components are rejected. The descriptor collection's
     * iteration order is preserved in the report.</p>
     *
     * <p>Only enabled REQUIRED components gate readiness. Such a component
     * blocks when its observation is missing, stale, future-dated, or has any
     * status other than UP. An UNKNOWN activation also blocks a REQUIRED
     * component (fail closed). OPTIONAL and DIAGNOSTIC_ONLY components remain
     * visible but never block. DISABLED policy and DISABLED activation are
     * excluded.</p>
     *
     * @param descriptors declared component descriptors
     * @param observations latest observations, at most one per component
     * @param evaluatedAt common evaluation instant
     * @return immutable aggregate report
     */
    public static HealthReadinessReport evaluate(
            Collection<HealthComponentDescriptor> descriptors,
            Collection<HealthObservation> observations,
            Instant evaluatedAt) {
        Objects.requireNonNull(descriptors, "descriptors");
        Objects.requireNonNull(observations, "observations");
        Objects.requireNonNull(evaluatedAt, "evaluatedAt");

        Map<HealthComponentId, HealthObservation> observationsById = new HashMap<>();
        for (HealthObservation observation : observations) {
            Objects.requireNonNull(observation, "observations must not contain null");
            HealthObservation previous = observationsById.putIfAbsent(
                    observation.componentId(), observation);
            if (previous != null) {
                throw new IllegalArgumentException(
                        "duplicate observation for component " + observation.componentId().value());
            }
        }

        List<HealthComponentEvaluation> evaluations = new ArrayList<>();
        Set<HealthComponentId> descriptorIds = new HashSet<>();
        for (HealthComponentDescriptor descriptor : descriptors) {
            Objects.requireNonNull(descriptor, "descriptors must not contain null");
            if (!descriptorIds.add(descriptor.id())) {
                throw new IllegalArgumentException(
                        "duplicate descriptor for component " + descriptor.id().value());
            }
            HealthObservation observation = observationsById.remove(descriptor.id());
            evaluations.add(evaluateComponent(descriptor, observation, evaluatedAt));
        }

        if (!observationsById.isEmpty()) {
            throw new IllegalArgumentException("observations supplied for undeclared components: "
                    + observationsById.keySet().stream()
                            .map(HealthComponentId::value)
                            .sorted()
                            .toList());
        }

        boolean blocked = evaluations.stream().anyMatch(HealthComponentEvaluation::blocksReadiness);
        return new HealthReadinessReport(
                evaluatedAt,
                blocked ? HealthReadinessStatus.NOT_READY : HealthReadinessStatus.READY,
                evaluations);
    }

    private static HealthComponentEvaluation evaluateComponent(
            HealthComponentDescriptor descriptor,
            HealthObservation observation,
            Instant evaluatedAt) {
        var policy = descriptor.aggregationPolicy();
        var activation = descriptor.activation();
        var optionalObservation = java.util.Optional.ofNullable(observation);

        if (policy == HealthAggregationPolicy.DISABLED || activation == HealthActivation.DISABLED) {
            return new HealthComponentEvaluation(
                    descriptor, optionalObservation, HealthEvaluationState.EXCLUDED, false);
        }

        if (activation == HealthActivation.UNKNOWN) {
            return new HealthComponentEvaluation(
                    descriptor,
                    optionalObservation,
                    HealthEvaluationState.ACTIVATION_UNKNOWN,
                    policy == HealthAggregationPolicy.REQUIRED);
        }

        boolean required = policy == HealthAggregationPolicy.REQUIRED;
        if (observation == null) {
            return new HealthComponentEvaluation(
                    descriptor, java.util.Optional.empty(), HealthEvaluationState.MISSING, required);
        }

        if (!observation.isFreshAt(evaluatedAt)) {
            return new HealthComponentEvaluation(
                    descriptor, optionalObservation, HealthEvaluationState.STALE, required);
        }

        if (observation.status() == HealthObservationStatus.UP) {
            return new HealthComponentEvaluation(
                    descriptor, optionalObservation, HealthEvaluationState.SATISFIED, false);
        }

        return new HealthComponentEvaluation(
                descriptor, optionalObservation, HealthEvaluationState.OBSERVED, required);
    }
}
