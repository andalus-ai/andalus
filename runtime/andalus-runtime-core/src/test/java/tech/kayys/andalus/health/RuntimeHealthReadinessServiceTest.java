package tech.kayys.andalus.health;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import tech.kayys.andalus.health.api.HealthActivation;
import tech.kayys.andalus.health.api.HealthAggregationPolicy;
import tech.kayys.andalus.health.api.HealthComponentDescriptor;
import tech.kayys.andalus.health.api.HealthComponentId;
import tech.kayys.andalus.health.api.HealthObservation;
import tech.kayys.andalus.health.api.HealthObservationStatus;
import tech.kayys.andalus.health.api.HealthProbe;
import tech.kayys.andalus.health.api.HealthReadinessStatus;

class RuntimeHealthReadinessServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-19T00:00:00Z");
    private static final Duration FAILURE_TTL = Duration.ofSeconds(30);

    @Test
    void aggregatesFreshProbeObservations() {
        var required = descriptor("andalus.runtime:database", HealthActivation.ENABLED,
                HealthAggregationPolicy.REQUIRED);
        var optional = descriptor("andalus.runtime:cache", HealthActivation.ENABLED,
                HealthAggregationPolicy.OPTIONAL);

        var service = service(
                probe(required, () -> observation(required, HealthObservationStatus.UP)),
                probe(optional, () -> observation(optional, HealthObservationStatus.DOWN)));

        var report = service.evaluateAt(NOW);

        assertEquals(HealthReadinessStatus.READY, report.status());
        assertEquals(2, report.components().size());
        assertFalse(report.components().get(1).blocksReadiness());
    }

    @Test
    void convertsProbeExceptionsToSafeUnavailableObservations() {
        var required = descriptor("andalus.runtime:database", HealthActivation.ENABLED,
                HealthAggregationPolicy.REQUIRED);
        var service = service(probe(required, () -> {
            throw new IllegalStateException("password=secret jdbc:postgresql://private-host");
        }));

        var report = service.evaluateAt(NOW);
        var observation = report.components().getFirst().observation().orElseThrow();

        assertEquals(HealthReadinessStatus.NOT_READY, report.status());
        assertEquals(HealthObservationStatus.UNAVAILABLE, observation.status());
        assertEquals("Probe execution failed", observation.message());
        assertEquals(Map.of("reason", "probe-failed"), observation.details());
        assertFalse(observation.message().contains("secret"));
        assertFalse(observation.message().contains("private-host"));
        assertEquals(NOW.plus(FAILURE_TTL), observation.expiresAt());
    }

    @Test
    void doesNotExecuteDisabledOrUnknownActivationProbes() {
        AtomicInteger disabledCalls = new AtomicInteger();
        AtomicInteger unknownCalls = new AtomicInteger();
        var disabled = descriptor("andalus.runtime:disabled", HealthActivation.DISABLED,
                HealthAggregationPolicy.REQUIRED);
        var unknown = descriptor("andalus.runtime:unknown", HealthActivation.UNKNOWN,
                HealthAggregationPolicy.REQUIRED);

        var service = service(
                probe(disabled, () -> {
                    disabledCalls.incrementAndGet();
                    return observation(disabled, HealthObservationStatus.UP);
                }),
                probe(unknown, () -> {
                    unknownCalls.incrementAndGet();
                    return observation(unknown, HealthObservationStatus.UP);
                }));

        var report = service.evaluateAt(NOW);

        assertEquals(0, disabledCalls.get());
        assertEquals(0, unknownCalls.get());
        assertEquals(HealthReadinessStatus.NOT_READY, report.status());
        assertTrue(report.components().getFirst().observation().isEmpty());
        assertEquals("unknown", report.components().get(1).descriptor().id().value().split(":")[1]);
    }

    @Test
    void rejectsDuplicateComponentIdsBeforeExecutingAnyProbe() {
        AtomicInteger calls = new AtomicInteger();
        var descriptor = descriptor("andalus.runtime:database", HealthActivation.ENABLED,
                HealthAggregationPolicy.REQUIRED);
        var service = service(
                probe(descriptor, () -> {
                    calls.incrementAndGet();
                    return observation(descriptor, HealthObservationStatus.UP);
                }),
                probe(descriptor, () -> {
                    calls.incrementAndGet();
                    return observation(descriptor, HealthObservationStatus.UP);
                }));

        assertThrows(IllegalStateException.class, () -> service.evaluateAt(NOW));
        assertEquals(0, calls.get());
    }

    @Test
    void convertsMismatchedObservationIdentityToUnavailable() {
        var required = descriptor("andalus.runtime:database", HealthActivation.ENABLED,
                HealthAggregationPolicy.REQUIRED);
        var wrong = new HealthComponentId("andalus.runtime:cache");
        var service = service(probe(required, () -> new HealthObservation(
                wrong, HealthObservationStatus.UP, NOW, NOW.plusSeconds(30), "", Map.of())));

        var report = service.evaluateAt(NOW);
        assertEquals(HealthObservationStatus.UNAVAILABLE,
                report.components().getFirst().observation().orElseThrow().status());
        assertEquals(HealthReadinessStatus.NOT_READY, report.status());
    }

    @Test
    void rejectsEmptyProbeSetAndInvalidFailureTtl() {
        assertThrows(IllegalStateException.class, () -> service().evaluateAt(NOW));
        assertThrows(IllegalArgumentException.class, () ->
                new RuntimeHealthReadinessService(List.of(), Duration.ZERO, Clock.systemUTC()));
    }

    private static RuntimeHealthReadinessService service(HealthProbe... probes) {
        return new RuntimeHealthReadinessService(
                List.of(probes), FAILURE_TTL, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static HealthComponentDescriptor descriptor(
            String id, HealthActivation activation, HealthAggregationPolicy policy) {
        return new HealthComponentDescriptor(new HealthComponentId(id), activation, policy);
    }

    private static HealthProbe probe(
            HealthComponentDescriptor descriptor,
            ProbeOperation operation) {
        return new HealthProbe() {
            @Override
            public HealthComponentDescriptor descriptor() {
                return descriptor;
            }

            @Override
            public HealthObservation observe() throws Exception {
                return operation.run();
            }
        };
    }

    private static HealthObservation observation(
            HealthComponentDescriptor descriptor, HealthObservationStatus status) {
        return new HealthObservation(
                descriptor.id(), status, NOW, NOW.plusSeconds(30), "", Map.of());
    }

    @FunctionalInterface
    private interface ProbeOperation {
        HealthObservation run() throws Exception;
    }
}
