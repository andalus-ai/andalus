package tech.kayys.andalus.agent.core.core;

import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletionStage;
import tech.kayys.andalus.agent.AgentRequest;
import tech.kayys.andalus.agent.AgentResponse;
import tech.kayys.andalus.agent.spi.OrchestrationStrategy;
import tech.kayys.andalus.execution.AgentCallerContext;

/**
 * Adapts the legacy REST-local client to the Framework-owned runtime AgentClient contract.
 */
@ApplicationScoped
public class FrameworkAgentClientAdapter implements tech.kayys.andalus.agent.client.AgentClient {
    private final AgentClient legacyClient;

    @Inject
    public FrameworkAgentClientAdapter(AgentClient legacyClient) {
        this.legacyClient = Objects.requireNonNull(legacyClient, "legacyClient");
    }

    @Override
    public CompletionStage<AgentResponse> execute(
            AgentRequest request, AgentCallerContext caller, String agentId) {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(caller, "caller");
        if (agentId == null || agentId.isBlank()) {
            return java.util.concurrent.CompletableFuture.failedFuture(
                    new IllegalArgumentException("agentId is required"));
        }

        tech.kayys.andalus.agent.spi.AgentRequest legacyRequest = toLegacyRequest(request, caller);
        return legacyClient.execute(legacyRequest, caller, agentId)
                .subscribeAsCompletionStage()
                .thenApply(response -> toFrameworkResponse(request, response));
    }

    private tech.kayys.andalus.agent.spi.AgentRequest toLegacyRequest(
            AgentRequest request, AgentCallerContext caller) {
        var builder = tech.kayys.andalus.agent.spi.AgentRequest.builder()
                .prompt(request.content())
                .sessionId(request.sessionId())
                .tenantId(caller.tenantId())
                .userId(caller.userId())
                .strategy(OrchestrationStrategy.REACT)
                .context(request.parameters() == null ? Map.of() : request.parameters());

        Map<String, Object> metadata = request.metadata() == null ? Map.of() : request.metadata();
        Object modelId = metadata.get("modelId");
        if (modelId instanceof String value && !value.isBlank()) {
            builder.modelId(value);
        }
        Object maxSteps = metadata.get("maxSteps");
        if (maxSteps instanceof Number value && value.intValue() > 0) {
            builder.maxSteps(value.intValue());
        }
        Object timeout = metadata.get("timeout");
        if (timeout instanceof String value && !value.isBlank()) {
            try {
                Duration duration = Duration.parse(value);
                if (!duration.isNegative() && !duration.isZero()) builder.timeout(duration);
            } catch (java.time.format.DateTimeParseException ignored) {
                // Invalid optional tuning metadata is ignored; runtime limits remain authoritative.
            }
        }
        return builder.build();
    }

    private AgentResponse toFrameworkResponse(AgentRequest request,
            tech.kayys.andalus.agent.spi.AgentResponse response) {
        if (response == null) {
            return AgentResponse.failure("Legacy agent client returned no response");
        }
        var builder = AgentResponse.builder()
                .sessionId(request.sessionId())
                .content(response.answer())
                .success(response.successful())
                .responseTimeMs(response.durationMs());
        if (response.error() != null && !response.error().isBlank()) {
            builder.error(response.error());
        }
        if (response.runId() != null) {
            builder.metadata("runId", response.runId());
        }
        return builder.build();
    }
}
