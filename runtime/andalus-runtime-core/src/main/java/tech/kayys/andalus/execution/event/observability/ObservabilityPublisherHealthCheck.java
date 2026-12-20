package tech.kayys.andalus.execution.event.observability;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import org.eclipse.microprofile.health.HealthCheck;
import org.eclipse.microprofile.health.HealthCheckResponse;
import org.eclipse.microprofile.health.Readiness;
import tech.kayys.andalus.health.api.HealthActivation;
import tech.kayys.andalus.health.api.HealthAggregationPolicy;
import tech.kayys.andalus.health.api.HealthComponentDescriptor;
import tech.kayys.andalus.health.api.HealthComponentId;
import tech.kayys.andalus.health.api.HealthObservation;
import tech.kayys.andalus.health.api.HealthObservationStatus;
import tech.kayys.andalus.health.api.HealthProbe;
import tech.kayys.andalus.observability.ObservabilityPublisher;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;

/**
 * Reports the health of the runtime-owned asynchronous observation worker.
 *
 * <p>Queue saturation, dropped events and delivery failures are diagnostic
 * signals, not readiness failures: taking the whole runtime out of service
 * would amplify backpressure. The portable probe is therefore diagnostic-only.
 * The existing MicroProfile readiness response remains unchanged.</p>
 */
@ApplicationScoped
public class ObservabilityPublisherHealthCheck implements HealthProbe {
    private static final HealthComponentId COMPONENT_ID =
            new HealthComponentId("andalus.runtime:observability-publisher");
    private static final Duration OBSERVATION_TTL = Duration.ofSeconds(15);

    private final Instance<ObservabilityPublisher> publishers;

    @Inject
    public ObservabilityPublisherHealthCheck(Instance<ObservabilityPublisher> publishers) {
        this.publishers = Objects.requireNonNull(publishers, "publishers");
    }

    @Override
    public HealthComponentDescriptor descriptor() {
        HealthActivation activation = publishers.isResolvable()
                ? HealthActivation.ENABLED
                : HealthActivation.DISABLED;
        return new HealthComponentDescriptor(
                COMPONENT_ID, activation, HealthAggregationPolicy.DIAGNOSTIC_ONLY);
    }

    @Override
    public HealthObservation observe() {
        Instant observedAt = Instant.now();
        if (!publishers.isResolvable()) {
            return observation(HealthObservationStatus.UP, observedAt,
                    "Observability publisher is not configured",
                    Map.of("configured", "false"));
        }

        ObservabilityPublisher publisher = publishers.get();
        if (!(publisher instanceof BoundedAsyncObservabilityPublisher async)) {
            return observation(HealthObservationStatus.UP, observedAt,
                    "Observability publisher is configured",
                    Map.of("configured", "true", "boundedWorker", "false"));
        }

        int queueSize = async.queueSize();
        int queueCapacity = async.queueCapacity();
        double utilization = queueCapacity == 0 ? 0.0 : (double) queueSize / queueCapacity;
        boolean workerAlive = async.isWorkerAlive();

        return observation(
                workerAlive ? HealthObservationStatus.UP : HealthObservationStatus.DOWN,
                observedAt,
                workerAlive
                        ? "Observability publisher worker is running"
                        : "Observability publisher worker is stopped",
                Map.of(
                        "configured", "true",
                        "boundedWorker", "true",
                        "workerAlive", Boolean.toString(workerAlive),
                        "queueSize", Integer.toString(queueSize),
                        "queueCapacity", Integer.toString(queueCapacity),
                        "queueUtilization", String.format(java.util.Locale.ROOT, "%.4f", utilization),
                        "eventsAccepted", Long.toString(async.acceptedCount()),
                        "eventsDelivered", Long.toString(async.deliveredCount()),
                        "eventsDropped", Long.toString(async.droppedCount()),
                        "deliveryFailures", Long.toString(async.failureCount())));
    }

    private static HealthObservation observation(
            HealthObservationStatus status,
            Instant observedAt,
            String message,
            Map<String, String> details) {
        return new HealthObservation(
                COMPONENT_ID, status, observedAt, observedAt.plus(OBSERVATION_TTL), message, details);
    }

    @Readiness
    public HealthCheck readinessCheck() {
        return () -> {
            if (!publishers.isResolvable()) {
                return HealthCheckResponse.named("observability-publisher")
                        .up()
                        .withData("publisher", "not-configured")
                        .build();
            }

            ObservabilityPublisher publisher = publishers.get();
            if (!(publisher instanceof BoundedAsyncObservabilityPublisher async)) {
                return HealthCheckResponse.named("observability-publisher")
                        .up()
                        .withData("publisher", publisher.getClass().getSimpleName())
                        .build();
            }

            boolean workerAlive = async.isWorkerAlive();
            double utilization = async.queueCapacity() == 0
                    ? 0.0
                    : (double) async.queueSize() / async.queueCapacity();

            var response = HealthCheckResponse.named("observability-publisher")
                    .withData("worker.alive", workerAlive)
                    .withData("queue.size", async.queueSize())
                    .withData("queue.capacity", async.queueCapacity())
                    .withData("queue.utilization", String.format(java.util.Locale.ROOT, "%.4f", utilization))
                    .withData("events.accepted", async.acceptedCount())
                    .withData("events.delivered", async.deliveredCount())
                    .withData("events.dropped", async.droppedCount())
                    .withData("delivery.failures", async.failureCount());

            return workerAlive ? response.up().build() : response.down().build();
        };
    }
}
