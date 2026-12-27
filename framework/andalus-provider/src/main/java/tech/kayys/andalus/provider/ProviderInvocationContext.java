package tech.kayys.andalus.provider;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * Immutable identity for one actual provider stream invocation.
 *
 * <p>One context is created for each provider call, including every ReAct
 * follow-up/tool round. It is not an agent-execution-wide identity. Model
 * revision and model ID remain explicitly unknown when the router/provider
 * cannot supply them; consumers must not infer either value.</p>
 */
public record ProviderInvocationContext(
        String providerId,
        Optional<String> modelId,
        Optional<String> modelRevision,
        Optional<String> executionId,
        String invocationId,
        Instant startedAt) {

    public ProviderInvocationContext {
        providerId = required(providerId, "providerId");
        modelId = normalized(modelId, "modelId");
        modelRevision = normalized(modelRevision, "modelRevision");
        executionId = normalized(executionId, "executionId");
        invocationId = required(invocationId, "invocationId");
        startedAt = Objects.requireNonNull(startedAt, "startedAt is required");
    }

    private static Optional<String> normalized(Optional<String> value, String name) {
        return Objects.requireNonNull(value, name + " is required")
                .map(item -> required(item, name));
    }

    private static String required(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " is required");
        }
        return value.trim();
    }
}
