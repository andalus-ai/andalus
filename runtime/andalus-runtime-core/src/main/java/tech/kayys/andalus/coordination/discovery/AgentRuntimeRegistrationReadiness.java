package tech.kayys.andalus.coordination.discovery;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import jakarta.enterprise.context.ApplicationScoped;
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

/**
 * Opt-in readiness signal for hosts that require distributed agent registration.
 *
 * <p>It deliberately does not represent process liveness. An application that
 * does not use distributed registration leaves this check NOT_CONFIGURED and
 * therefore does not become unready.</p>
 */
@ApplicationScoped
public class AgentRuntimeRegistrationReadiness implements HealthProbe {

    private static final HealthComponentId COMPONENT_ID =
            new HealthComponentId("andalus.runtime:agent-registration");
    private static final Duration OBSERVATION_TTL = Duration.ofSeconds(30);

    public enum State {
        NOT_CONFIGURED,
        STARTING,
        READY,
        DEGRADED,
        STOPPED
    }

    private final AtomicReference<State> state = new AtomicReference<>(State.NOT_CONFIGURED);

    public State state() {
        return state.get();
    }

    public boolean isReady() {
        State current = state.get();
        return current == State.READY || current == State.NOT_CONFIGURED;
    }

    public void starting() {
        state.set(State.STARTING);
    }

    public void ready() {
        state.set(State.READY);
    }

    public void degraded() {
        state.set(State.DEGRADED);
    }

    public void stopped() {
        state.set(State.STOPPED);
    }

    @Override
    public HealthComponentDescriptor descriptor() {
        State current = state.get();
        HealthActivation activation = current == State.NOT_CONFIGURED
                ? HealthActivation.DISABLED
                : HealthActivation.ENABLED;
        return new HealthComponentDescriptor(
                COMPONENT_ID,
                activation,
                HealthAggregationPolicy.OPTIONAL);
    }

    @Override
    public HealthObservation observe() {
        State current = state.get();
        HealthObservationStatus status = switch (current) {
            case READY -> HealthObservationStatus.UP;
            case DEGRADED -> HealthObservationStatus.DEGRADED;
            case STARTING, STOPPED -> HealthObservationStatus.DOWN;
            case NOT_CONFIGURED -> HealthObservationStatus.NOT_APPLICABLE;
        };
        Instant observedAt = Instant.now();
        return new HealthObservation(
                COMPONENT_ID,
                status,
                observedAt,
                observedAt.plus(OBSERVATION_TTL),
                message(current),
                Map.of("state", current.name()));
    }

    @Readiness
    public HealthCheck readinessCheck() {
        return () -> {
            State current = state.get();
            boolean up = current == State.READY || current == State.NOT_CONFIGURED;
            if (up) {
                return HealthCheckResponse.named("agent-runtime-registration")
                        .up()
                        .withData("state", current.name())
                        .build();
            }
            return HealthCheckResponse.named("agent-runtime-registration")
                    .down()
                    .withData("state", current.name())
                    .build();
        };
    }

    private static String message(State state) {
        return switch (state) {
            case NOT_CONFIGURED -> "Distributed agent registration is not configured";
            case STARTING -> "Distributed agent registration is starting";
            case READY -> "Distributed agent registration is ready";
            case DEGRADED -> "Distributed agent registration is degraded";
            case STOPPED -> "Distributed agent registration is stopped";
        };
    }
}
