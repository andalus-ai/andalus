package tech.kayys.andalus.runtime.identity;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.eclipse.microprofile.health.HealthCheck;
import org.eclipse.microprofile.health.HealthCheckResponse;
import org.eclipse.microprofile.health.Readiness;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;

import tech.kayys.andalus.health.api.HealthActivation;
import tech.kayys.andalus.health.api.HealthAggregationPolicy;
import tech.kayys.andalus.health.api.HealthComponentDescriptor;
import tech.kayys.andalus.health.api.HealthComponentId;
import tech.kayys.andalus.health.api.HealthObservation;
import tech.kayys.andalus.health.api.HealthObservationStatus;
import tech.kayys.andalus.health.api.HealthProbe;

/**
 * Readiness diagnostics for durable ANP key-rotation recovery.
 *
 * <p>Backlog and dead-letter conditions are surfaced as alert data rather than
 * failing readiness: removing every runtime instance would not remediate an
 * operator-owned dead letter and could amplify a recovery backlog. A failure
 * to read the durable queue does fail readiness because recovery state can no
 * longer be observed safely.</p>
 */
@ApplicationScoped
public class AnpKeyRotationRecoveryHealthCheck implements HealthProbe {
    private static final HealthComponentDescriptor DESCRIPTOR = new HealthComponentDescriptor(
            new HealthComponentId("andalus.runtime:anp-key-rotation-recovery"),
            HealthActivation.ENABLED,
            HealthAggregationPolicy.REQUIRED);
    private static final Duration OBSERVATION_TTL = Duration.ofSeconds(30);

    private final PostgresAnpKeyRotationRecoveryQueue recoveryQueue;
    private final Duration oldestPendingThreshold;

    @Inject
    public AnpKeyRotationRecoveryHealthCheck(
            PostgresAnpKeyRotationRecoveryQueue recoveryQueue,
            @ConfigProperty(name = "andalus.anp.rotation.health.oldest-pending-threshold",
                    defaultValue = "PT15M") Duration oldestPendingThreshold) {
        this.recoveryQueue = Objects.requireNonNull(recoveryQueue, "recoveryQueue");
        this.oldestPendingThreshold = Objects.requireNonNull(oldestPendingThreshold,
                "oldestPendingThreshold");
        if (oldestPendingThreshold.isNegative() || oldestPendingThreshold.isZero()) {
            throw new IllegalArgumentException("oldestPendingThreshold must be positive");
        }
    }

    @Override
    public HealthComponentDescriptor descriptor() {
        return DESCRIPTOR;
    }

    /**
     * A successful read is UP even when backlog/dead-letter alerts are present.
     * Queue read failures propagate to RuntimeHealthReadinessService, which
     * converts them to a sanitized UNAVAILABLE observation for this REQUIRED
     * component.
     */
    @Override
    public HealthObservation observe() {
        return toObservation(recoveryQueue.recoveryStatus(), Instant.now(), oldestPendingThreshold);
    }

    @Readiness
    public HealthCheck readinessCheck() {
        return () -> {
            PostgresAnpKeyRotationRecoveryQueue.RecoveryStatus status = recoveryQueue.recoveryStatus();
            Instant now = Instant.now();
            long oldestAgeSeconds = oldestPendingAgeSeconds(status.oldestPendingAt(), now);
            boolean oldestPendingAlert = oldestAgeSeconds >= 0
                    && Duration.ofSeconds(oldestAgeSeconds).compareTo(oldestPendingThreshold) >= 0;

            return HealthCheckResponse.named("anp-key-rotation-recovery")
                    .up()
                    .withData("pending", status.pending())
                    .withData("due", status.due())
                    .withData("leased", status.leased())
                    .withData("dead-lettered", status.deadLettered())
                    .withData("oldest-pending-age-seconds", oldestAgeSeconds)
                    .withData("alert.dead-lettered", status.deadLettered() > 0)
                    .withData("alert.oldest-pending", oldestPendingAlert)
                    .withData("oldest-pending-threshold-seconds", oldestPendingThreshold.toSeconds())
                    .build();
        };
    }

    static HealthObservation toObservation(
            PostgresAnpKeyRotationRecoveryQueue.RecoveryStatus status,
            Instant observedAt,
            Duration oldestPendingThreshold) {
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(observedAt, "observedAt");
        Objects.requireNonNull(oldestPendingThreshold, "oldestPendingThreshold");
        if (oldestPendingThreshold.isNegative() || oldestPendingThreshold.isZero()) {
            throw new IllegalArgumentException("oldestPendingThreshold must be positive");
        }

        long oldestAgeSeconds = oldestPendingAgeSeconds(status.oldestPendingAt(), observedAt);
        boolean deadLetterAlert = status.deadLettered() > 0;
        boolean oldestPendingAlert = oldestAgeSeconds >= 0
                && Duration.ofSeconds(oldestAgeSeconds).compareTo(oldestPendingThreshold) >= 0;

        return new HealthObservation(
                DESCRIPTOR.id(),
                HealthObservationStatus.UP,
                observedAt,
                observedAt.plus(OBSERVATION_TTL),
                deadLetterAlert || oldestPendingAlert
                        ? "ANP key-rotation recovery queue is readable; recovery alerts are present"
                        : "ANP key-rotation recovery queue is readable",
                Map.of(
                        "pending", Long.toString(status.pending()),
                        "due", Long.toString(status.due()),
                        "leased", Long.toString(status.leased()),
                        "deadLettered", Long.toString(status.deadLettered()),
                        "oldestPendingAgeSeconds", Long.toString(oldestAgeSeconds),
                        "alertDeadLettered", Boolean.toString(deadLetterAlert),
                        "alertOldestPending", Boolean.toString(oldestPendingAlert),
                        "oldestPendingThresholdSeconds", Long.toString(oldestPendingThreshold.toSeconds())));
    }

    static long oldestPendingAgeSeconds(Instant oldestPendingAt, Instant now) {
        if (oldestPendingAt == null) {
            return -1;
        }
        return Math.max(0, Duration.between(oldestPendingAt, now).getSeconds());
    }
}
