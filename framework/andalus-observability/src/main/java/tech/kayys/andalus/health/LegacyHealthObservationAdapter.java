package tech.kayys.andalus.health;

import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

import tech.kayys.andalus.health.api.HealthComponentDescriptor;
import tech.kayys.andalus.health.api.HealthObservation;
import tech.kayys.andalus.health.api.HealthObservationStatus;

/**
 * Explicit compatibility mapper from the legacy health result model to the
 * portable health observation contract.
 *
 * <p>The caller supplies the stable component descriptor, observation
 * freshness window, a message sanitizer and a diagnostic-details sanitizer. This adapter never
 * derives identity from a legacy check name, silently stringifies arbitrary
 * objects, or decides whether the component is enabled/required.</p>
 *
 * <p>Legacy {@code DEGRADED} is preserved as {@link HealthObservationStatus#DEGRADED};
 * it is not collapsed into either {@code UP} or {@code DOWN}. The readiness
 * evaluator treats every required status other than {@code UP} as not ready.</p>
 */
public final class LegacyHealthObservationAdapter {

    private LegacyHealthObservationAdapter() {
    }

    /**
     * Converts a legacy result using explicit identity, freshness and
     * diagnostic-sanitization policy.
     *
     * @param descriptor stable identity and host-owned activation/policy
     * @param result legacy result
     * @param maxAge maximum age for which this observation remains fresh;
     *               must be positive
     * @param messageSanitizer caller-owned redaction transformation for the legacy message
     * @param detailsSanitizer caller-owned allowlist/redaction transformation for details
     * @return portable immutable observation
     * @throws IllegalArgumentException if required legacy fields are absent,
     *         the freshness window is invalid, or sanitized details are invalid
     */
    public static HealthObservation adapt(
            HealthComponentDescriptor descriptor,
            HealthResult result,
            Duration maxAge,
            Function<String, String> messageSanitizer,
            Function<Map<String, Object>, Map<String, String>> detailsSanitizer) {
        Objects.requireNonNull(descriptor, "descriptor");
        Objects.requireNonNull(result, "result");
        Objects.requireNonNull(maxAge, "maxAge");
        Objects.requireNonNull(messageSanitizer, "messageSanitizer");
        Objects.requireNonNull(detailsSanitizer, "detailsSanitizer");

        if (maxAge.isZero() || maxAge.isNegative()) {
            throw new IllegalArgumentException("maxAge must be positive");
        }
        if (result.status() == null) {
            throw new IllegalArgumentException("legacy result status must not be null");
        }
        if (result.details() == null) {
            throw new IllegalArgumentException("legacy result details must not be null");
        }

        Instant observedAt = Instant.ofEpochMilli(result.timestamp());
        Instant expiresAt = observedAt.plus(maxAge);
        Map<String, Object> legacyDetails = Collections.unmodifiableMap(
                new LinkedHashMap<>(result.details()));
        String legacyMessage = result.message() == null ? "" : result.message();
        String sanitizedMessage = messageSanitizer.apply(legacyMessage);
        if (sanitizedMessage == null) {
            throw new IllegalArgumentException("messageSanitizer must not return null");
        }
        Map<String, String> sanitizedDetails = detailsSanitizer.apply(legacyDetails);
        if (sanitizedDetails == null) {
            throw new IllegalArgumentException("detailsSanitizer must not return null");
        }

        return new HealthObservation(
                descriptor.id(),
                mapStatus(result.status()),
                observedAt,
                expiresAt,
                sanitizedMessage,
                sanitizedDetails);
    }

    private static HealthObservationStatus mapStatus(HealthStatus status) {
        return switch (status) {
            case HEALTHY -> HealthObservationStatus.UP;
            case DEGRADED -> HealthObservationStatus.DEGRADED;
            case UNHEALTHY -> HealthObservationStatus.DOWN;
            case UNKNOWN -> HealthObservationStatus.UNKNOWN;
        };
    }
}
