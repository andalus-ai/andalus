package tech.kayys.andalus.model.catalog;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * Normalized token usage for one provider invocation. Cached input tokens are
 * a subset of inputTokens; reasoning output tokens, when reported, are a
 * subset of outputTokens. Subsets are never added twice.
 */
public record ModelUsage(
        String providerId,
        String modelId,
        Optional<String> modelRevision,
        long inputTokens,
        long outputTokens,
        long cachedInputTokens,
        long reasoningOutputTokens,
        Source source,
        Instant observedAt) {

    public ModelUsage {
        providerId = requireText(providerId, "providerId");
        modelId = requireText(modelId, "modelId");
        modelRevision = Objects.requireNonNull(modelRevision, "modelRevision is required")
                .map(value -> requireText(value, "modelRevision"));
        if (inputTokens < 0 || outputTokens < 0 || cachedInputTokens < 0 || reasoningOutputTokens < 0) {
            throw new IllegalArgumentException("token counts must not be negative");
        }
        if (cachedInputTokens > inputTokens) {
            throw new IllegalArgumentException("cachedInputTokens must be a subset of inputTokens");
        }
        if (reasoningOutputTokens > outputTokens) {
            throw new IllegalArgumentException("reasoningOutputTokens must be a subset of outputTokens");
        }
        source = Objects.requireNonNull(source, "source is required");
        observedAt = Objects.requireNonNull(observedAt, "observedAt is required");
    }

    public enum Source {
        PROVIDER_REPORTED,
        RUNTIME_ESTIMATED
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(name + " is required");
        return value.trim();
    }
}
