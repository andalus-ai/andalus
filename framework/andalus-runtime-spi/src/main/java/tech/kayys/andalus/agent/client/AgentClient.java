package tech.kayys.andalus.agent.client;

import java.util.concurrent.CompletionStage;
import tech.kayys.andalus.agent.AgentRequest;
import tech.kayys.andalus.agent.AgentResponse;
import tech.kayys.andalus.execution.AgentCallerContext;

/**
 * Runtime-neutral client contract for invoking an explicitly selected logical agent.
 *
 * <p>The caller snapshot must be created at a trusted authentication boundary.
 * Implementations must enforce tenant-scoped agent resolution and invocation
 * authorization, and must never infer caller identity from request content.</p>
 */
@FunctionalInterface
public interface AgentClient {
    /**
     * Executes one agent turn.
     *
     * @param request canonical Framework request; caller identity in this request
     *        is descriptive only and must not replace {@code caller}
     * @param caller trusted immutable caller context
     * @param agentId explicit logical agent identifier; no implicit default is allowed
     * @return completion stage for the canonical Framework response
     */
    CompletionStage<AgentResponse> execute(
            AgentRequest request,
            AgentCallerContext caller,
            String agentId);
}
