package tech.kayys.andalus.health;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;

import tech.kayys.andalus.health.api.HealthActivation;
import tech.kayys.andalus.health.api.HealthAggregationPolicy;
import tech.kayys.andalus.health.api.HealthComponentDescriptor;
import tech.kayys.andalus.health.api.HealthComponentId;
import tech.kayys.andalus.health.api.HealthObservation;
import tech.kayys.andalus.health.api.HealthObservationStatus;
import tech.kayys.andalus.health.api.HealthReadinessEvaluator;
import tech.kayys.andalus.health.api.HealthReadinessStatus;

class LegacyHealthObservationAdapterTest {

    private static final Instant OBSERVED_AT = Instant.parse("2026-12-19T00:00:00Z");
    private static final HealthComponentDescriptor REQUIRED = new HealthComponentDescriptor(
            new HealthComponentId("andalus.runtime:legacy-database"),
            HealthActivation.ENABLED,
            HealthAggregationPolicy.REQUIRED);

    @Test
    void mapsAllLegacyStatusesWithoutCollapsingDegraded() {
        assertEquals(HealthObservationStatus.UP, adapt(HealthStatus.HEALTHY).status());
        assertEquals(HealthObservationStatus.DEGRADED, adapt(HealthStatus.DEGRADED).status());
        assertEquals(HealthObservationStatus.DOWN, adapt(HealthStatus.UNHEALTHY).status());
        assertEquals(HealthObservationStatus.UNKNOWN, adapt(HealthStatus.UNKNOWN).status());
    }

    @Test
    void usesExplicitDescriptorAndCallerSuppliedFreshness() {
        HealthObservation observation = adapt(HealthStatus.HEALTHY);

        assertEquals(REQUIRED.id(), observation.componentId());
        assertEquals(OBSERVED_AT, observation.observedAt());
        assertEquals(OBSERVED_AT.plusSeconds(45), observation.expiresAt());
        assertEquals("", observation.message());
    }

    @Test
    void requiresSanitizerAndNeverStringifiesArbitraryDiagnosticValues() {
        AtomicBoolean invoked = new AtomicBoolean();
        HealthResult result = new HealthResult(
                HealthStatus.HEALTHY,
                "ok",
                Map.of("password", "secret", "poolSize", 12, "opaque", new Object()),
                OBSERVED_AT.toEpochMilli());

        var observation = LegacyHealthObservationAdapter.adapt(
                REQUIRED, result, Duration.ofSeconds(45), message -> "sanitized:" + message, details -> {
                    invoked.set(true);
                    assertThrows(UnsupportedOperationException.class,
                            () -> details.put("injected", "value"));
                    return Map.of("poolSize", "12");
                });

        assertTrue(invoked.get());
        assertEquals("sanitized:ok", observation.message());
        assertEquals(Map.of("poolSize", "12"), observation.details());
        assertFalse(observation.details().containsKey("password"));
        assertFalse(observation.details().containsKey("opaque"));
    }

    @Test
    void degradedRequiredObservationRemainsNotReady() {
        var observation = adapt(HealthStatus.DEGRADED);
        var report = HealthReadinessEvaluator.evaluate(
                java.util.List.of(REQUIRED), java.util.List.of(observation), OBSERVED_AT);

        assertEquals(HealthReadinessStatus.NOT_READY, report.status());
        assertEquals(HealthObservationStatus.DEGRADED, report.components().getFirst()
                .observation().orElseThrow().status());
    }

    @Test
    void rejectsInvalidFreshnessAndMissingLegacyDetails() {
        HealthResult result = new HealthResult(
                HealthStatus.HEALTHY, null, Map.of(), OBSERVED_AT.toEpochMilli());

        assertThrows(IllegalArgumentException.class, () ->
                LegacyHealthObservationAdapter.adapt(REQUIRED, result, Duration.ZERO, message -> message, ignored -> Map.of()));
        assertThrows(IllegalArgumentException.class, () ->
                LegacyHealthObservationAdapter.adapt(
                        REQUIRED,
                        new HealthResult(HealthStatus.HEALTHY, null, null, OBSERVED_AT.toEpochMilli()),
                        Duration.ofSeconds(1),
                        message -> message,
                        ignored -> Map.of()));
        assertThrows(IllegalArgumentException.class, () ->
                LegacyHealthObservationAdapter.adapt(REQUIRED, result, Duration.ofSeconds(1), message -> message, ignored -> null));
    }

    private static tech.kayys.andalus.health.api.HealthObservation adapt(HealthStatus status) {
        return LegacyHealthObservationAdapter.adapt(
                REQUIRED,
                new HealthResult(status, null, Map.of(), OBSERVED_AT.toEpochMilli()),
                Duration.ofSeconds(45),
                message -> message,
                ignored -> Map.of());
    }
}
