package tech.kayys.andalus.health.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class HealthReadinessEvaluatorTest {

    private static final Instant NOW = Instant.parse("2026-12-19T00:00:00Z");
    private static final HealthComponentId REQUIRED_ID =
            new HealthComponentId("andalus.runtime:database");
    private static final HealthComponentId OPTIONAL_ID =
            new HealthComponentId("andalus.runtime:cache");

    @Test
    void requiredComponentMustHaveFreshUpObservation() {
        var required = descriptor(REQUIRED_ID, HealthActivation.ENABLED, HealthAggregationPolicy.REQUIRED);

        var missing = HealthReadinessEvaluator.evaluate(List.of(required), List.of(), NOW);
        assertEquals(HealthReadinessStatus.NOT_READY, missing.status());
        assertEquals(HealthEvaluationState.MISSING, missing.components().getFirst().state());
        assertTrue(missing.components().getFirst().blocksReadiness());

        var down = HealthReadinessEvaluator.evaluate(
                List.of(required), List.of(observation(REQUIRED_ID, HealthObservationStatus.DOWN, NOW, NOW.plusSeconds(10))), NOW);
        assertEquals(HealthReadinessStatus.NOT_READY, down.status());
        assertEquals(HealthEvaluationState.OBSERVED, down.components().getFirst().state());

        var up = HealthReadinessEvaluator.evaluate(
                List.of(required), List.of(observation(REQUIRED_ID, HealthObservationStatus.UP, NOW, NOW.plusSeconds(10))), NOW);
        assertEquals(HealthReadinessStatus.READY, up.status());
        assertEquals(HealthEvaluationState.SATISFIED, up.components().getFirst().state());
    }

    @Test
    void staleAndFutureDatedRequiredObservationsFailClosed() {
        var required = descriptor(REQUIRED_ID, HealthActivation.ENABLED, HealthAggregationPolicy.REQUIRED);

        var stale = HealthReadinessEvaluator.evaluate(
                List.of(required),
                List.of(observation(REQUIRED_ID, HealthObservationStatus.UP, NOW.minusSeconds(20), NOW.minusSeconds(1))),
                NOW);
        assertEquals(HealthEvaluationState.STALE, stale.components().getFirst().state());
        assertFalse(stale.isReady());

        var future = HealthReadinessEvaluator.evaluate(
                List.of(required),
                List.of(observation(REQUIRED_ID, HealthObservationStatus.UP, NOW.plusSeconds(1), NOW.plusSeconds(10))),
                NOW);
        assertEquals(HealthEvaluationState.STALE, future.components().getFirst().state());
        assertFalse(future.isReady());
    }

    @Test
    void optionalAndDiagnosticComponentsNeverBlockReadiness() {
        var optional = descriptor(OPTIONAL_ID, HealthActivation.ENABLED, HealthAggregationPolicy.OPTIONAL);
        var down = observation(OPTIONAL_ID, HealthObservationStatus.DOWN, NOW, NOW.plusSeconds(10));

        var report = HealthReadinessEvaluator.evaluate(List.of(optional), List.of(down), NOW);
        assertTrue(report.isReady());
        assertEquals(HealthEvaluationState.OBSERVED, report.components().getFirst().state());
        assertFalse(report.components().getFirst().blocksReadiness());

        var diagnostic = descriptor(OPTIONAL_ID, HealthActivation.ENABLED, HealthAggregationPolicy.DIAGNOSTIC_ONLY);
        var diagnosticReport = HealthReadinessEvaluator.evaluate(List.of(diagnostic), List.of(), NOW);
        assertTrue(diagnosticReport.isReady());
        assertEquals(HealthEvaluationState.MISSING, diagnosticReport.components().getFirst().state());
    }

    @Test
    void disabledComponentsAreExcludedAndUnknownRequiredActivationFailsClosed() {
        var disabled = descriptor(REQUIRED_ID, HealthActivation.DISABLED, HealthAggregationPolicy.REQUIRED);
        var disabledReport = HealthReadinessEvaluator.evaluate(List.of(disabled), List.of(), NOW);
        assertTrue(disabledReport.isReady());
        assertEquals(HealthEvaluationState.EXCLUDED, disabledReport.components().getFirst().state());

        var unknown = descriptor(REQUIRED_ID, HealthActivation.UNKNOWN, HealthAggregationPolicy.REQUIRED);
        var unknownReport = HealthReadinessEvaluator.evaluate(List.of(unknown), List.of(), NOW);
        assertFalse(unknownReport.isReady());
        assertEquals(HealthEvaluationState.ACTIVATION_UNKNOWN, unknownReport.components().getFirst().state());
    }

    @Test
    void disabledPolicyIsExcludedEvenWhenActivationIsUnknown() {
        var descriptor = descriptor(REQUIRED_ID, HealthActivation.UNKNOWN, HealthAggregationPolicy.DISABLED);
        var report = HealthReadinessEvaluator.evaluate(List.of(descriptor), List.of(), NOW);
        assertTrue(report.isReady());
        assertEquals(HealthEvaluationState.EXCLUDED, report.components().getFirst().state());
    }

    @Test
    void rejectsDuplicateAndUndeclaredInputs() {
        var descriptor = descriptor(REQUIRED_ID, HealthActivation.ENABLED, HealthAggregationPolicy.REQUIRED);
        var observation = observation(REQUIRED_ID, HealthObservationStatus.UP, NOW, NOW.plusSeconds(10));

        assertThrows(IllegalArgumentException.class,
                () -> HealthReadinessEvaluator.evaluate(List.of(descriptor, descriptor), List.of(), NOW));
        assertThrows(IllegalArgumentException.class,
                () -> HealthReadinessEvaluator.evaluate(List.of(descriptor), List.of(observation, observation), NOW));
        assertThrows(IllegalArgumentException.class,
                () -> HealthReadinessEvaluator.evaluate(List.of(), List.of(observation), NOW));
    }

    private static HealthComponentDescriptor descriptor(
            HealthComponentId id, HealthActivation activation, HealthAggregationPolicy policy) {
        return new HealthComponentDescriptor(id, activation, policy);
    }

    private static HealthObservation observation(
            HealthComponentId id, HealthObservationStatus status, Instant observedAt, Instant expiresAt) {
        return new HealthObservation(id, status, observedAt, expiresAt, "", Map.of());
    }
}
