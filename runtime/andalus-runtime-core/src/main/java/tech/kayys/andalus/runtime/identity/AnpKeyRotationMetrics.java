package tech.kayys.andalus.runtime.identity;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import tech.kayys.andalus.telemetry.Metrics;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Low-cardinality telemetry for durable ANP key-rotation recovery.
 * Never attach DIDs, actors, operation IDs, key IDs, or worker IDs as tags.
 */
@ApplicationScoped
public class AnpKeyRotationMetrics {
    private static final String PREFIX = "andalus.anp.rotation.";
    private final Instance<Metrics> metrics;

    @Inject
    public AnpKeyRotationMetrics(Instance<Metrics> metrics) {
        this.metrics = metrics;
    }

    public void recoveryBatch(int claimed, Duration duration) {
        counter("recovery.batches", Map.of("outcome", "success"));
        counter("recovery.claimed", claimed, Map.of());
        if (duration != null && !duration.isNegative()) {
            histogram("recovery.batch.duration", duration.toNanos() / 1_000_000.0, Map.of());
        }
    }

    public void recoveryFailure() {
        counter("recovery.failures", Map.of());
    }

    public void deadLetterRequeued() {
        counter("recovery.requeues", Map.of());
    }

    public void recoveryStatus(PostgresAnpKeyRotationRecoveryQueue.RecoveryStatus status, Instant now) {
        gauge("pending", status.pending());
        gauge("due", status.due());
        gauge("leased", status.leased());
        gauge("dead_lettered", status.deadLettered());
        long oldestAge = status.oldestPendingAt() == null ? 0
                : Math.max(0, Duration.between(status.oldestPendingAt(), now).toMillis()) / 1000;
        gauge("oldest_pending_age_seconds", oldestAge);
    }

    private void counter(String name, Map<String, String> tags) {
        counter(name, 1, tags);
    }

    private void counter(String name, long amount, Map<String, String> tags) {
        withMetrics(sink -> sink.counter(PREFIX + name, amount, tags));
    }

    private void histogram(String name, double value, Map<String, String> tags) {
        withMetrics(sink -> sink.histogram(PREFIX + name, value, tags));
    }

    private void gauge(String name, double value) {
        withMetrics(sink -> sink.gauge(PREFIX + name, value, Map.of("component", "key-rotation")));
    }

    private void withMetrics(Consumer<Metrics> action) {
        try {
            if (metrics != null && metrics.isResolvable()) {
                Metrics sink = metrics.get();
                if (sink != null) action.accept(sink);
            }
        } catch (RuntimeException ignored) {
            // Telemetry must never affect durable key-rotation behavior.
        }
    }
}
