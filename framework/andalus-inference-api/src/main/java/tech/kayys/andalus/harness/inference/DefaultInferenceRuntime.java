package tech.kayys.andalus.harness.inference;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import tech.kayys.andalus.harness.inference.health.ProviderHealthPolicy;
import tech.kayys.andalus.harness.inference.health.ProviderHealthSnapshot;
import tech.kayys.andalus.harness.inference.health.ProviderHealthState;

/**
 * Default implementation of {@link InferenceRuntime}.
 *
 * <p>Resolves the appropriate {@link InferenceProviderAdapter} based on the plan's requested
 * provider and model ID, enforces latency boundaries, and standardizes failure results.</p>
 */
public class DefaultInferenceRuntime implements InferenceRuntime {

    private static final Logger LOG = Logger.getLogger(DefaultInferenceRuntime.class.getName());

    private final ConcurrentHashMap<String, InferenceProviderAdapter> providers = new ConcurrentHashMap<>();
    private final Supplier<ProviderHealthSnapshot> healthSnapshotSupplier;
    private final ProviderHealthPolicy healthPolicy;

    public DefaultInferenceRuntime() {
        this(null, null, ProviderHealthPolicy.DISABLED);
    }

    public DefaultInferenceRuntime(Collection<InferenceProviderAdapter> initialProviders) {
        this(initialProviders, null, ProviderHealthPolicy.DISABLED);
    }

    /**
     * Creates a runtime with optional health enforcement. The supplier is evaluated
     * for each request so hosts can atomically publish fresh immutable snapshots.
     * A null/failed supplier is treated as UNKNOWN under enforcing policies.
     */
    public DefaultInferenceRuntime(
            Collection<InferenceProviderAdapter> initialProviders,
            Supplier<ProviderHealthSnapshot> healthSnapshotSupplier,
            ProviderHealthPolicy healthPolicy
    ) {
        this.healthSnapshotSupplier = healthSnapshotSupplier == null
                ? ProviderHealthSnapshot::empty : healthSnapshotSupplier;
        this.healthPolicy = healthPolicy == null ? ProviderHealthPolicy.DISABLED : healthPolicy;
        if (initialProviders != null) {
            for (InferenceProviderAdapter p : initialProviders) {
                registerProvider(p);
            }
        }
    }

    public void registerProvider(InferenceProviderAdapter provider) {
        if (provider != null) {
            String providerId = provider.providerId();
            if (providerId == null || providerId.isBlank()) {
                throw new IllegalArgumentException("providerId must not be blank");
            }
            InferenceProviderAdapter existing = providers.putIfAbsent(providerId, provider);
            if (existing != null && existing != provider) {
                throw new IllegalArgumentException(
                        "An inference provider is already registered with ID: " + providerId);
            }
        }
    }

    public Optional<InferenceProviderAdapter> findProvider(String providerId) {
        return Optional.ofNullable(providers.get(providerId));
    }

    /**
     * Unregisters a provider from future dispatches. Requests already dispatched to the
     * provider are not cancelled; hosts remain responsible for draining it before shutdown.
     *
     * @param providerId exact provider identifier
     * @return the removed adapter, or empty when the identifier is blank or not registered
     */
    public Optional<InferenceProviderAdapter> unregisterProvider(String providerId) {
        if (providerId == null || providerId.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(providers.remove(providerId));
    }

    /**
     * Removes a provider only when the currently registered adapter is the exact
     * instance supplied by the caller. This prevents stale lifecycle callbacks
     * from unregistering a replacement registered under the same logical ID.
     *
     * @param providerId exact provider identifier
     * @param expectedAdapter adapter instance owned by the caller
     * @return the removed adapter, or empty when the current registration differs
     */
    public Optional<InferenceProviderAdapter> unregisterProvider(
            String providerId, InferenceProviderAdapter expectedAdapter) {
        if (providerId == null || providerId.isBlank() || expectedAdapter == null) {
            return Optional.empty();
        }
        return providers.remove(providerId, expectedAdapter)
                ? Optional.of(expectedAdapter)
                : Optional.empty();
    }

    @Override
    public CompletionStage<InferenceResult> execute(InferenceRequest request) {
        if (request == null || request.plan() == null || request.input() == null) {
            return CompletableFuture.completedFuture(
                    InferenceResult.failed(InferenceStatus.REQUEST_INVALID, "Invalid inference request")
            );
        }

        InferencePlan plan = request.plan();
        Optional<InferenceProviderAdapter> providerOpt = resolveProvider(plan);

        if (providerOpt.isEmpty()) {
            return CompletableFuture.completedFuture(
                    InferenceResult.failed(
                            InferenceStatus.PROVIDER_UNAVAILABLE,
                            providerResolutionFailure(plan)
                    )
            );
        }

        InferenceProviderAdapter provider = providerOpt.get();
        ProviderHealthState healthState = providerHealthState(provider);
        if (!healthPolicy.permits(healthState)) {
            return CompletableFuture.completedFuture(InferenceResult.failed(
                    InferenceStatus.PROVIDER_UNAVAILABLE,
                    "Provider '" + provider.providerId() + "' is not eligible under health policy "
                            + healthPolicy + " (observed state: " + healthState + ")"));
        }
        long maxLatency = plan.constraints().maxLatencyMillis();

        CompletableFuture<InferenceResult> executionFuture;
        try {
            CompletionStage<InferenceResult> execution = provider.execute(request);
            if (execution == null) {
                return CompletableFuture.completedFuture(
                        InferenceResult.failed(InferenceStatus.FAILED, "Provider returned no execution stage"));
            }
            executionFuture = execution.toCompletableFuture();
        } catch (RuntimeException failure) {
            LOG.log(Level.WARNING, "Provider execution could not be started", failure);
            return CompletableFuture.completedFuture(
                    InferenceResult.failed(InferenceStatus.FAILED,
                            "Provider execution could not be started: " + failure.getClass().getSimpleName()));
        }

        if (maxLatency > 0) {
            executionFuture = executionFuture.orTimeout(maxLatency, TimeUnit.MILLISECONDS)
                    .exceptionally(ex -> {
                        if (ex instanceof java.util.concurrent.TimeoutException) {
                            LOG.log(Level.WARNING, "Inference operation timed out after " + maxLatency + "ms");
                            return InferenceResult.failed(InferenceStatus.TIMEOUT, "Inference timed out after " + maxLatency + "ms");
                        }
                        LOG.log(Level.WARNING, "Inference execution error", ex);
                        return InferenceResult.failed(InferenceStatus.FAILED, ex.getMessage());
                    });
        } else {
            executionFuture = executionFuture.exceptionally(ex -> {
                LOG.log(Level.WARNING, "Inference execution error", ex);
                return InferenceResult.failed(InferenceStatus.FAILED, ex.getMessage());
            });
        }

        return executionFuture;
    }

    private ProviderHealthState providerHealthState(InferenceProviderAdapter provider) {
        if (healthPolicy == ProviderHealthPolicy.DISABLED) {
            return ProviderHealthState.HEALTHY;
        }
        ProviderHealthSnapshot snapshot;
        try {
            snapshot = healthSnapshotSupplier.get();
        } catch (RuntimeException failure) {
            LOG.log(Level.WARNING, "Provider health snapshot is unavailable", failure);
            snapshot = null;
        }
        return snapshot == null
                ? ProviderHealthState.UNKNOWN
                : snapshot.stateAt(provider.providerId(), Instant.now());
    }

    private Optional<InferenceProviderAdapter> resolveProvider(InferencePlan plan) {
        if (plan.providerId().isPresent()) {
            InferenceProviderAdapter selected = providers.get(plan.providerId().get());
            return selected != null && selected.supports(plan.modelId())
                    ? Optional.of(selected)
                    : Optional.empty();
        }

        // Never make provider choice depend on ConcurrentHashMap iteration order.
        // An explicit provider ID is required when multiple adapters support the model.
        List<InferenceProviderAdapter> compatible = providers.values().stream()
                .filter(provider -> provider.supports(plan.modelId()))
                .toList();
        return compatible.size() == 1 ? Optional.of(compatible.getFirst()) : Optional.empty();
    }

    private String providerResolutionFailure(InferencePlan plan) {
        if (plan.providerId().isPresent()) {
            return "Provider '" + plan.providerId().get()
                    + "' is unavailable or does not support model: " + plan.modelId();
        }
        long compatibleCount = providers.values().stream()
                .filter(provider -> provider.supports(plan.modelId()))
                .count();
        return compatibleCount > 1
                ? "Multiple providers support model '" + plan.modelId()
                        + "'; specify an explicit provider ID"
                : "No provider available for model: " + plan.modelId();
    }
}
