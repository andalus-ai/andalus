package tech.kayys.andalus.health.api;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

/**
 * Immutable result emitted by one health probe.
 *
 * <p>{@code expiresAt} makes freshness explicit. Use {@link Instant#MAX}
 * when an observation has no time-based expiry. A consumer must treat an
 * observation as stale after its expiry instant.</p>
 *
 * <p>Details are deliberately restricted to string values to avoid leaking
 * arbitrary object graphs into health endpoints or telemetry. Producers
 * remain responsible for redacting credentials, tokens, personal data and
 * other sensitive values.</p>
 *
 * @param componentId stable identity of the reporting component
 * @param status observed component state
 * @param observedAt instant at which the probe made this observation
 * @param expiresAt instant after which the observation is stale
 * @param message safe, non-sensitive diagnostic summary; may be empty
 * @param details immutable, redacted string metadata
 */
public record HealthObservation(
        HealthComponentId componentId,
        HealthObservationStatus status,
        Instant observedAt,
        Instant expiresAt,
        String message,
        Map<String, String> details) {

    public HealthObservation {
        Objects.requireNonNull(componentId, "componentId");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(observedAt, "observedAt");
        Objects.requireNonNull(expiresAt, "expiresAt");
        Objects.requireNonNull(message, "message");
        Objects.requireNonNull(details, "details");
        if (expiresAt.isBefore(observedAt)) {
            throw new IllegalArgumentException("expiresAt must not be before observedAt");
        }
        details = Map.copyOf(details);
    }

    /**
     * Returns whether this observation is still current at {@code instant}.
     * The expiry instant itself is considered fresh.
     */
    public boolean isFreshAt(Instant instant) {
        Objects.requireNonNull(instant, "instant");
        return !instant.isBefore(observedAt) && !instant.isAfter(expiresAt);
    }
}
