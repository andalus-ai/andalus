package tech.kayys.andalus.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import tech.kayys.andalus.agent.AgentRequest;
import tech.kayys.andalus.input.InputType;

class SimpleGraphExecutionContextTest {

    @Test
    void retainsOriginalRequestEnvelopeAndTrustedCallerSeparately() {
        AgentRequest request = new AgentRequest(
                "request-1",
                "session-1",
                "untrusted-tenant",
                "untrusted-user",
                InputType.TEXT,
                "original prompt",
                Map.of("source", "chat"),
                List.of(),
                Map.of("temperature", 0.2),
                Instant.parse("2026-01-01T00:00:00Z"));
        AgentCallerContext caller = new AgentCallerContext(
                "tenant-trusted",
                "user-trusted",
                AgentCallerContext.PrincipalType.USER,
                "principal-trusted",
                Set.of("operator"),
                Set.of("agent:invoke"),
                Map.of());

        SimpleGraphExecutionContext context =
                SimpleGraphExecutionContext.fromRequestWithAgentCaller(request, caller);

        assertEquals(request, context.originalRequest().orElseThrow());
        assertEquals("original prompt", context.prompt().orElseThrow());
        assertEquals("tenant-trusted", context.agentCallerContext().tenantId());
        assertEquals("user-trusted", context.agentCallerContext().userId());

        GraphExecutionContext child = context.createChild(Map.of("child", true));
        assertTrue(child instanceof SimpleGraphExecutionContext);
        assertEquals(request,
                ((SimpleGraphExecutionContext) child).originalRequest().orElseThrow());
        assertEquals(caller,
                ((SimpleGraphExecutionContext) child).agentCallerContext());
    }
}
