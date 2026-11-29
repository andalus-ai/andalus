package tech.kayys.andalus.model.catalog;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import tech.kayys.andalus.harness.inference.health.ProviderHealthObservation;
import tech.kayys.andalus.harness.inference.health.ProviderHealthSnapshot;
import tech.kayys.andalus.harness.inference.health.ProviderHealthState;
import tech.kayys.andalus.telemetry.Metrics;

import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Runtime-owned publisher for immutable provider-health snapshots.
 *
 * <p>Provider probes and adapters report observations; this component does not
 * perform network checks or infer health from catalog refreshes. Every update
 * publishes a complete immutable snapshot. Expiry is evaluated by Framework
 * contracts at planning/dispatch time, so an expired observation becomes
 * UNKNOWN without a background timer.</p>
 */
@ApplicationScoped
public class ProviderHealthManager {
    private static final String PREFIX = "andalus.inference.provider.health.";
    private final AtomicReference<ProviderHealthSnapshot> current =
            new AtomicReference<>(ProviderHealthSnapshot.empty());
    private final AtomicReference<Long> generation = new AtomicReference<>(0L);
    private final Instance<Metrics> metrics;
    private final Clock clock;

    @Inject
    public ProviderHealthManager(Instance<Metrics> metrics) {
        this(metrics, Clock.systemUTC());
    }

    ProviderHealthManager(Instance<Metrics> metrics, Clock clock) {
        this.metrics = metrics;
        this.clock = Objects.requireNonNull(clock, "clock is required");
    }

    /** Constructor for deterministic embedding and unit tests without a metrics backend. */
    ProviderHealthManager(Clock clock) {
        this(null, clock);
    }

    public ProviderHealthSnapshot snapshot() {
        return current.get();
    }

    public long generation() {
        return generation.get();
    }

    /** Atomically upserts one provider observation. */
    public synchronized ProviderHealthSnapshot publish(ProviderHealthObservation observation) {
        Objects.requireNonNull(observation, "observation is required");
        Map<String, ProviderHealthObservation> next = new LinkedHashMap<>(current.get().observations());
        next.put(observation.providerId(), observation);
        return publishSnapshot(next);
    }

    /**
     * Atomically replaces all observations. Duplicate provider IDs are rejected
     * before publication; an invalid replacement leaves the current snapshot intact.
     */
    public synchronized ProviderHealthSnapshot replace(
            Collection<ProviderHealthObservation> observations) {
        Objects.requireNonNull(observations, "observations are required");
        Map<String, ProviderHealthObservation> next = new LinkedHashMap<>();
        for (ProviderHealthObservation observation : observations) {
            Objects.requireNonNull(observation, "observation must not be null");
            if (next.putIfAbsent(observation.providerId(), observation) != null) {
                throw new IllegalArgumentException(
                        "Duplicate provider health observation: " + observation.providerId());
            }
        }
        return publishSnapshot(next);
    }

    /** Removes one provider observation; absent IDs are a no-op. */
    public synchronized ProviderHealthSnapshot remove(String providerId) {
        if (providerId == null || providerId.isBlank()) {
            throw new IllegalArgumentException("providerId is required");
        }
        Map<String, ProviderHealthObservation> next = new LinkedHashMap<>(current.get().observations());
        if (next.remove(providerId) == null) {
            return current.get();
        }
        return publishSnapshot(next);
    }

    private ProviderHealthSnapshot publishSnapshot(Map<String, ProviderHealthObservation> observations) {
        ProviderHealthSnapshot next = new ProviderHealthSnapshot(observations);
        current.set(next);
        generation.updateAndGet(value -> value + 1);
        recordSnapshotMetrics(next, clock.instant());
        return next;
    }

    private void recordSnapshotMetrics(ProviderHealthSnapshot snapshot, Instant evaluatedAt) {
        if (metrics == null) {
            return;
        }
        try {
            if (!metrics.isResolvable()) {
                return;
            }
            Metrics sink = metrics.get();
            if (sink == null) {
                return;
            }
            Map<ProviderHealthState, Long> counts = new EnumMap<>(ProviderHealthState.class);
            for (ProviderHealthState state : ProviderHealthState.values()) {
                counts.put(state, 0L);
            }
            snapshot.observations().keySet().forEach(providerId -> {
                ProviderHealthState state = snapshot.stateAt(providerId, evaluatedAt);
                counts.compute(state, (ignored, count) -> count + 1);
            });
            counts.forEach((state, count) -> sink.gauge(
                    PREFIX + "providers",
                    count.doubleValue(),
                    Map.of("state", state.name().toLowerCase())));
            sink.counter(PREFIX + "snapshot.published", 1, Map.of());
        } catch (RuntimeException ignored) {
            // Health publication is authoritative; metrics must never block it.
        }
    }
}
