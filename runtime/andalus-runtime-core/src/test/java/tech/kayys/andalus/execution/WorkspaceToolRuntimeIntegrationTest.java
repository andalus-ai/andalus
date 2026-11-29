package tech.kayys.andalus.execution;

import static org.junit.jupiter.api.Assertions.*;

import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import io.quarkus.test.junit.QuarkusTest;
import java.nio.file.Files;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tech.kayys.andalus.execution.event.EventLedger;
import tech.kayys.andalus.execution.event.ExecutionEventType;
import tech.kayys.andalus.tool.CancellationToken;
import tech.kayys.andalus.tool.Tool;
import tech.kayys.andalus.tool.ToolArguments;
import tech.kayys.andalus.tool.ToolId;
import tech.kayys.andalus.tool.ToolInvocation;

@QuarkusTest
class WorkspaceToolRuntimeIntegrationTest {
    @TempDir Path workspace;

    @Inject Instance<Tool> tools;
    @Inject AgentExecutionService executionService;
    @Inject DefaultAgentToolExecutor executor;
    @Inject EventLedger eventLedger;

    @BeforeEach
    void configureWorkspace() throws Exception {
        Files.writeString(workspace.resolve("private.txt"), "workspace-secret");
        WorkspaceIntegrationResolver.ROOT.set(workspace);
        WorkspacePolicyProbe.LAST.set(null);
    }

    @AfterEach
    void clearWorkspace() {
        WorkspaceIntegrationResolver.ROOT.set(null);
    }

    @Test
    void cdiDiscoversWorkspaceToolsAndExecutionUsesResolvedWorkspaceAndTrustedIdentity() throws Exception {
        Set<String> discovered = tools.stream()
                .map(tool -> tool.descriptor().name())
                .collect(java.util.stream.Collectors.toSet());
        assertTrue(discovered.containsAll(Set.of(
                "workspace.list", "workspace.read", "workspace.search")));

        String executionId = UUID.randomUUID().toString();
        AgentToolExecutionContext context = context("tenant-a", "user-a", "agent-a", executionId);
        assertEquals(workspace.toRealPath(), context.constraints().get("andalus.workspace.root"));

        ToolInvocation invocation = ToolInvocation.of(
                ToolId.of("workspace.read"), ToolArguments.of(Map.of("path", "private.txt")));
        AgentDecision decision = executor.execute(invocation, context, CancellationToken.none())
                .toCompletableFuture().join();

        AgentDecision.ToolCompleted completed = assertInstanceOf(AgentDecision.ToolCompleted.class, decision);
        assertTrue(completed.result().isSuccess());
        assertEquals("workspace-secret", completed.result().getOutputs().get("content"));

        AgentDecision.ToolCompleted listed = assertInstanceOf(AgentDecision.ToolCompleted.class,
                executor.execute(ToolInvocation.of(
                        ToolId.of("workspace.list"), ToolArguments.of(Map.of("path", "."))),
                        context, CancellationToken.none()).toCompletableFuture().join());
        assertTrue(listed.result().isSuccess());
        assertTrue(((java.util.List<?>) listed.result().getOutputs().get("entries")).stream()
                .anyMatch(entry -> ((Map<?, ?>) entry).get("name").equals("private.txt")));

        AgentDecision.ToolCompleted searched = assertInstanceOf(AgentDecision.ToolCompleted.class,
                executor.execute(ToolInvocation.of(
                        ToolId.of("workspace.search"),
                        ToolArguments.of(Map.of("query", "workspace-secret", "glob", "**/*.txt"))),
                        context, CancellationToken.none()).toCompletableFuture().join());
        assertTrue(searched.result().isSuccess());
        assertEquals(1, ((java.util.List<?>) searched.result().getOutputs().get("matches")).size());

        var policy = WorkspacePolicyProbe.LAST.get();
        assertNotNull(policy);
        assertEquals("tenant-a", policy.tenantId());
        assertEquals("user-a", policy.userId());
        assertEquals("agent-a", policy.agentId());
        assertEquals(executionId, policy.executionId());
        assertEquals("corr-" + executionId, policy.correlationId());
        assertTrue(policy.roles().contains("workspace-reader"));
        assertTrue(policy.permissionContext().permissions().contains("workspace:read"));

        assertEquals(3, eventLedger.events(executionId, ExecutionEventType.TOOL_EXECUTED).size());
    }

    @Test
    void workspaceMappingIsTenantAndPrincipalBoundAndMissingMappingDeniesToolAccess() {
        String executionId = UUID.randomUUID().toString();
        AgentToolExecutionContext wrongTenant = context("tenant-b", "user-a", "agent-a", executionId);
        assertFalse(wrongTenant.constraints().containsKey("andalus.workspace.root"));

        ToolInvocation invocation = ToolInvocation.of(
                ToolId.of("workspace.read"), ToolArguments.of(Map.of("path", "private.txt")));
        AgentDecision decision = executor.execute(invocation, wrongTenant, CancellationToken.none())
                .toCompletableFuture().join();

        AgentDecision.ToolCompleted completed = assertInstanceOf(AgentDecision.ToolCompleted.class, decision);
        assertEquals(tech.kayys.andalus.tool.ToolResultStatus.DENIED, completed.result().status());
        assertEquals(0, eventLedger.events(executionId, ExecutionEventType.TOOL_EXECUTED).size());
        assertEquals(1, eventLedger.events(executionId, ExecutionEventType.TOOL_DENIED).size());
    }

    @Test
    void cancelledInvocationIsRejectedBeforePolicyOrToolExecution() {
        String executionId = UUID.randomUUID().toString();
        AgentToolExecutionContext context = context("tenant-a", "user-a", "agent-a", executionId);
        ToolInvocation invocation = ToolInvocation.of(
                ToolId.of("workspace.read"), ToolArguments.of(Map.of("path", "private.txt")));
        CancellationToken cancellation = CancellationToken.create();
        cancellation.cancel();

        assertThrows(java.util.concurrent.CancellationException.class,
                () -> executor.execute(invocation, context, cancellation).toCompletableFuture().join());
        assertEquals(0, eventLedger.events(executionId, ExecutionEventType.TOOL_EXECUTED).size());
        assertNull(WorkspacePolicyProbe.LAST.get());
    }

    private AgentToolExecutionContext context(
            String tenantId, String userId, String agentId, String executionId) {
        AgentCallerContext caller = AgentCallerContext.user(
                tenantId, userId,
                Set.of("workspace-reader"),
                Set.of("workspace:read"));
        return executionService.createToolExecutionContext(
                new ExecutionIdentity(executionId, "corr-" + executionId, null),
                null, agentId, caller, ExecutionBudget.balanced());
    }
}
