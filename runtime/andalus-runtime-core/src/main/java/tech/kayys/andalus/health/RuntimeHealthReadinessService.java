package tech.kayys.andalus.health;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import tech.kayys.andalus.health.api.HealthActivation;
import tech.kayys.andalus.health.api.HealthAggregationPolicy;
import tech.kayys.andalus.health.api.HealthComponentDescriptor;
import tech.kayys.andalus.health.api.HealthComponentId;
import tech.kayys.andalus.health.api.HealthObservation;
import tech.kayys.andalus.health.api.HealthObservationStatus;
import tech.kayys.andalus.health.api.HealthProbe;
import tech.kayys.andalus.health.api.HealthReadinessEvaluator;
import tech.kayys.andalus.health.api.HealthReadinessReport;

/**
 * CDI composition boundary for portable runtime health probes.
 *
 * <p>Framework owns the probe and readiness contracts. This Runtime service
 * discovers CDI-provided probes, executes eligible probes, converts probe
 * failures into safe UNAVAILABLE observations, and delegates policy decisions
 * to the pure Framework evaluator.</p>
 *
 * <p>Probes must perform bounded work. This service intentionally does not
 * introduce an executor or a second timeout mechanism; host scheduling and
 * concurrency policy remain outside the portable contract.</p>
 */
@ApplicationScoped
public class RuntimeHealthReadinessService {

    private final List<HealthProbe> probes;
    private final Duration failureObservationTtl;
    private final Clock clock;

    @Inject
    public RuntimeHealthReadinessService(
            Instance<HealthProbe> probes,
            @ConfigProperty(name = "andalus.health.failure-observation-ttl", defaultValue = "PT30S")
            Duration failureObservationTtl) {
        this(probes.stream().toList(), failureObservationTtl, Clock.systemUTC());
    }

    RuntimeHealthReadinessService(
            List<? extends HealthProbe> probes,
            Duration failureObservationTtl,
            Clock clock) {
        this.probes = List.copyOf(Objects.requireNonNull(probes, "probes"));
        this.failureObservationTtl = Objects.requireNonNull(failureObservationTtl, "failureObservationTtl");
        this.clock = Objects.requireNonNull(clock, "clock");
        if (failureObservationTtl.isZero() || failureObservationTtl.isNegative()) {
            throw new IllegalArgumentException("failureObservationTtl must be positive");
        }
    }

    /**
     * Evaluates the current probe set using the configured clock.
     *
     * @throws IllegalStateException when the host has not registered any
     *         probes; an uninitialized readiness source is not reported as ready
     */
    public HealthReadinessReport evaluate() {
        return evaluateAt(clock.instant());
    }

    /**
     * Evaluates one probe snapshot at a caller-supplied instant.
     *
     * <p>Descriptor IDs are validated before any probe executes, preventing
     * ambiguous component ownership from causing partial side effects.</p>
     */
    public HealthReadinessReport evaluateAt(Instant evaluatedAt) {
        Objects.requireNonNull(evaluatedAt, "evaluatedAt");
        if (probes.isEmpty()) {
            throw new IllegalStateException("No runtime health probes are registered");
        }

        List<ProbeBinding> bindings = new ArrayList<>(probes.size());
        Set<HealthComponentId> componentIds = new HashSet<>();
        for (HealthProbe probe : probes) {
            Objects.requireNonNull(probe, "probes must not contain null");
            HealthComponentDescriptor descriptor =
                    Objects.requireNonNull(probe.descriptor(), "probe descriptor must not be null");
            if (!componentIds.add(descriptor.id())) {
                throw new IllegalStateException(
                        "Duplicate runtime health component ID: " + descriptor.id().value());
            }
            bindings.add(new ProbeBinding(probe, descriptor));
        }

        List<HealthComponentDescriptor> descriptors = bindings.stream()
                .map(ProbeBinding::descriptor)
                .toList();
        List<HealthObservation> observations = new ArrayList<>(bindings.size());

        for (ProbeBinding binding : bindings) {
            HealthComponentDescriptor descriptor = binding.descriptor();
            if (descriptor.activation() != HealthActivation.ENABLED
                    || descriptor.aggregationPolicy() == HealthAggregationPolicy.DISABLED) {
                continue;
            }

            try {
                HealthObservation observation = binding.probe().observe();
                if (observation == null || !descriptor.id().equals(observation.componentId())) {
                    observations.add(unavailable(descriptor.id(), evaluatedAt));
                } else {
                    observations.add(observation);
                }
            } catch (Exception ignored) {
                // Do not leak exception messages, SQL, endpoints, credentials or stack traces.
                observations.add(unavailable(descriptor.id(), evaluatedAt));
            }
        }

        return HealthReadinessEvaluator.evaluate(descriptors, observations, evaluatedAt);
    }

    private HealthObservation unavailable(HealthComponentId componentId, Instant evaluatedAt) {
        return new HealthObservation(
                componentId,
                HealthObservationStatus.UNAVAILABLE,
                evaluatedAt,
                evaluatedAt.plus(failureObservationTtl),
                "Probe execution failed",
                Map.of("reason", "probe-failed"));
    }

    private record ProbeBinding(HealthProbe probe, HealthComponentDescriptor descriptor) {
    }
}
