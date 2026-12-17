package tech.kayys.andalus.model.catalog;

import tech.kayys.andalus.inference.catalog.ModelCatalogSnapshot;
import tech.kayys.andalus.inference.catalog.ModelCatalogReader;
import tech.kayys.andalus.inference.catalog.ModelDescriptor;
import tech.kayys.andalus.inference.catalog.ModelDescriptorBatch;
import tech.kayys.andalus.inference.catalog.ModelDescriptorSource;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import tech.kayys.andalus.observability.ObservationEvent;
import tech.kayys.andalus.observability.ObservabilityPublisher;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Runtime-owned lifecycle manager for the Framework's immutable model catalog.
 *
 * <p>Sources are refreshed concurrently and independently. A failed source
 * retains its last successful complete batch. Successful batches are committed
 * together only when their combined provider/model identities are unique.
 * Snapshot publication is atomic, so readers always observe one complete
 * immutable generation.</p>
 *
 * <p>This manager deliberately does not infer metadata, discover providers
 * from invocation SPIs, decide whether provenance is trusted, or determine
 * whether a model is currently invocable. Those are separate runtime policy
 * and provider-availability concerns.</p>
 */
@ApplicationScoped
public class ModelCatalogManager implements ModelCatalogReader {

    private final List<RegisteredSource> sources;
    private final Duration sourceTimeout;
    private final Clock clock;
    private final AtomicReference<ModelCatalogSnapshot> current;
    private final Map<String, ModelDescriptorBatch> lastKnownGood = new LinkedHashMap<>();
    private final Map<String, MutableSourceStatus> sourceStatuses = new LinkedHashMap<>();
    private CompletableFuture<RefreshReport> inFlight;

    @Inject
    Instance<ObservabilityPublisher> observabilityPublisherInstances;

    /**
     * CDI entry point. Optional sources are discovered from the application
     * deployment; deployments without sources start with an empty snapshot.
     * Hosts explicitly trigger refresh after their source dependencies are ready.
     */
    @Inject
    public ModelCatalogManager(Instance<ModelDescriptorSource> sources) {
        this(sources.stream().toList(), Duration.ofSeconds(10), Clock.systemUTC());
    }

    public ModelCatalogManager(
            Collection<? extends ModelDescriptorSource> sources,
            Duration sourceTimeout,
            Clock clock) {
        Objects.requireNonNull(sources, "sources are required");
        this.sourceTimeout = requirePositive(sourceTimeout, "sourceTimeout");
        this.clock = Objects.requireNonNull(clock, "clock is required");

        List<RegisteredSource> registered = new ArrayList<>();
        Map<String, Boolean> identities = new LinkedHashMap<>();
        for (ModelDescriptorSource source : sources) {
            ModelDescriptorSource value = Objects.requireNonNull(source, "source must not be null");
            String sourceId = requireIdentifier(value.sourceId(), "sourceId");
            if (identities.putIfAbsent(sourceId, Boolean.TRUE) != null) {
                throw new IllegalArgumentException("Duplicate model descriptor source ID: " + sourceId);
            }
            registered.add(new RegisteredSource(sourceId, value));
            sourceStatuses.put(sourceId, new MutableSourceStatus());
        }
        registered.sort(Comparator.comparing(RegisteredSource::sourceId));
        this.sources = List.copyOf(registered);
        this.current = new AtomicReference<>(
                ModelCatalogSnapshot.of(0, clock.instant(), List.of()));
    }

    /** Returns the currently published immutable snapshot without blocking. */
    @Override
    public ModelCatalogSnapshot snapshot() {
        return current.get();
    }

    /**
     * Refreshes all configured sources concurrently.
     *
     * <p>Concurrent callers share the same in-flight refresh. Source exceptions,
     * null stages/results, source-ID mismatches and timeouts are isolated to
     * that source. A cross-source duplicate identity rejects the complete
     * refresh transaction and leaves both the last-known-good batches and
     * published snapshot unchanged.</p>
     */
    public synchronized CompletionStage<RefreshReport> refresh() {
        if (inFlight != null && !inFlight.isDone()) {
            return inFlight;
        }

        List<CompletableFuture<SourceResult>> refreshes = sources.stream()
                .map(this::refreshOne)
                .toList();
        CompletableFuture<Void> all = CompletableFuture.allOf(
                refreshes.toArray(CompletableFuture[]::new));

        long startedNanos = System.nanoTime();
        CompletableFuture<RefreshReport> operation = all.thenApply(ignored -> {
            RefreshReport report = commit(refreshes.stream().map(CompletableFuture::join).toList());
            publishObservation(report, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos));
            return report;
        });
        inFlight = operation;
        operation.whenComplete((report, failure) -> {
            synchronized (ModelCatalogManager.this) {
                if (inFlight == operation) {
                    inFlight = null;
                }
            }
        });
        return operation;
    }

    /** Immutable diagnostic view of the most recent outcome for every source. */
    public synchronized Map<String, SourceStatus> sourceStatuses() {
        Map<String, SourceStatus> result = new LinkedHashMap<>();
        sourceStatuses.forEach((id, status) -> result.put(id, status.snapshot(lastKnownGood.containsKey(id))));
        return Map.copyOf(result);
    }

    private CompletableFuture<SourceResult> refreshOne(RegisteredSource registered) {
        CompletableFuture<ModelDescriptorBatch> response = new CompletableFuture<>();
        try {
            CompletionStage<ModelDescriptorBatch> stage = registered.source().describeModels();
            if (stage == null) {
                response.completeExceptionally(new IllegalStateException("source returned null stage"));
            } else {
                stage.whenComplete((batch, failure) -> {
                    if (failure != null) {
                        response.completeExceptionally(failure);
                    } else if (batch == null) {
                        response.completeExceptionally(new IllegalStateException("source returned null batch"));
                    } else if (!registered.sourceId().equals(batch.sourceId())) {
                        response.completeExceptionally(new IllegalArgumentException("source ID mismatch"));
                    } else {
                        response.complete(batch);
                    }
                });
            }
        } catch (Exception failure) {
            response.completeExceptionally(failure);
        }

        return response.orTimeout(sourceTimeout.toMillis(), TimeUnit.MILLISECONDS)
                .handle((batch, failure) -> failure == null
                        ? SourceResult.success(registered.sourceId(), batch)
                        : SourceResult.failure(registered.sourceId(), failureType(failure)));
    }

    private void publishObservation(RefreshReport report, long durationMillis) {
        if (observabilityPublisherInstances == null || observabilityPublisherInstances.isUnsatisfied()) {
            return;
        }
        try {
            ObservabilityPublisher publisher = observabilityPublisherInstances.get();
            if (publisher == null || !publisher.enabled()) {
                return;
            }
            long healthySources = report.sources().values().stream()
                    .filter(status -> status.hasLastKnownGood() && status.lastFailureAt() == null)
                    .count();
            long failedSources = report.sources().values().stream()
                    .filter(status -> status.lastFailureAt() != null)
                    .count();
            long lastKnownGoodSources = report.sources().values().stream()
                    .filter(SourceStatus::hasLastKnownGood)
                    .count();
            Map<String, Object> attributes = Map.of(
                    "generation", report.generation(),
                    "published", report.published(),
                    "sourceCount", report.sources().size(),
                    "healthySourceCount", healthySources,
                    "failedSourceCount", failedSources,
                    "lastKnownGoodSourceCount", lastKnownGoodSources,
                    "catalogRejected", report.catalogFailure() != null,
                    "durationMillis", Math.max(0, durationMillis));
            publisher.publish(new ObservationEvent(
                    null,
                    "model-catalog",
                    "catalog-generation-" + report.generation(),
                    "MODEL_CATALOG_REFRESH",
                    clock.instant(),
                    attributes));
        } catch (RuntimeException ignored) {
            // Catalog refresh is authoritative; observability must never break publication.
        }
    }

    private synchronized RefreshReport commit(List<SourceResult> results) {
        Instant now = clock.instant();
        Map<String, ModelDescriptorBatch> candidate = new LinkedHashMap<>(lastKnownGood);
        List<SourceResult> successful = new ArrayList<>();

        for (SourceResult result : results) {
            MutableSourceStatus status = sourceStatuses.get(result.sourceId());
            if (result.batch() != null) {
                candidate.put(result.sourceId(), result.batch());
                successful.add(result);
            } else {
                status.lastFailureAt = now;
                status.lastFailureType = result.failureType();
            }
        }

        boolean published = false;
        String catalogFailure = null;
        if (!successful.isEmpty()) {
            try {
                List<ModelDescriptor> descriptors = candidate.entrySet().stream()
                        .sorted(Map.Entry.comparingByKey())
                        .flatMap(entry -> entry.getValue().descriptors().stream())
                        .toList();
                ModelCatalogSnapshot next = ModelCatalogSnapshot.of(
                        current.get().generation() + 1, now, descriptors);

                // Commit source batches only after the combined snapshot validates.
                for (SourceResult result : successful) {
                    lastKnownGood.put(result.sourceId(), result.batch());
                    MutableSourceStatus status = sourceStatuses.get(result.sourceId());
                    status.lastSuccessfulAt = now;
                    status.lastFailureAt = null;
                    status.lastFailureType = null;
                }
                current.set(next);
                published = true;
            } catch (IllegalArgumentException invalidCatalog) {
                catalogFailure = "Catalog validation rejected this refresh transaction";
                for (SourceResult result : successful) {
                    MutableSourceStatus status = sourceStatuses.get(result.sourceId());
                    status.lastFailureAt = now;
                    status.lastFailureType = "CatalogConflict";
                }
            }
        }

        Map<String, SourceStatus> statuses = new LinkedHashMap<>();
        sourceStatuses.forEach((id, status) ->
                statuses.put(id, status.snapshot(lastKnownGood.containsKey(id))));

        return new RefreshReport(
                current.get().generation(),
                published,
                catalogFailure,
                statuses);
    }

    private static Duration requirePositive(Duration value, String field) {
        Objects.requireNonNull(value, field + " is required");
        if (value.isZero() || value.isNegative() || value.toMillis() < 1) {
            throw new IllegalArgumentException(field + " must be at least one millisecond");
        }
        return value;
    }

    private static String requireIdentifier(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value.trim();
    }

    private static String failureType(Throwable failure) {
        Throwable cause = failure;
        while ((cause instanceof CompletionException || cause.getCause() != null)
                && cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause instanceof TimeoutException ? "TimeoutException" : cause.getClass().getSimpleName();
    }

    private record RegisteredSource(String sourceId, ModelDescriptorSource source) {}

    private record SourceResult(String sourceId, ModelDescriptorBatch batch, String failureType) {
        static SourceResult success(String sourceId, ModelDescriptorBatch batch) {
            return new SourceResult(sourceId, batch, null);
        }

        static SourceResult failure(String sourceId, String failureType) {
            return new SourceResult(sourceId, null, failureType);
        }
    }

    private static final class MutableSourceStatus {
        private Instant lastSuccessfulAt;
        private Instant lastFailureAt;
        private String lastFailureType;

        SourceStatus snapshot(boolean hasLastKnownGood) {
            return new SourceStatus(lastSuccessfulAt, lastFailureAt, lastFailureType, hasLastKnownGood);
        }
    }

    /** Per-source operational state; failure details intentionally omit exception messages. */
    public record SourceStatus(
            Instant lastSuccessfulAt,
            Instant lastFailureAt,
            String lastFailureType,
            boolean hasLastKnownGood) {}

    /** Result of one refresh transaction. */
    public record RefreshReport(
            long generation,
            boolean published,
            String catalogFailure,
            Map<String, SourceStatus> sources) {
        public RefreshReport {
            sources = Map.copyOf(Objects.requireNonNull(sources, "sources are required"));
        }
    }
}
