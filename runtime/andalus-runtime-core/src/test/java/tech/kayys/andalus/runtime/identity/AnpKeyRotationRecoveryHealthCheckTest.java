package tech.kayys.andalus.runtime.identity;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AnpKeyRotationRecoveryHealthCheckTest {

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
}
