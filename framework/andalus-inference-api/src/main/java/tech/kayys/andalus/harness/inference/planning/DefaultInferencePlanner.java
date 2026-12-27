package tech.kayys.andalus.harness.inference.planning;

import tech.kayys.andalus.harness.inference.InferencePlan;
import tech.kayys.andalus.harness.inference.InferenceRequirement;
import tech.kayys.andalus.harness.inference.OutputFormat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import tech.kayys.andalus.harness.inference.health.ProviderHealthPolicy;
import tech.kayys.andalus.harness.inference.health.ProviderHealthSnapshot;
import tech.kayys.andalus.harness.inference.health.ProviderHealthState;

/**
 * Default implementation of {@link InferencePlanner}.
 *
 * <p>Enforces two-stage planning:
 * <ol>
 *   <li><b>Stage A (Feasibility):</b> Filters candidates against mandatory requirements
 *       (capabilities, structured output, context limits, deployment mode, latency constraints).</li>
 *   <li><b>Stage B (Optimization):</b> For DIRECT, honors the requested model/provider;
 *       for ADAPTIVE, ranks feasible candidates by latency, cost, and stable tie-breaking.</li>
 * </ol>
 * </p>
 */
public class DefaultInferencePlanner implements InferencePlanner {

    private final ConcurrentHashMap<String, InferenceCandidate> candidates = new ConcurrentHashMap<>();
    private final PlanningStrategy defaultStrategy;
    private final DeploymentMode deploymentMode;
    private final Supplier<ProviderHealthSnapshot> healthSnapshotSupplier;
    private final ProviderHealthPolicy healthPolicy;

    public DefaultInferencePlanner(
            Collection<InferenceCandidate> initialCandidates,
            PlanningStrategy defaultStrategy,
            DeploymentMode deploymentMode
    ) {
        this(initialCandidates, defaultStrategy, deploymentMode, null, ProviderHealthPolicy.DISABLED);
    }

    /**
     * Creates a planner with optional provider-health-aware candidate eligibility.
     * One immutable health snapshot is captured per planning operation.
     */
    public DefaultInferencePlanner(
            Collection<InferenceCandidate> initialCandidates,
            PlanningStrategy defaultStrategy,
            DeploymentMode deploymentMode,
            Supplier<ProviderHealthSnapshot> healthSnapshotSupplier,
            ProviderHealthPolicy healthPolicy
    ) {
        this.defaultStrategy = defaultStrategy != null ? defaultStrategy : PlanningStrategy.DIRECT;
        this.deploymentMode = deploymentMode != null ? deploymentMode : DeploymentMode.HYBRID;
        this.healthSnapshotSupplier = healthSnapshotSupplier == null
                ? ProviderHealthSnapshot::empty : healthSnapshotSupplier;
        this.healthPolicy = healthPolicy == null ? ProviderHealthPolicy.DISABLED : healthPolicy;
        if (initialCandidates != null) {
            for (InferenceCandidate c : initialCandidates) {
                registerCandidate(c);
            }
        }
    }

    public DefaultInferencePlanner(PlanningStrategy strategy) {
        this(List.of(), strategy, DeploymentMode.HYBRID);
    }

    public DefaultInferencePlanner() {
        this(List.of(), PlanningStrategy.DIRECT, DeploymentMode.HYBRID);
    }

    public synchronized void registerCandidate(InferenceCandidate candidate) {
        if (candidate != null) {
            candidates.put(candidate.candidateId(), candidate);
        }
    }

    /**
     * Atomically replaces the complete candidate population.
     *
     * <p>Runtime catalog integrations should use this operation after a new
     * immutable catalog snapshot is published. Planning observes either the
     * previous or the next complete population, never a partially refreshed
     * mixture. Duplicate candidate identities are rejected.</p>
     *
     * @param replacement complete candidate population; must not be null
     */
    public synchronized void replaceCandidates(Collection<InferenceCandidate> replacement) {
        Objects.requireNonNull(replacement, "replacement is required");
        Map<String, InferenceCandidate> next = new java.util.TreeMap<>();
        for (InferenceCandidate candidate : replacement) {
            Objects.requireNonNull(candidate, "replacement must not contain null candidates");
            InferenceCandidate previous = next.putIfAbsent(candidate.candidateId(), candidate);
            if (previous != null) {
                throw new IllegalArgumentException(
                        "Duplicate inference candidate ID: " + candidate.candidateId());
            }
        }
        candidates.clear();
        candidates.putAll(next);
    }

    /** Returns a stable immutable view of the currently registered candidates. */
    public synchronized List<InferenceCandidate> candidates() {
        return candidates.values().stream()
                .sorted(Comparator.comparing(InferenceCandidate::candidateId))
                .toList();
    }

    @Override
    public CompletionStage<InferencePlanningResult> plan(InferenceRequirement requirement) {
        if (requirement == null) {
            return CompletableFuture.completedFuture(
                    InferencePlanningResult.failed(
                            InferencePlanningStatus.FAILED,
                            "InferenceRequirement cannot be null",
                            List.of()
                    )
            );
        }

        List<InferenceCandidate> allCandidates = candidates();
        List<InferenceCandidate> feasibleCandidates = new ArrayList<>();
        List<InferenceCandidateExclusion> exclusions = new ArrayList<>();
        ProviderHealthSnapshot healthSnapshot = currentHealthSnapshot();
        Instant healthEvaluatedAt = Instant.now();

        // Stage A: Hard Feasibility Evaluation
        for (InferenceCandidate candidate : allCandidates) {
            Optional<InferenceCandidateExclusion> exclusion = evaluateFeasibility(candidate, requirement, healthSnapshot, healthEvaluatedAt);
            if (exclusion.isPresent()) {
                exclusions.add(exclusion.get());
            } else {
                feasibleCandidates.add(candidate);
            }
        }

        PlanningStrategy strategy = resolveStrategy(requirement);

        if (strategy == PlanningStrategy.DIRECT) {
            return CompletableFuture.completedFuture(planDirect(requirement, feasibleCandidates, allCandidates, exclusions));
        } else {
            return CompletableFuture.completedFuture(planAdaptive(requirement, feasibleCandidates, exclusions, healthSnapshot, healthEvaluatedAt));
        }
    }

    private ProviderHealthSnapshot currentHealthSnapshot() {
        if (healthPolicy == ProviderHealthPolicy.DISABLED) {
            return ProviderHealthSnapshot.empty();
        }
        try {
            ProviderHealthSnapshot snapshot = healthSnapshotSupplier.get();
            return snapshot == null ? ProviderHealthSnapshot.empty() : snapshot;
        } catch (RuntimeException failure) {
            return ProviderHealthSnapshot.empty();
        }
    }

    private Optional<InferenceCandidateExclusion> evaluateFeasibility(
            InferenceCandidate candidate,
            InferenceRequirement requirement,
            ProviderHealthSnapshot healthSnapshot,
            Instant healthEvaluatedAt
    ) {
        if (healthPolicy != ProviderHealthPolicy.DISABLED) {
            ProviderHealthState state = healthSnapshot.stateAt(candidate.providerId(), healthEvaluatedAt);
            if (!healthPolicy.permits(state)) {
                String reason = switch (state) {
                    case UNAVAILABLE -> "PROVIDER_HEALTH_UNAVAILABLE";
                    case DEGRADED -> "PROVIDER_HEALTH_DEGRADED";
                    case HEALTHY -> "PROVIDER_HEALTH_POLICY_REJECTED";
                    case UNKNOWN -> "PROVIDER_HEALTH_UNKNOWN";
                };
                return Optional.of(InferenceCandidateExclusion.of(
                        candidate.candidateId(), reason,
                        "Provider health state " + state + " is not eligible under " + healthPolicy));
            }
        }

        // Catalog declarations preserve unknown values; legacy candidates retain their
        // historical explicit local/limits fields.
        Optional<InferenceCandidateMetadata> declared = candidate.declaredMetadata();

        // 1. Deployment mode check
        if (deploymentMode != DeploymentMode.HYBRID) {
            Optional<Boolean> locality = declared.isPresent()
                    ? declared.get().local()
                    : Optional.of(candidate.local());
            if (locality.isEmpty()) {
                return Optional.of(InferenceCandidateExclusion.of(
                        candidate.candidateId(), "UNKNOWN_DEPLOYMENT_LOCATION",
                        "Deployment location is unknown and cannot satisfy a deployment-mode constraint"));
            }
            boolean local = locality.get();
            if (deploymentMode == DeploymentMode.LOCAL_ONLY && !local) {
                return Optional.of(InferenceCandidateExclusion.of(
                        candidate.candidateId(), "DEPLOYMENT_RESTRICTION",
                        "Deployment mode is LOCAL_ONLY, but candidate is remote"));
            }
            if (deploymentMode == DeploymentMode.CLOUD_ONLY && local) {
                return Optional.of(InferenceCandidateExclusion.of(
                        candidate.candidateId(), "DEPLOYMENT_RESTRICTION",
                        "Deployment mode is CLOUD_ONLY, but candidate is local"));
            }
        }

        // 2. Capability matching check
        for (String reqCap : requirement.capabilities()) {
            if (!candidate.capabilities().contains(reqCap) && !candidate.capabilities().contains("*")) {
                return Optional.of(InferenceCandidateExclusion.of(
                        candidate.candidateId(),
                        "CAPABILITY_MISMATCH",
                        "Candidate does not support required capability: " + reqCap
                ));
            }
        }

        // 3. Structured output / streaming checks
        OutputFormat format = requirement.output().format();
        Optional<Boolean> structured = declared.isPresent()
                ? declared.get().supportsStructuredOutput()
                : Optional.of(candidate.limits().supportsStructuredOutput());
        if (format == OutputFormat.JSON || format == OutputFormat.STRUCTURED) {
            if (structured.isEmpty()) {
                return Optional.of(InferenceCandidateExclusion.of(
                        candidate.candidateId(), "UNKNOWN_STRUCTURED_OUTPUT_SUPPORT",
                        "Structured-output support is unknown"));
            }
            if (!structured.get()) {
                return Optional.of(InferenceCandidateExclusion.of(
                        candidate.candidateId(), "UNSUPPORTED_OUTPUT_FORMAT",
                        "Candidate does not support structured/JSON output format"));
            }
        }
        if (requirement.output().streaming()) {
            Optional<Boolean> streaming = declared.isPresent()
                    ? declared.get().supportsStreaming()
                    : Optional.of(candidate.limits().supportsStreaming());
            if (streaming.isEmpty()) {
                return Optional.of(InferenceCandidateExclusion.of(
                        candidate.candidateId(), "UNKNOWN_STREAMING_SUPPORT",
                        "Streaming support is unknown"));
            }
            if (!streaming.get()) {
                return Optional.of(InferenceCandidateExclusion.of(
                        candidate.candidateId(), "UNSUPPORTED_STREAMING",
                        "Candidate does not support streaming"));
            }
        }

        // 4. Context token limit check
        if (requirement.input().estimatedTokens().isPresent()) {
            int estimated = requirement.input().estimatedTokens().get();
            Optional<Long> maxContext = declared.isPresent()
                    ? declared.get().maxContextTokens()
                    : Optional.of(candidate.limits().maxContextTokens());
            if (maxContext.isEmpty()) {
                return Optional.of(InferenceCandidateExclusion.of(
                        candidate.candidateId(), "UNKNOWN_CONTEXT_LIMIT",
                        "Context limit is unknown and cannot validate the estimated input size"));
            }
            if (estimated > maxContext.get()) {
                return Optional.of(InferenceCandidateExclusion.of(
                        candidate.candidateId(), "CONTEXT_LIMIT_EXCEEDED",
                        "Estimated input tokens (" + estimated + ") exceed candidate max context (" + maxContext.get() + ")"));
            }
        }

        // 5. Latency constraint check
        long maxLatency = requirement.constraints().maxLatencyMillis();
        if (maxLatency > 0 && candidate.telemetry().observedLatencyMillis().isPresent()) {
            long observed = candidate.telemetry().observedLatencyMillis().get();
            if (observed > maxLatency) {
                return Optional.of(InferenceCandidateExclusion.of(
                        candidate.candidateId(),
                        "LATENCY_BUDGET_EXCEEDED",
                        "Observed latency (" + observed + "ms) exceeds maximum latency (" + maxLatency + "ms)"
                ));
            }
        }

        return Optional.empty();
    }

    private InferencePlanningResult planDirect(
            InferenceRequirement requirement,
            List<InferenceCandidate> feasible,
            List<InferenceCandidate> all,
            List<InferenceCandidateExclusion> exclusions
    ) {
        Optional<String> requestedModel = requirement.requestedModel();
        Optional<String> requestedProvider = requirement.requestedProvider();

        // Resolve the caller's explicit identity as an exact model/provider pair.
        // A provider-only request is also a hard constraint, never a preference.
        List<InferenceCandidate> requestedCandidates = all.stream()
                .filter(candidate -> requestedModel
                        .map(modelId -> candidate.modelId().equals(modelId))
                        .orElse(true))
                .filter(candidate -> requestedProvider
                        .map(providerId -> candidate.providerId().equals(providerId))
                        .orElse(true))
                .sorted(Comparator.comparing(InferenceCandidate::candidateId))
                .toList();

        if (requestedModel.isPresent() && requestedCandidates.isEmpty()) {
            String modelId = requestedModel.get();
            boolean modelRegistered = all.stream().anyMatch(candidate -> candidate.modelId().equals(modelId));
            if (!modelRegistered) {
                return InferencePlanningResult.failed(
                        InferencePlanningStatus.MODEL_UNAVAILABLE,
                        "Requested model '" + modelId + "' is not registered",
                        exclusions
                );
            }
            return InferencePlanningResult.failed(
                    InferencePlanningStatus.PROVIDER_UNAVAILABLE,
                    "Requested provider '" + requestedProvider.orElse("") +
                            "' does not advertise model '" + modelId + "'",
                    exclusions
            );
        }

        if (requestedProvider.isPresent() && requestedCandidates.isEmpty()) {
            return InferencePlanningResult.failed(
                    InferencePlanningStatus.PROVIDER_UNAVAILABLE,
                    "Requested provider '" + requestedProvider.get() + "' has no registered inference candidates",
                    exclusions
            );
        }

        if (requestedModel.isPresent() && requestedProvider.isEmpty()) {
            long matchingProviders = requestedCandidates.stream()
                    .map(InferenceCandidate::providerId)
                    .distinct()
                    .count();
            if (matchingProviders > 1) {
                return InferencePlanningResult.failed(
                        InferencePlanningStatus.PROVIDER_UNAVAILABLE,
                        "Model '" + requestedModel.get()
                                + "' is advertised by multiple providers; specify an explicit provider ID",
                        exclusions
                );
            }
        }

        if (requestedModel.isPresent() || requestedProvider.isPresent()) {
            Optional<InferenceCandidate> match = feasible.stream()
                    .filter(candidate -> requestedModel
                            .map(modelId -> candidate.modelId().equals(modelId))
                            .orElse(true))
                    .filter(candidate -> requestedProvider
                            .map(providerId -> candidate.providerId().equals(providerId))
                            .orElse(true))
                    .min(Comparator.comparing(InferenceCandidate::candidateId));

            if (match.isPresent()) {
                InferenceCandidate chosen = match.get();
                InferencePlan plan = createPlan(
                        chosen,
                        requirement,
                        "DIRECT",
                        "Exact requested model/provider constraints honored"
                );
                return InferencePlanningResult.planned(plan, exclusions);
            }

            boolean healthBlocked = requestedCandidates.stream().anyMatch(candidate ->
                    exclusions.stream().anyMatch(exclusion ->
                            exclusion.candidateId().equals(candidate.candidateId())
                                    && exclusion.reason().startsWith("PROVIDER_HEALTH_")));
            if (healthBlocked) {
                return InferencePlanningResult.failed(
                        InferencePlanningStatus.PROVIDER_UNAVAILABLE,
                        "Requested provider/model target is not eligible under the current provider health policy",
                        exclusions
                );
            }
            return InferencePlanningResult.failed(
                    InferencePlanningStatus.CONSTRAINT_CONFLICT,
                    "Requested model/provider target is registered but infeasible under the supplied constraints",
                    exclusions
            );
        }

        if (feasible.isEmpty()) {
            return buildNoFeasibleResult(requirement, exclusions);
        }

        // ConcurrentHashMap iteration order is not a selection policy. Use a
        // stable candidate identity so DIRECT mode is deterministic across runs.
        InferenceCandidate first = feasible.stream()
                .min(Comparator.comparing(InferenceCandidate::candidateId))
                .orElseThrow();
        InferencePlan plan = createPlan(
                first,
                requirement,
                "DIRECT",
                "Selected first feasible candidate by stable candidate identity"
        );
        return InferencePlanningResult.planned(plan, exclusions);
    }

    private InferencePlanningResult planAdaptive(
            InferenceRequirement requirement,
            List<InferenceCandidate> feasible,
            List<InferenceCandidateExclusion> exclusions,
            ProviderHealthSnapshot healthSnapshot,
            Instant healthEvaluatedAt
    ) {
        if (feasible.isEmpty()) {
            return buildNoFeasibleResult(requirement, exclusions);
        }

        // Prefer healthy providers over degraded providers before optimizing latency/cost.
        // DISABLED keeps the previous ordering because no health snapshot participates.
        feasible.sort(Comparator
                .comparingInt((InferenceCandidate candidate) -> healthPolicy == ProviderHealthPolicy.DISABLED
                        ? 0
                        : healthSnapshot.stateAt(candidate.providerId(), healthEvaluatedAt) == ProviderHealthState.HEALTHY
                                ? 0 : 1)
                .thenComparingLong(candidate -> candidate.telemetry().observedLatencyMillis().orElse(Long.MAX_VALUE))
                .thenComparingLong(candidate -> candidate.telemetry().estimatedCostPer1kTokensMicros().orElse(Long.MAX_VALUE))
                .thenComparing(InferenceCandidate::candidateId)
        );

        InferenceCandidate best = feasible.get(0);
        String rationale = "Selected optimal candidate by multi-criteria ranking (latency/cost/stability)";
        InferencePlan plan = createPlan(best, requirement, "ADAPTIVE", rationale);
        return InferencePlanningResult.planned(plan, exclusions);
    }

    private InferencePlan createPlan(
            InferenceCandidate candidate,
            InferenceRequirement requirement,
            String strategy,
            String rationale
    ) {
        Map<String, Object> planMetadata = new HashMap<>();
        planMetadata.put("candidateId", candidate.candidateId());
        planMetadata.put("selectionRationale", rationale);
        Optional<Boolean> locality = candidate.declaredMetadata().isPresent()
                ? candidate.declaredMetadata().get().local()
                : Optional.of(candidate.local());
        locality.ifPresent(value -> planMetadata.put("local", value));

        return new InferencePlan(
                UUID.randomUUID().toString(),
                "",
                candidate.modelId(),
                Optional.of(candidate.providerId()),
                candidate.capabilities(),
                requirement.constraints(),
                strategy,
                Map.copyOf(planMetadata)
        );
    }

    private InferencePlanningResult buildNoFeasibleResult(
            InferenceRequirement requirement,
            List<InferenceCandidateExclusion> exclusions
    ) {
        boolean capabilityIssue = exclusions.stream().anyMatch(e -> "CAPABILITY_MISMATCH".equals(e.reason()));
        if (capabilityIssue && !requirement.capabilities().isEmpty()) {
            return InferencePlanningResult.failed(
                    InferencePlanningStatus.CAPABILITY_UNAVAILABLE,
                    "No candidate possesses all required capabilities: " + requirement.capabilities(),
                    exclusions
            );
        }
        return InferencePlanningResult.noFeasibleCandidate(exclusions);
    }

    private PlanningStrategy resolveStrategy(InferenceRequirement requirement) {
        Object strategyAttr = requirement.attributes().get("strategy");
        if (strategyAttr instanceof String str) {
            try {
                return PlanningStrategy.valueOf(str.toUpperCase());
            } catch (IllegalArgumentException ignored) {}
        }
        return defaultStrategy;
    }
}
