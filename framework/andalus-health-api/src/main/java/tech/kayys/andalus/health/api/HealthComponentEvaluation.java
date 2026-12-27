package tech.kayys.andalus.health.api;

import java.util.Objects;
import java.util.Optional;

/**
 * Immutable evaluation of one declared health component.
 *
 * @param descriptor declared component identity and host policy
 * @param observation latest supplied observation, if any
 * @param state evaluation state independent of aggregate status
 * @param blocksReadiness whether this component makes the aggregate not ready
 */
public record HealthComponentEvaluation(
        HealthComponentDescriptor descriptor,
        Optional<HealthObservation> observation,
        HealthEvaluationState state,
        boolean blocksReadiness) {

    public HealthComponentEvaluation {
        Objects.requireNonNull(descriptor, "descriptor");
        Objects.requireNonNull(observation, "observation");
        Objects.requireNonNull(state, "state");
        observation.ifPresent(value -> {
            if (!descriptor.id().equals(value.componentId())) {
                throw new IllegalArgumentException("observation componentId does not match descriptor");
            }
        });
        if (state == HealthEvaluationState.EXCLUDED && blocksReadiness) {
            throw new IllegalArgumentException("excluded components cannot block readiness");
        }
        if (state == HealthEvaluationState.SATISFIED && blocksReadiness) {
            throw new IllegalArgumentException("satisfied components cannot block readiness");
        }
    }
}
