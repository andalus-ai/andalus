package tech.kayys.andalus.runtime.identity;

import jakarta.enterprise.inject.Instance;
import org.junit.jupiter.api.Test;
import tech.kayys.andalus.telemetry.Metrics;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AnpKeyRotationMetricsTest {

    @Test
    void emitsAggregateRecoverySignalsWithOnlyLowCardinalityTags() {
        @SuppressWarnings("unchecked")
        Instance<Metrics> instance = mock(Instance.class);
        Metrics sink = mock(Metrics.class);
        when(instance.isResolvable()).thenReturn(true);
        when(instance.get()).thenReturn(sink);
        var metrics = new AnpKeyRotationMetrics(instance);

        metrics.recoveryBatch(3, Duration.ofMillis(42));
        metrics.recoveryFailure();
        metrics.deadLetterRequeued();
        metrics.recoveryStatus(new PostgresAnpKeyRotationRecoveryQueue.RecoveryStatus(
                7, 2, 4, 1, Instant.parse("2026-12-15T08:00:00Z")),
                Instant.parse("2026-12-15T08:01:00Z"));

        verify(sink).counter("andalus.anp.rotation.recovery.batches", 1,
                Map.of("outcome", "success"));
        verify(sink).counter("andalus.anp.rotation.recovery.claimed", 3, Map.of());
        verify(sink).histogram("andalus.anp.rotation.recovery.batch.duration", 42.0, Map.of());
        verify(sink).counter("andalus.anp.rotation.recovery.failures", 1, Map.of());
        verify(sink).counter("andalus.anp.rotation.recovery.requeues", 1, Map.of());
        verify(sink).gauge("andalus.anp.rotation.pending", 7.0, Map.of("component", "key-rotation"));
        verify(sink).gauge("andalus.anp.rotation.due", 4.0, Map.of("component", "key-rotation"));
        verify(sink).gauge("andalus.anp.rotation.leased", 2.0, Map.of("component", "key-rotation"));
        verify(sink).gauge("andalus.anp.rotation.dead_lettered", 1.0, Map.of("component", "key-rotation"));
        verify(sink).gauge("andalus.anp.rotation.oldest_pending_age_seconds", 60.0,
                Map.of("component", "key-rotation"));
    }

    @Test
    void missingTelemetryBackendDoesNotBreakInstrumentation() {
        var metrics = new AnpKeyRotationMetrics(null);
        metrics.recoveryBatch(0, Duration.ZERO);
        metrics.recoveryFailure();
        metrics.deadLetterRequeued();
        metrics.recoveryStatus(new PostgresAnpKeyRotationRecoveryQueue.RecoveryStatus(
                0, 0, 0, 0, null), Instant.now());
    }
}
