package tech.kayys.andalus.execution.event.observability;

import org.junit.jupiter.api.Test;
import tech.kayys.andalus.health.api.HealthActivation;
import tech.kayys.andalus.health.api.HealthAggregationPolicy;
import tech.kayys.andalus.health.api.HealthObservationStatus;
import tech.kayys.andalus.harness.fabric.ExecutionLeaseObservation;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExecutionLeaseHealthProbeTest {

    @Test
    void descriptorIsEnabledButDiagnosticOnly() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-20T00:00:00Z"));
        ExecutionLeaseMetricsObserver observer = new ExecutionLeaseMetricsObserver(null, clock);
        ExecutionLeaseHealthProbe probe = new ExecutionLeaseHealthProbe(observer, clock);

        assertEquals("andalus.runtime:execution-lease-heartbeats", probe.descriptor().id().value());
        assertEquals(HealthActivation.ENABLED, probe.descriptor().activation());
        assertEquals(HealthAggregationPolicy.DIAGNOSTIC_ONLY, probe.descriptor().aggregationPolicy());
    }

    @Test
    void noHeartbeatIsHealthyBecauseBoundedExecutionsDoNotNeedRenewals() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-20T00:00:00Z"));
        ExecutionLeaseMetricsObserver observer = new ExecutionLeaseMetricsObserver(null, clock);
        observer.onObservation(observation(ExecutionLeaseObservation.Type.ACQUIRED));
        ExecutionLeaseHealthProbe probe = new ExecutionLeaseHealthProbe(observer, clock);

        var result = probe.observe();

        assertEquals(HealthObservationStatus.UP, result.status());
        assertEquals("false", result.details().get("heartbeat.observed"));
        assertEquals("-1", result.details().get("heartbeat.age.ms"));
        assertEquals("1", result.details().get("active.leases"));
        assertTrue(result.expiresAt().isAfter(result.observedAt()));
    }

    @Test
    void freshHeartbeatIsUpAndStaleHeartbeatIsDegraded() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-20T00:00:00Z"));
        ExecutionLeaseMetricsObserver observer = new ExecutionLeaseMetricsObserver(null, clock);
        observer.onObservation(observation(ExecutionLeaseObservation.Type.ACQUIRED));
        observer.onObservation(observation(ExecutionLeaseObservation.Type.RENEWAL_SUCCEEDED));
        ExecutionLeaseHealthProbe probe = new ExecutionLeaseHealthProbe(observer, clock);

        assertEquals(HealthObservationStatus.UP, probe.observe().status());

        clock.advance(Duration.ofSeconds(61));
        var stale = probe.observe();

        assertEquals(HealthObservationStatus.DEGRADED, stale.status());
        assertEquals("61000", stale.details().get("heartbeat.age.ms"));
        assertEquals("60000", stale.details().get("heartbeat.stale.after.ms"));
        assertFalse(stale.details().containsKey("execution.id"));
    }

    private static ExecutionLeaseObservation observation(ExecutionLeaseObservation.Type type) {
        return new ExecutionLeaseObservation(type, "execution-private-id", 42,
                Instant.parse("2026-12-20T00:00:00Z"), Duration.ofMillis(5), null);
    }

    private static final class MutableClock extends Clock {
        private Instant instant;

        private MutableClock(Instant instant) {
            this.instant = instant;
        }

        void advance(Duration duration) {
            instant = instant.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }
}
