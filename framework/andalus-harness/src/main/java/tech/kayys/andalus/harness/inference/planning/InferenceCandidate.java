package tech.kayys.andalus.harness.inference.planning;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Model candidate evaluated during inference planning.
 *
 * <p>The legacy constructor remains source-compatible. Catalog-derived candidates
 * should use {@link #described} so absent metadata remains explicitly unknown.</p>
 */
public record InferenceCandidate(
        String candidateId,
        String modelId,
        String providerId,
        boolean local,
        Set<String> capabilities,
        InferenceCandidateLimits limits,
        InferenceCandidateTelemetry telemetry,
        Map<String, Object> metadata,
        Optional<InferenceCandidateMetadata> declaredMetadata
) {
    public InferenceCandidate(
            String candidateId,
            String modelId,
            String providerId,
            boolean local,
            Set<String> capabilities,
            InferenceCandidateLimits limits,
            InferenceCandidateTelemetry telemetry,
            Map<String, Object> metadata
    ) {
        this(candidateId, modelId, providerId, local, capabilities, limits, telemetry, metadata, Optional.empty());
    }

    public InferenceCandidate {
        if (candidateId == null || candidateId.isBlank()) {
            throw new IllegalArgumentException("candidateId is required");
        }
        Objects.requireNonNull(modelId, "modelId is required");
        Objects.requireNonNull(providerId, "providerId is required");
        capabilities = capabilities == null ? Set.of() : Set.copyOf(capabilities);
        limits = limits == null ? InferenceCandidateLimits.standard(8192, 2048) : limits;
        telemetry = telemetry == null ? InferenceCandidateTelemetry.empty() : telemetry;
        metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
        declaredMetadata = declaredMetadata == null ? Optional.empty() : declaredMetadata;
    }

    /**
     * Builds a collision-free, stable candidate identity from the exact
     * provider/model tuple. Length-prefixing avoids delimiter ambiguity.
     */
    public static String candidateIdFor(String providerId, String modelId) {
        Objects.requireNonNull(providerId, "providerId is required");
        Objects.requireNonNull(modelId, "modelId is required");
        return providerId.length() + ":" + providerId + modelId.length() + ":" + modelId;
    }

    /**
     * Creates a candidate from explicit provider/model declarations. The legacy
     * fields retain compatibility defaults, but planner feasibility must use
     * {@code declaredMetadata()} whenever it is present.
     */
    public static InferenceCandidate described(
            String modelId,
            String providerId,
            Set<String> capabilities,
            InferenceCandidateMetadata declaredMetadata
    ) {
        Objects.requireNonNull(declaredMetadata, "declaredMetadata is required");
        return new InferenceCandidate(
                candidateIdFor(providerId, modelId),
                modelId,
                providerId,
                declaredMetadata.local().orElse(false),
                capabilities,
                InferenceCandidateLimits.standard(8192, 2048),
                InferenceCandidateTelemetry.empty(),
                Map.of(),
                Optional.of(declaredMetadata)
        );
    }

    public static InferenceCandidate local(String modelId, String providerId, Set<String> capabilities) {
        return new InferenceCandidate(
                candidateIdFor(providerId, modelId), modelId, providerId, true, capabilities,
                InferenceCandidateLimits.standard(8192, 2048), InferenceCandidateTelemetry.empty(), Map.of());
    }

    public static InferenceCandidate cloud(String modelId, String providerId, Set<String> capabilities) {
        return new InferenceCandidate(
                candidateIdFor(providerId, modelId), modelId, providerId, false, capabilities,
                InferenceCandidateLimits.standard(16384, 4096), InferenceCandidateTelemetry.empty(), Map.of());
    }
}
