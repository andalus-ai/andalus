package tech.kayys.andalus.model.catalog;

import jakarta.enterprise.inject.Instance;
import org.junit.jupiter.api.Test;
import tech.kayys.andalus.telemetry.Metrics;

import java.time.Duration;
import java.util.Map;

import static org.mockito.Mockito.*;

class ModelOrchestrationMetricsTest {

    @SuppressWarnings("unchecked")
    private ModelOrchestrationMetrics metrics(Metrics sink) {
        Instance<Metrics> instance = mock(Instance.class);
        when(instance.isResolvable()).thenReturn(true);
        when(instance.get()).thenReturn(sink);
        return new ModelOrchestrationMetrics(instance);
    }

    @Test
    void recordsTokenUsageWithLongCounterContract() {
        Metrics sink = mock(Metrics.class);
        ModelOrchestrationMetrics metrics = metrics(sink);

        metrics.tokenUsage(120, 45);

        verify(sink).counter("andalus.inference.tokens.input", 120L, Map.of());
        verify(sink).counter("andalus.inference.tokens.output", 45L, Map.of());
    }

    @Test
    void recordsRoutingAndLifecycleOutcomesWithBoundedLabels() {
        Metrics sink = mock(Metrics.class);
        ModelOrchestrationMetrics metrics = metrics(sink);

        metrics.routingDecision(
                ModelOrchestrationMetrics.RoutingMode.RUNTIME,
                ModelOrchestrationMetrics.RoutingOutcome.SELECTED);
        metrics.agentExecution(
                ModelOrchestrationMetrics.ExecutionOutcome.SUCCESS,
                Duration.ofMillis(25));

        verify(sink).counter("andalus.inference.routing.decisions", 1L,
                Map.of("mode", "runtime", "outcome", "selected"));
        verify(sink).counter("andalus.inference.agent.executions", 1L,
                Map.of("outcome", "success"));
        verify(sink).histogram("andalus.inference.agent.execution.duration", 25.0,
                Map.of("outcome", "success"));
    }

    @Test
    void instrumentationFailureDoesNotEscapeIntoExecution() {
        Metrics sink = mock(Metrics.class);
        doThrow(new IllegalStateException("metrics backend unavailable"))
                .when(sink).counter(anyString(), anyLong(), anyMap());
        ModelOrchestrationMetrics metrics = metrics(sink);

        org.junit.jupiter.api.Assertions.assertDoesNotThrow(() -> metrics.tokenUsage(1, 2));
    }

    @Test
    void rejectsNegativeTokenUsage() {
        ModelOrchestrationMetrics metrics = metrics(mock(Metrics.class));
        org.junit.jupiter.api.Assertions.assertThrows(
                IllegalArgumentException.class, () -> metrics.tokenUsage(-1, 0));
    }
}
