package tech.kayys.andalus.coordination.discovery;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.eclipse.microprofile.health.HealthCheckResponse;
import org.junit.jupiter.api.Test;

import tech.kayys.andalus.health.api.HealthActivation;
import tech.kayys.andalus.health.api.HealthAggregationPolicy;
import tech.kayys.andalus.health.api.HealthObservationStatus;
import tech.kayys.andalus.health.api.HealthReadinessEvaluator;

class AgentRuntimeRegistrationReadinessTest {

    @Test
    void remainsExcludedAndMicroProfileReadyWhenRegistrationIsNotConfigured() {
        AgentRuntimeRegistrationReadiness check = new AgentRuntimeRegistrationReadiness();

        assertEquals(HealthActivation.DISABLED, check.descriptor().activation());
        assertEquals(HealthAggregationPolicy.OPTIONAL, check.descriptor().aggregationPolicy());
        assertEquals(HealthCheckResponse.Status.UP, check.readinessCheck().call().getStatus());
        assertTrue(check.isReady());
    }

    @Test
    void exposesStartingAndStoppedStatesAsOptionalDownObservations() {
        AgentRuntimeRegistrationReadiness check = new AgentRuntimeRegistrationReadiness();

        check.starting();
        var starting = check.observe();

        assertEquals(HealthActivation.ENABLED, check.descriptor().activation());
        assertEquals(HealthObservationStatus.DOWN, starting.status());
        assertEquals("STARTING", starting.details().get("state"));

        check.stopped();
        var stopped = check.observe();

        assertEquals(HealthObservationStatus.DOWN, stopped.status());
        assertEquals("STOPPED", stopped.details().get("state"));
        assertEquals(HealthCheckResponse.Status.DOWN, check.readinessCheck().call().getStatus());
    }

    @Test
    void reportsReadyAndDegradedWithoutMakingOptionalRegistrationBlockAggregateReadiness() {
        AgentRuntimeRegistrationReadiness check = new AgentRuntimeRegistrationReadiness();

        check.starting();
        check.ready();
        var ready = check.observe();

        assertEquals(HealthObservationStatus.UP, ready.status());
        assertEquals("READY", ready.details().get("state"));
        assertTrue(ready.isFreshAt(ready.observedAt()));
        assertTrue(Duration.between(ready.observedAt(), ready.expiresAt())
                .compareTo(Duration.ofSeconds(30)) == 0);
        assertEquals(HealthCheckResponse.Status.UP, check.readinessCheck().call().getStatus());

        check.degraded();
        var degraded = check.observe();

        assertEquals(HealthObservationStatus.DEGRADED, degraded.status());
        assertEquals("DEGRADED", degraded.details().get("state"));
        assertFalse(degraded.status() == HealthObservationStatus.UP);
        assertEquals(HealthCheckResponse.Status.DOWN, check.readinessCheck().call().getStatus());
    }


    @Test
    void degradedOptionalRegistrationDoesNotBlockPortableReadiness() {
        AgentRuntimeRegistrationReadiness check = new AgentRuntimeRegistrationReadiness();
        check.starting();
        check.degraded();

        var descriptor = check.descriptor();
        var observation = check.observe();
        var report = HealthReadinessEvaluator.evaluate(
                List.of(descriptor),
                List.of(observation),
                Instant.now());

        assertTrue(report.isReady());
        assertFalse(report.components().getFirst().blocksReadiness());
    }

    @Test
    void usesStableNamespacedComponentIdentity() {
        AgentRuntimeRegistrationReadiness check = new AgentRuntimeRegistrationReadiness();

        assertEquals("andalus.runtime:agent-registration", check.descriptor().id().value());
        check.starting();
        assertEquals("andalus.runtime:agent-registration", check.descriptor().id().value());
    }
}
