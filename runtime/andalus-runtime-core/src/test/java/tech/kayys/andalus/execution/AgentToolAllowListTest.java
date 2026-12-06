package tech.kayys.andalus.execution;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import tech.kayys.andalus.core.AgentDefinition;
import tech.kayys.andalus.execution.governance.ToolBudget;
import tech.kayys.andalus.execution.governance.ToolExecutionDeniedException;
import tech.kayys.andalus.extension.Reference;
import tech.kayys.andalus.spi.agent.AgentIdentity;
import tech.kayys.andalus.tool.SimpleToolDescriptor;
import tech.kayys.andalus.tool.Tool;
import tech.kayys.andalus.tool.ToolContext;
import tech.kayys.andalus.tool.ToolDescriptor;
import tech.kayys.andalus.tool.ToolInvocation;
import tech.kayys.andalus.tool.ToolInvocationId;
import tech.kayys.andalus.tool.ToolResult;

/** An agent definition that names tools narrows the deployment's global tool set: offered and callable. */
class AgentToolAllowListTest {

    private static AgentDefinition agentWith(List<Reference> refs) {
        return AgentDefinition.builder().identity(new AgentIdentity("a", "A", null)).goal("g").tools(refs).build();
    }

    private static Tool tool(String name) {
        ToolDescriptor d = SimpleToolDescriptor.of(name, name, Map.of());
        return new Tool() {
            public ToolDescriptor descriptor() { return d; }
            public CompletableFuture<ToolResult> execute(ToolInvocation i, ToolContext c) {
                return CompletableFuture.completedFuture(ToolResult.success(i.invocationIdentifier(), Map.of(), java.time.Duration.ZERO, "t"));
            }
            public tech.kayys.andalus.identity.ResourceId id() { return d.id(); }
            public tech.kayys.andalus.resource.ResourceType type() { return d.type(); }
            public tech.kayys.andalus.extension.Metadata metadata() { return d.metadata(); }
        };
    }

    @Test
    void noToolListMeansNoRestriction() {
        assertNull(AgentToolAllowList.of(null));
        assertNull(AgentToolAllowList.of(agentWith(List.of())));
        var all = List.of(tool("http"), tool("sql"));
        assertSame(all, AgentToolAllowList.filter(all, null));
        assertTrue(AgentToolAllowList.permits(null, "anything"));
    }

    @Test
    void referencesWithoutANameDoNotRestrict() {
        var unnamed = new Reference(tech.kayys.andalus.extension.Id.random(), new tech.kayys.andalus.resource.ResourceType.Extension(), null, null, null);
        assertNull(AgentToolAllowList.of(agentWith(List.of(unnamed))));
    }

    @Test
    void namedToolsAreTheOnlyOnesOffered() {
        Set<String> allowed = AgentToolAllowList.of(agentWith(List.of(new Reference("http"), new Reference("ask_billing"))));
        assertEquals(Set.of("http", "ask_billing"), allowed);
        var offered = AgentToolAllowList.filter(List.of(tool("http"), tool("sql"), tool("ask_billing"), tool("ask_legal")), allowed);
        assertEquals(List.of("http", "ask_billing"), offered.stream().map(t -> t.descriptor().name()).toList());
    }

    @Test
    void aNameThatMatchesNothingOffersNothingForIt() {
        Set<String> allowed = AgentToolAllowList.of(agentWith(List.of(new Reference("missing"))));
        assertTrue(AgentToolAllowList.filter(List.of(tool("http")), allowed).isEmpty());
    }

    @Test
    void aCallToAnUnlistedToolIsRefusedBeforeTheExecutorAndNamesOnlyTheTool() {
        var executed = new AtomicInteger();
        AgentToolExecutor executor = new AgentToolExecutor() {
            public CompletionStage<AgentDecision> execute(ToolInvocation invocation) {
                executed.incrementAndGet();
                return CompletableFuture.completedFuture(new AgentDecision.ToolCompleted(invocation,
                        ToolResult.success(ToolInvocationId.generate(), "ok", java.time.Duration.ZERO, "t")));
            }
        };
        var ctx = new AgentToolExecutionContext("e", "c", null, "t", "u", "a", AgentToolExecutionContext.PrincipalType.USER, "u",
                Set.of(), ExecutionBudget.balanced(), ToolBudget.unlimited(), Map.of(), Map.of(), Instant.now());
        var bridge = ToolPolicyBridge.of(executor, ctx, null, Set.of("http"));
        var inv = new ToolInvocation() {
            public String name() { return "sql"; }
            public Map<String, Object> arguments() { return Map.of("q", "do-not-leak"); }
            public tech.kayys.andalus.identity.ResourceId id() { return new tech.kayys.andalus.identity.ResourceId.ToolId(tech.kayys.andalus.extension.Id.random()); }
            public tech.kayys.andalus.extension.Metadata metadata() { return tech.kayys.andalus.extension.Metadata.empty(); }
            public tech.kayys.andalus.resource.ResourceType type() { return tech.kayys.andalus.resource.ResourceType.fromString("tool"); }
        };
        var e = assertThrows(ToolExecutionDeniedException.class, () -> bridge.executeViaPolicy(inv, () -> null));
        assertTrue(e.getMessage().contains("sql"));
        assertFalse(e.getMessage().contains("do-not-leak"));
        assertEquals(0, executed.get(), "the governed executor is never reached for an unlisted tool");
    }
}
