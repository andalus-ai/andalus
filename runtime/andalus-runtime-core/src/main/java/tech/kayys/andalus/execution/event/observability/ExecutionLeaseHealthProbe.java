package tech.kayys.andalus.execution.event.observability;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import tech.kayys.andalus.health.api.HealthActivation;
import tech.kayys.andalus.health.api.HealthAggregationPolicy;
import tech.kayys.andalus.health.api.HealthComponentDescriptor;
import tech.kayys.andalus.health.api.HealthComponentId;
import tech.kayys.andalus.health.api.HealthObservation;
import tech.kayys.andalus.health.api.HealthObservationStatus;
import tech.kayys.andalus.health.api.HealthProbe;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;

/**
 * Portable diagnostic view of execution lease heartbeat telemetry.
 *
 * <p>Heartbeat participation is opt-in: bounded executions may never renew a
 * lease. A stale heartbeat is therefore reported as DEGRADED and the component
 * is DIAGNOSTIC_ONLY; it must not make an otherwise healthy runtime unready.</p>
 */
@ApplicationScoped
public class ExecutionLeaseHealthProbe implements HealthProbe {
    private static final Duration HEARTBEAT_STALE_AFTER = Duration.ofSeconds(60);
    private static final Duration OBSERVATION_TTL = Duration.ofSeconds(15);
    private static final HealthComponentDescriptor DESCRIPTOR = new HealthComponentDescriptor(
            new HealthComponentId("andalus.runtime:execution-lease-heartbeats"),
            HealthActivation.ENABLED,
            HealthAggregationPolicy.DIAGNOSTIC_ONLY);

    private final ExecutionLeaseMetricsObserver observer;
    private final Clock clock;

    @Inject
    public ExecutionLeaseHealthProbe(ExecutionLeaseMetricsObserver observer) {
        this(observer, Clock.systemUTC());
    }

    ExecutionLeaseHealthProbe(ExecutionLeaseMetricsObserver observer, Clock clock) {
        this.observer = observer;
        this.clock = clock;
    }

    @Override
    public HealthComponentDescriptor descriptor() {
        return DESCRIPTOR;
    }

    @Override
    public HealthObservation observe() {
        long heartbeatAge = observer.millisSinceLastHeartbeat();
        boolean heartbeatObserved = heartbeatAge >= 0;
        boolean heartbeatFresh = observer.heartbeatFresh(HEARTBEAT_STALE_AFTER);
        HealthObservationStatus status = heartbeatObserved && !heartbeatFresh
                ? HealthObservationStatus.DEGRADED
                : HealthObservationStatus.UP;

        Instant observedAt = clock.instant();
        Map<String, String> details = Map.of(
                "active.leases", Long.toString(observer.activeLeaseCount()),
                "heartbeat.observed", Boolean.toString(heartbeatObserved),
                "heartbeat.age.ms", Long.toString(heartbeatAge),
                "heartbeat.stale.after.ms", Long.toString(HEARTBEAT_STALE_AFTER.toMillis()),
                "ownership.losses", Long.toString(observer.ownershipLossCount()),
                "renewals.success", Long.toString(observer.renewalSuccessCount()),
                "renewals.failure", Long.toString(observer.renewalFailureCount()),
                "renewals.rejected", Long.toString(observer.renewalRejectionCount()));

        return new HealthObservation(
                DESCRIPTOR.id(),
                status,
                observedAt,
                observedAt.plus(OBSERVATION_TTL),
                status == HealthObservationStatus.UP
                        ? "Execution lease heartbeat telemetry is within its diagnostic window"
                        : "Execution lease heartbeat telemetry is stale",
                details);
    }
}
