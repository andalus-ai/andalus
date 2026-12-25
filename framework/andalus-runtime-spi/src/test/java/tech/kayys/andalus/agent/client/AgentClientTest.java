package tech.kayys.andalus.agent.client;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import tech.kayys.andalus.agent.AgentRequest;
import tech.kayys.andalus.agent.AgentResponse;
import tech.kayys.andalus.execution.AgentCallerContext;

class AgentClientTest {
    @Test
    void carriesCanonicalRequestExplicitAgentAndTrustedCaller() {
        AgentClient client = (request, caller, agentId) -> CompletableFuture.completedFuture(
                AgentResponse.success(request.content()).withMetadata("agentId", agentId));
        AgentRequest request = AgentRequest.builder()
                .sessionId("session-a")
                .content("hello")
                .metadata(Map.of("channel", "avatar"))
                .build();
        AgentCallerContext caller = AgentCallerContext.user(
                "tenant-a", "user-a", Set.of("member"), Set.of("agent:run"));

        AgentResponse response = client.execute(request, caller, "agent-a").toCompletableFuture().join();

        assertThat(response.success()).isTrue();
        assertThat(response.content()).isEqualTo("hello");
        assertThat(response.metadata()).containsEntry("agentId", "agent-a");
        assertThat(request.sessionId()).isEqualTo("session-a");
        assertThat(caller.tenantId()).isEqualTo("tenant-a");
        assertThat(caller.permissions()).containsExactly("agent:run");
    }
}
