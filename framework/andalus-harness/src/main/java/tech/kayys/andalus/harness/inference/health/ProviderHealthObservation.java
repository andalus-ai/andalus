package tech.kayys.andalus.harness.inference.health;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * Time-bounded provider health observation.
 *
 * <p>The observation is operational telemetry, not a capability declaration or
 * proof that every model exposed by the provider is healthy.</p>
 */
public record ProviderHealthObservation(
        String providerId,
        ProviderHealthState state,
        Instant observedAt,
        Instant validUntil,
        Optional<String> reasonCode
) {
    public ProviderHealthObservation {
        if (providerId == null || providerId.isBlank()) {
            throw new IllegalArgumentException("providerId is required");
        }
        Objects.requireNonNull(state, "state is required");
        Objects.requireNonNull(observedAt, "observedAt is required");
        Objects.requireNonNull(validUntil, "validUntil is required");
        reasonCode = reasonCode == null ? Optional.empty() : reasonCode;
        if (!validUntil.isAfter(observedAt)) {
            throw new IllegalArgumentException("validUntil must be after observedAt");
        }
    }

    /** Returns UNKNOWN when the observation is not yet valid or has expired. */
    public ProviderHealthState stateAt(Instant evaluatedAt) {
        Objects.requireNonNull(evaluatedAt, "evaluatedAt is required");
        if (evaluatedAt.isBefore(observedAt) || !evaluatedAt.isBefore(validUntil)) {
            return ProviderHealthState.UNKNOWN;
        }
        return state;
    }
}
