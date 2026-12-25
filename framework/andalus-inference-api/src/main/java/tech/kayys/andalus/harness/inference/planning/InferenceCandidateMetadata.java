package tech.kayys.andalus.harness.inference.planning;

import java.util.Objects;
import java.util.Optional;

/**
 * Explicit metadata carried by a catalog-derived inference candidate.
 * Empty values mean unknown; they are never replaced with routing defaults.
 */
public record InferenceCandidateMetadata(
        Optional<Boolean> local,
        Optional<Long> maxContextTokens,
        Optional<Long> maxOutputTokens,
        Optional<Boolean> supportsStreaming,
        Optional<Boolean> supportsStructuredOutput
) {
    public InferenceCandidateMetadata {
        local = normalize(local);
        maxContextTokens = normalize(maxContextTokens, "maxContextTokens");
        maxOutputTokens = normalize(maxOutputTokens, "maxOutputTokens");
        supportsStreaming = normalize(supportsStreaming);
        supportsStructuredOutput = normalize(supportsStructuredOutput);
        if (maxContextTokens.isPresent() && maxOutputTokens.isPresent()
                && maxOutputTokens.get() > maxContextTokens.get()) {
            throw new IllegalArgumentException("maxOutputTokens must not exceed maxContextTokens");
        }
    }

    public static InferenceCandidateMetadata unknown() {
        return new InferenceCandidateMetadata(
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
    }

    private static Optional<Boolean> normalize(Optional<Boolean> value) {
        return value == null ? Optional.empty() : value;
    }

    private static Optional<Long> normalize(Optional<Long> value, String name) {
        Optional<Long> normalized = value == null ? Optional.empty() : value;
        normalized.ifPresent(limit -> {
            if (limit <= 0) throw new IllegalArgumentException(name + " must be positive when present");
        });
        return normalized;
    }
}
