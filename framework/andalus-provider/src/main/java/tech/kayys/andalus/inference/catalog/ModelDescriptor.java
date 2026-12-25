package tech.kayys.andalus.inference.catalog;

import tech.kayys.andalus.inference.ModelInfo;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * Immutable, typed description of one provider model.
 *
 * <p>Optional values deliberately represent unknown metadata. In particular,
 * an absent limit, locality, or feature flag must not be interpreted as a
 * default, as support, or as lack of support. Capability identifiers are only
 * those explicitly advertised in the source metadata.</p>
 *
 * <p>This descriptor is a metadata snapshot, not an invocation handle or
 * provider registry entry.</p>
 */
public record ModelDescriptor(
        String providerId,
        String modelId,
        Optional<String> displayName,
        Optional<String> revision,
        Set<String> capabilities,
        Optional<ModelLimits> limits,
        Optional<DeploymentLocation> deploymentLocation,
        Optional<Boolean> streamingSupported,
        Optional<Boolean> structuredOutputSupported,
        ModelMetadataProvenance provenance
) {
    public ModelDescriptor {
        providerId = requireIdentifier(providerId, "providerId");
        modelId = requireIdentifier(modelId, "modelId");
        displayName = normalize(displayName, "displayName");
        revision = normalize(revision, "revision");
        capabilities = capabilities == null ? Set.of() : Set.copyOf(new TreeSet<>(capabilities));
        if (capabilities.stream().anyMatch(value -> value == null || value.isBlank())) {
            throw new IllegalArgumentException("capabilities must not contain blank identifiers");
        }
        limits = limits == null ? Optional.empty() : limits;
        deploymentLocation = deploymentLocation == null ? Optional.empty() : deploymentLocation;
        streamingSupported = streamingSupported == null ? Optional.empty() : streamingSupported;
        structuredOutputSupported = structuredOutputSupported == null
                ? Optional.empty() : structuredOutputSupported;
        Objects.requireNonNull(provenance, "provenance is required");
    }

    /**
     * Adapts legacy {@link ModelInfo} without guessing any metadata that the
     * legacy contract does not expose.
     *
     * @param info legacy provider model information
     * @param observedAt time at which the adapter observed this snapshot
     */
    public static ModelDescriptor fromLegacy(ModelInfo info, Instant observedAt) {
        Objects.requireNonNull(info, "info is required");
        Objects.requireNonNull(observedAt, "observedAt is required");
        return new ModelDescriptor(
                info.provider(),
                info.id(),
                Optional.ofNullable(info.name()),
                Optional.empty(),
                info.capabilities(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                ModelMetadataProvenance.observedFromProvider(observedAt));
    }

    private static String requireIdentifier(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value.trim();
    }

    private static Optional<String> normalize(Optional<String> value, String field) {
        Optional<String> normalized = value == null ? Optional.empty() : value;
        return normalized.map(String::trim).map(text -> {
            if (text.isEmpty()) {
                throw new IllegalArgumentException(field + " must not be blank when present");
            }
            return text;
        });
    }

    public enum DeploymentLocation {
        LOCAL,
        REMOTE
    }
}
