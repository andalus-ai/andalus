package tech.kayys.andalus.health.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

class HealthObservationTest {

    private static final HealthComponentId ID = new HealthComponentId("andalus.runtime:agent-registration");
    private static final Instant OBSERVED_AT = Instant.parse("2026-12-19T00:00:00Z");
    private static final Instant EXPIRES_AT = OBSERVED_AT.plusSeconds(30);

    @Test
    void copiesDetailsAndEvaluatesFreshnessAtExpiryBoundary() {
        Map<String, String> source = new HashMap<>();
        source.put("backend", "postgres");

        HealthObservation observation = new HealthObservation(
                ID, HealthObservationStatus.UP, OBSERVED_AT, EXPIRES_AT, "", source);
        source.put("mutated", "after-construction");

        assertEquals(Map.of("backend", "postgres"), observation.details());
        assertFalse(observation.isFreshAt(OBSERVED_AT.minusNanos(1)));
        assertTrue(observation.isFreshAt(EXPIRES_AT));
        assertFalse(observation.isFreshAt(EXPIRES_AT.plusNanos(1)));
        assertThrows(UnsupportedOperationException.class,
                () -> observation.details().put("new", "value"));
    }

    @Test
    void rejectsExpiryBeforeObservation() {
        assertThrows(IllegalArgumentException.class, () -> new HealthObservation(
                ID,
                HealthObservationStatus.UP,
                OBSERVED_AT,
                OBSERVED_AT.minusSeconds(1),
                "",
                Map.of()));
    }
}
