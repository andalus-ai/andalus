package tech.kayys.andalus.harness.inference.health;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Immutable point-in-time set of provider health observations.
 *
 * <p>Missing, future-dated, and expired observations resolve to UNKNOWN.
 * This snapshot is deliberately separate from model catalog metadata and
 * provider invocation registration.</p>
 */
public final class ProviderHealthSnapshot {
    private final Map<String, ProviderHealthObservation> observations;

    public ProviderHealthSnapshot(Map<String, ProviderHealthObservation> observations) {
        Map<String, ProviderHealthObservation> copy = observations == null ? Map.of() : Map.copyOf(observations);
        copy.forEach((providerId, observation) -> {
            Objects.requireNonNull(providerId, "provider ID key is required");
            Objects.requireNonNull(observation, "health observation is required");
            if (!providerId.equals(observation.providerId())) {
                throw new IllegalArgumentException("Health observation provider ID does not match its map key");
            }
        });
        this.observations = copy;
    }

    public static ProviderHealthSnapshot empty() {
        return new ProviderHealthSnapshot(Map.of());
    }

    public Map<String, ProviderHealthObservation> observations() {
        return observations;
    }

    public ProviderHealthState stateAt(String providerId, Instant evaluatedAt) {
        if (providerId == null || providerId.isBlank()) {
            return ProviderHealthState.UNKNOWN;
        }
        return Optional.ofNullable(observations.get(providerId))
                .map(observation -> observation.stateAt(evaluatedAt))
                .orElse(ProviderHealthState.UNKNOWN);
    }
}
