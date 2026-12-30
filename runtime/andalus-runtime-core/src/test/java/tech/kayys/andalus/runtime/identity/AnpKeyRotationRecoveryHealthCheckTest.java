package tech.kayys.andalus.runtime.identity;

import org.eclipse.microprofile.health.HealthCheckResponse;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import tech.kayys.andalus.health.api.HealthActivation;
import tech.kayys.andalus.health.api.HealthAggregationPolicy;
import tech.kayys.andalus.health.api.HealthObservationStatus;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AnpKeyRotationRecoveryHealthCheckTest {

    @Test
    void preservesExistingMicroProfileReadinessNameStatusAndDataKeys() throws Exception {
        Instant oldestPendingAt = Instant.now().minus(Duration.ofMinutes(20));
        var check = new AnpKeyRotationRecoveryHealthCheck(
                new StubRecoveryQueue(new PostgresAnpKeyRotationRecoveryQueue.RecoveryStatus(
                        12, 2, 3, 1, oldestPendingAt)),
                Duration.ofMinutes(15));

        HealthCheckResponse response = check.readinessCheck().call();

        assertEquals("anp-key-rotation-recovery", response.getName());
        assertEquals(HealthCheckResponse.Status.UP, response.getStatus());
        Map<String, Object> data = response.getData().orElseThrow();
        assertEquals(12L, data.get("pending"));
        assertEquals(3L, data.get("due"));
        assertEquals(2L, data.get("leased"));
        assertEquals(1L, data.get("dead-lettered"));
        long ageSeconds = (Long) data.get("oldest-pending-age-seconds");
        assertTrue(ageSeconds >= 1200L && ageSeconds <= 1210L, "age=" + ageSeconds);
        assertEquals(true, data.get("alert.dead-lettered"));
        assertEquals(true, data.get("alert.oldest-pending"));
        assertEquals(900L, data.get("oldest-pending-threshold-seconds"));
    }

    @Test
    void exposesStableRequiredPortableComponentDescriptor() {
        AnpKeyRotationRecoveryHealthCheck check = checkWithStatus(
                new PostgresAnpKeyRotationRecoveryQueue.RecoveryStatus(0, 0, 0, 0, null));

        assertEquals("andalus.runtime:anp-key-rotation-recovery", check.descriptor().id().value());
        assertEquals(HealthActivation.ENABLED, check.descriptor().activation());
        assertEquals(HealthAggregationPolicy.REQUIRED, check.descriptor().aggregationPolicy());
    }

    @Test
    void reportsNoAgeWhenThereAreNoIncompleteRotations() {
        assertEquals(-1, AnpKeyRotationRecoveryHealthCheck.oldestPendingAgeSeconds(
                null, Instant.parse("2026-12-14T00:00:00Z")));
    }

    @Test
    void calculatesOldestPendingAgeInWholeSeconds() {
        assertEquals(125, AnpKeyRotationRecoveryHealthCheck.oldestPendingAgeSeconds(
                Instant.parse("2026-12-14T00:00:00Z"),
                Instant.parse("2026-12-14T00:02:05.900Z")));
    }

    @Test
    void clampsFutureTimestampsToZeroAge() {
        assertEquals(0, AnpKeyRotationRecoveryHealthCheck.oldestPendingAgeSeconds(
                Instant.parse("2026-12-14T00:01:00Z"),
                Instant.parse("2026-12-14T00:00:00Z")));
    }

    @Test
    void publishesReadableQueueAsUpAndKeepsBacklogAndDeadLetterConditionsDiagnostic() {
        Instant observedAt = Instant.parse("2026-12-19T10:00:00Z");
        var observation = AnpKeyRotationRecoveryHealthCheck.toObservation(
                new PostgresAnpKeyRotationRecoveryQueue.RecoveryStatus(
                        12, 2, 3, 1, observedAt.minus(Duration.ofMinutes(20))),
                observedAt,
                Duration.ofMinutes(15));

        assertEquals(HealthObservationStatus.UP, observation.status());
        assertEquals("andalus.runtime:anp-key-rotation-recovery", observation.componentId().value());
        assertEquals(observedAt.plusSeconds(30), observation.expiresAt());
        assertEquals(Map.of(
                "pending", "12",
                "due", "3",
                "leased", "2",
                "deadLettered", "1",
                "oldestPendingAgeSeconds", "1200",
                "alertDeadLettered", "true",
                "alertOldestPending", "true",
                "oldestPendingThresholdSeconds", "900"), observation.details());
        assertTrue(observation.message().contains("alerts are present"));
    }

    @Test
    void keepsHealthyEmptyQueueUpWithoutRaisingAlerts() {
        Instant observedAt = Instant.parse("2026-12-19T10:00:00Z");
        var observation = AnpKeyRotationRecoveryHealthCheck.toObservation(
                new PostgresAnpKeyRotationRecoveryQueue.RecoveryStatus(0, 0, 0, 0, null),
                observedAt,
                Duration.ofMinutes(15));

        assertEquals(HealthObservationStatus.UP, observation.status());
        assertEquals("false", observation.details().get("alertDeadLettered"));
        assertEquals("false", observation.details().get("alertOldestPending"));
        assertEquals("-1", observation.details().get("oldestPendingAgeSeconds"));
        assertFalse(observation.message().contains("alerts"));
    }

    private static AnpKeyRotationRecoveryHealthCheck checkWithStatus(
            PostgresAnpKeyRotationRecoveryQueue.RecoveryStatus status) {
        return new AnpKeyRotationRecoveryHealthCheck(new StubRecoveryQueue(status), Duration.ofMinutes(15));
    }

    private static final class StubRecoveryQueue extends PostgresAnpKeyRotationRecoveryQueue {
        private final RecoveryStatus status;

        private StubRecoveryQueue(RecoveryStatus status) {
            super(new UnusedDataSource());
            this.status = status;
        }

        @Override
        public RecoveryStatus recoveryStatus() {
            return status;
        }
    }

    private static final class UnusedDataSource implements javax.sql.DataSource {
        @Override public java.sql.Connection getConnection() { throw new UnsupportedOperationException(); }
        @Override public java.sql.Connection getConnection(String username, String password) {
            throw new UnsupportedOperationException();
        }
        @Override public java.io.PrintWriter getLogWriter() { return null; }
        @Override public void setLogWriter(java.io.PrintWriter out) { }
        @Override public void setLoginTimeout(int seconds) { }
        @Override public int getLoginTimeout() { return 0; }
        @Override public java.util.logging.Logger getParentLogger() {
            return java.util.logging.Logger.getGlobal();
        }
        @Override public <T> T unwrap(Class<T> iface) throws java.sql.SQLException {
            throw new java.sql.SQLException("Not a wrapper");
        }
        @Override public boolean isWrapperFor(Class<?> iface) { return false; }
    }
}
