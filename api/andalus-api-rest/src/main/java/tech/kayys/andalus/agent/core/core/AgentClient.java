package tech.kayys.andalus.agent.core.core;

import java.util.Objects;
import io.smallrye.mutiny.Uni;
import tech.kayys.andalus.agent.spi.AgentRequest;
import tech.kayys.andalus.agent.spi.AgentResponse;
import tech.kayys.andalus.execution.AgentCallerContext;

/**
 * Legacy REST-runtime agent client contract.
 *
 * @deprecated New integrations should use the Framework-owned
 * {@link tech.kayys.andalus.agent.client.AgentClient} contract. The REST
 * runtime provides an adapter between the two APIs.
 */
@Deprecated(since = "0.0.1", forRemoval = false)
public interface AgentClient {
    Uni<AgentResponse> execute(AgentRequest request);

    default Uni<AgentResponse> execute(AgentRequest request, AgentCallerContext caller) {
        Objects.requireNonNull(caller, "caller");
        if (caller.principalType() == AgentCallerContext.PrincipalType.ANONYMOUS
                && caller.tenantId() == null
                && caller.roles().isEmpty()
                && caller.permissions().isEmpty()) {
            return execute(request);
        }
        return Uni.createFrom().failure(new UnsupportedOperationException(
                "AgentClient implementation does not support trusted caller context; refusing to drop identity"));
    }

    default Uni<AgentResponse> execute(AgentRequest request, AgentCallerContext caller, String agentId) {
        if (agentId == null || agentId.isBlank()) {
            return Uni.createFrom().failure(new IllegalArgumentException("agentId is required"));
        }
        return Uni.createFrom().failure(new UnsupportedOperationException(
                "AgentClient implementation does not support explicit agent selection"));
    }
}
