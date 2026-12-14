package tech.kayys.andalus.runtime.identity;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.eclipse.microprofile.health.HealthCheck;
import org.eclipse.microprofile.health.HealthCheckResponse;
import org.eclipse.microprofile.health.Readiness;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * Readiness diagnostics for durable ANP key-rotation recovery.
 *
 * <p>Backlog and dead-letter conditions are surfaced as alert data rather than
 * failing readiness: removing every runtime instance would not remediate an
 * operator-owned dead letter and could amplify a recovery backlog. A failure
 * to read the durable queue does fail readiness because recovery state can no
 * longer be observed safely.
 */
@ApplicationScoped
public class AnpKeyRotationRecoveryHealthCheck {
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

    static long oldestPendingAgeSeconds(Instant oldestPendingAt, Instant now) {
        if (oldestPendingAt == null) {
            return -1;
        }
        return Math.max(0, Duration.between(oldestPendingAt, now).getSeconds());
    }
}
