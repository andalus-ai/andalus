package tech.kayys.andalus.agent.core.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.smallrye.mutiny.Uni;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import tech.kayys.andalus.agent.AgentRequest;
import tech.kayys.andalus.agent.AgentResponse;
import tech.kayys.andalus.agent.spi.OrchestrationStrategy;
import tech.kayys.andalus.execution.AgentCallerContext;

class FrameworkAgentClientAdapterTest {
    @Test
    void legacyClientWithoutExplicitSelectionFailsClosed() {
        AgentClient legacy = request -> Uni.createFrom().item(
                tech.kayys.andalus.agent.spi.AgentResponse.builder()
                        .answer("must not execute")
                        .successful(true)
                        .build());
        var adapter = new FrameworkAgentClientAdapter(legacy);
        var request = AgentRequest.builder().content("Hello").build();
        var caller = AgentCallerContext.user("tenant-a", "user-a", Set.of(), Set.of());

        org.junit.jupiter.api.Assertions.assertThrows(
                java.util.concurrent.CompletionException.class,
                () -> adapter.execute(request, caller, "agent-a").toCompletableFuture().join());
    }

    @Test
    void adaptsCanonicalRequestAndPreservesTrustedCaller() {
        AtomicReference<tech.kayys.andalus.agent.spi.AgentRequest> legacyRequest = new AtomicReference<>();
        AtomicReference<AgentCallerContext> callerRef = new AtomicReference<>();
        AtomicReference<String> agentIdRef = new AtomicReference<>();

        AgentClient legacy = new AgentClient() {
            @Override
            public Uni<tech.kayys.andalus.agent.spi.AgentResponse> execute(
                    tech.kayys.andalus.agent.spi.AgentRequest request) {
                return Uni.createFrom().failure(new UnsupportedOperationException());
            }

            @Override
            public Uni<tech.kayys.andalus.agent.spi.AgentResponse> execute(
                    tech.kayys.andalus.agent.spi.AgentRequest request,
                    AgentCallerContext caller,
                    String agentId) {
                legacyRequest.set(request);
                callerRef.set(caller);
                agentIdRef.set(agentId);
                return Uni.createFrom().item(tech.kayys.andalus.agent.spi.AgentResponse.builder()
                        .answer("Hello from runtime")
                        .successful(true)
                        .durationMs(17)
                        .runId("run-a")
                        .build());
            }
        };

        var adapter = new FrameworkAgentClientAdapter(legacy);
        AgentRequest request = AgentRequest.builder()
                .sessionId("session-a")
                .tenantId("untrusted-tenant")
                .userId("untrusted-user")
                .content("Hello")
                .build();
        AgentCallerContext caller = AgentCallerContext.user(
                "tenant-a", "user-a", Set.of("member"), Set.of("agent:run"));

        AgentResponse response = adapter.execute(request, caller, "avatar-agent")
                .toCompletableFuture().join();

        assertEquals("Hello", legacyRequest.get().prompt());
        assertEquals("session-a", legacyRequest.get().sessionId());
        assertEquals("tenant-a", legacyRequest.get().tenantId());
        assertEquals("user-a", legacyRequest.get().userId());
        assertEquals(OrchestrationStrategy.REACT, legacyRequest.get().strategy());
        assertEquals("tenant-a", callerRef.get().tenantId());
        assertEquals("user-a", callerRef.get().userId());
        assertEquals(Set.of("member"), callerRef.get().roles());
        assertEquals(Set.of("agent:run"), callerRef.get().permissions());
        assertEquals("avatar-agent", agentIdRef.get());
        assertEquals("Hello from runtime", response.content());
        assertEquals(17, response.responseTimeMs());
        assertEquals("run-a", response.metadata().get("runId"));
    }
}
