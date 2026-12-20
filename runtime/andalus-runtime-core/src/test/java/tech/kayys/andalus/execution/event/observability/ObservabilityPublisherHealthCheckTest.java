package tech.kayys.andalus.execution.event.observability;

import jakarta.enterprise.inject.Instance;
import org.eclipse.microprofile.health.HealthCheckResponse;
import org.junit.jupiter.api.Test;
import tech.kayys.andalus.health.api.HealthActivation;
import tech.kayys.andalus.health.api.HealthAggregationPolicy;
import tech.kayys.andalus.health.api.HealthObservationStatus;
import tech.kayys.andalus.observability.ObservabilityPublisher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ObservabilityPublisherHealthCheckTest {

    @Test
    void unconfiguredPublisherIsDisabledForPortableAggregationAndRemainsMicroProfileUp() throws Exception {
        Instance<ObservabilityPublisher> publishers = mock(Instance.class);
        when(publishers.isResolvable()).thenReturn(false);
        var check = new ObservabilityPublisherHealthCheck(publishers);

        assertEquals(HealthActivation.DISABLED, check.descriptor().activation());
        assertEquals(HealthAggregationPolicy.DIAGNOSTIC_ONLY, check.descriptor().aggregationPolicy());

        HealthCheckResponse response = check.readinessCheck().call();
        assertEquals("observability-publisher", response.getName());
        assertEquals(HealthCheckResponse.Status.UP, response.getStatus());
        assertEquals("not-configured", response.getData().orElseThrow().get("publisher"));
    }

    @Test
    void configuredNonBoundedPublisherIsDiagnosticAndDoesNotExposeImplementationDetails() {
        Instance<ObservabilityPublisher> publishers = mock(Instance.class);
        ObservabilityPublisher publisher = mock(ObservabilityPublisher.class);
        when(publishers.isResolvable()).thenReturn(true);
        when(publishers.get()).thenReturn(publisher);
        var check = new ObservabilityPublisherHealthCheck(publishers);

        assertEquals(HealthActivation.ENABLED, check.descriptor().activation());
        assertEquals(HealthAggregationPolicy.DIAGNOSTIC_ONLY, check.descriptor().aggregationPolicy());

        var observation = check.observe();
        assertEquals(HealthObservationStatus.UP, observation.status());
        assertEquals("true", observation.details().get("configured"));
        assertEquals("false", observation.details().get("boundedWorker"));
        assertFalse(observation.details().containsKey("implementation"));
    }

    @Test
    void boundedPublisherObservationContainsOnlyAllowlistedQueueAndDeliveryMetrics() {
        Instance<ObservabilityPublisher> publishers = mock(Instance.class);
        ObservabilityPublisher delegate = mock(ObservabilityPublisher.class);
        when(delegate.enabled()).thenReturn(true);
        var async = new BoundedAsyncObservabilityPublisher(
                delegate, 8, BoundedAsyncObservabilityPublisher.OverflowPolicy.DROP_NEWEST,
                java.time.Duration.ZERO);
        when(publishers.isResolvable()).thenReturn(true);
        when(publishers.get()).thenReturn(async);
        try {
            var observation = new ObservabilityPublisherHealthCheck(publishers).observe();

            assertEquals(HealthObservationStatus.UP, observation.status());
            assertEquals("true", observation.details().get("boundedWorker"));
            assertEquals("true", observation.details().get("workerAlive"));
            assertEquals("8", observation.details().get("queueCapacity"));
            assertTrue(observation.details().containsKey("queueUtilization"));
            assertFalse(observation.details().containsKey("exception"));
        } finally {
            async.close();
        }
    }
}
