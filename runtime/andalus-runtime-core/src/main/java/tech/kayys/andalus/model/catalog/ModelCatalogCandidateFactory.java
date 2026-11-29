package tech.kayys.andalus.model.catalog;

import tech.kayys.andalus.harness.inference.planning.InferenceCandidate;
import tech.kayys.andalus.harness.inference.planning.InferenceCandidateLimits;
import tech.kayys.andalus.harness.inference.planning.InferenceCandidateMetadata;
import tech.kayys.andalus.harness.inference.planning.InferenceCandidateTelemetry;
import tech.kayys.andalus.inference.catalog.ModelCatalogSnapshot;
import tech.kayys.andalus.inference.catalog.ModelDescriptor;
import tech.kayys.andalus.inference.catalog.ModelLimits;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.time.Instant;

/**
 * Projects immutable catalog declarations into the Framework's inference
 * planner candidates without inventing model capabilities or operational facts.
 *
 * <p>The resulting candidates are planning inputs only. A descriptor does not
 * prove that a provider is registered, healthy, authorized, or currently able
 * to invoke the model. The dispatch boundary must independently validate the
 * exact provider/model pair against the active invocation provider.</p>
 */
public final class ModelCatalogCandidateFactory {

    private ModelCatalogCandidateFactory() {
    }

    /**
     * Creates stable planner candidates from one immutable catalog generation.
     * Candidates preserve the catalog's exact provider/model identity.
     */
    public static List<InferenceCandidate> fromSnapshot(ModelCatalogSnapshot snapshot) {
        return fromSnapshot(snapshot, Instant.now());
    }

    /**
     * Creates candidates using an explicit evaluation time. Descriptors whose
     * provenance has expired at or before {@code evaluatedAt} are excluded;
     * an expired declaration must not continue satisfying planner constraints.
     */
    public static List<InferenceCandidate> fromSnapshot(
            ModelCatalogSnapshot snapshot, Instant evaluatedAt) {
        Objects.requireNonNull(snapshot, "snapshot is required");
        return fromDescriptors(snapshot.models(), evaluatedAt);
    }

    /**
     * Creates candidates from descriptors, ordered by provider then model ID.
     * This overload is useful for focused tests and non-CDI composition.
     */
    public static List<InferenceCandidate> fromDescriptors(List<ModelDescriptor> descriptors) {
        return fromDescriptors(descriptors, Instant.now());
    }

    /**
     * Projects only declarations whose provenance is still valid at the
     * supplied instant. Non-expiring declarations remain eligible.
     */
    public static List<InferenceCandidate> fromDescriptors(
            List<ModelDescriptor> descriptors, Instant evaluatedAt) {
        Objects.requireNonNull(descriptors, "descriptors are required");
        Objects.requireNonNull(evaluatedAt, "evaluatedAt is required");
        List<ModelDescriptor> ordered = new ArrayList<>(descriptors);
        if (ordered.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("descriptors must not contain null values");
        }
        ordered.sort(java.util.Comparator.comparing(ModelDescriptor::providerId)
                .thenComparing(ModelDescriptor::modelId));
        return ordered.stream()
                .filter(descriptor -> descriptor.provenance().expiresAt()
                        .map(expiry -> expiry.isAfter(evaluatedAt))
                        .orElse(true))
                .map(ModelCatalogCandidateFactory::toCandidate)
                .toList();
    }

    private static InferenceCandidate toCandidate(ModelDescriptor descriptor) {
        Optional<Boolean> local = descriptor.deploymentLocation()
                .map(location -> location == ModelDescriptor.DeploymentLocation.LOCAL);
        Optional<ModelLimits> limits = descriptor.limits();

        InferenceCandidateMetadata declared = new InferenceCandidateMetadata(
                local,
                limits.map(value -> (long) value.contextTokens()),
                limits.map(value -> (long) value.outputTokens()),
                descriptor.streamingSupported(),
                descriptor.structuredOutputSupported());

        Map<String, Object> provenance = new LinkedHashMap<>();
        provenance.put("catalog.provenance.source", descriptor.provenance().source().name());
        provenance.put("catalog.provenance.observedAt", descriptor.provenance().observedAt().toString());
        descriptor.provenance().expiresAt()
                .ifPresent(value -> provenance.put("catalog.provenance.expiresAt", value.toString()));
        descriptor.provenance().reference()
                .ifPresent(value -> provenance.put("catalog.provenance.reference", value));

        // Compatibility limits are intentionally not authoritative for a
        // catalog-derived candidate. The planner consults declaredMetadata()
        // whenever present, including when individual values are unknown.
        InferenceCandidateLimits compatibilityLimits =
                InferenceCandidateLimits.standard(8192, 2048);

        return new InferenceCandidate(
                InferenceCandidate.candidateIdFor(descriptor.providerId(), descriptor.modelId()),
                descriptor.modelId(),
                descriptor.providerId(),
                local.orElse(false),
                descriptor.capabilities(),
                compatibilityLimits,
                InferenceCandidateTelemetry.empty(),
                Map.copyOf(provenance),
                Optional.of(declared));
    }
}
