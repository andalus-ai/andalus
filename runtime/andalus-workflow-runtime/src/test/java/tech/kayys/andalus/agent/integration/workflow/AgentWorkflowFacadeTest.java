package tech.kayys.andalus.agent.integration.workflow;

import io.smallrye.mutiny.Uni;
import org.jboss.logging.Logger;
import org.junit.jupiter.api.Test;
import tech.kayys.andalus.agent.core.memory.AgentMemoryService;
import tech.kayys.andalus.agent.spi.WorkflowTypes.RunResponse;
import tech.kayys.andalus.agent.spi.WorkflowTypes.RunStatus;
import tech.kayys.andalus.agent.spi.WorkflowTypes.WorkflowRun;
import tech.kayys.andalus.agent.spi.WorkflowTypes.WorkflowRunId;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AgentWorkflowFacadeTest {

    @Test
    void createsAndStartsWithAgentContextAndBestEffortMemoryEnrichment() {
        AgentWorkflowService workflows = mock(AgentWorkflowService.class);
        AgentMemoryService memory = mock(AgentMemoryService.class);
        WorkflowTenantContext tenant = mock(WorkflowTenantContext.class);
        when(tenant.requireTenantId()).thenReturn("tenant-a");
        when(memory.getContextPrompt("agent-a", 5)).thenReturn(Uni.createFrom().item("prior context"));

        WorkflowRunId runId = new WorkflowRunId("run-1");
        RunStatus status = new RunStatus(runId, "RUNNING", 1, 1, 10, Instant.EPOCH, null);
        RunResponse expected = new RunResponse(runId, "workflow-a", status, Map.of(), null, 10, null);
        when(workflows.createAndStart(eq("workflow-a"), eq("tenant-a"), isNull(), anyMap(), anyMap()))
                .thenReturn(Uni.createFrom().item(expected));
        when(memory.storeInteraction(eq("agent-a"), isNull(), isNull(), anyString(), anyString()))
                .thenReturn(Uni.createFrom().voidItem());

        AgentWorkflowFacade facade = facade(workflows, memory, tenant);
        RunResponse actual = facade.createAndStart("agent-a", "workflow-a", Map.of("prompt", "hello"))
                .await().indefinitely();

        assertThat(actual).isEqualTo(expected);
        verify(workflows).createAndStart(
                eq("workflow-a"),
                eq("tenant-a"),
                isNull(),
                argThat(inputs -> "hello".equals(inputs.get("prompt"))
                        && "agent-a".equals(inputs.get("_agentId"))
                        && "prior context".equals(inputs.get("_agentContext"))
                        && inputs.containsKey("_initiatedAt")),
                argThat(metadata -> "agent-a".equals(metadata.get("agentId"))
                        && metadata.containsKey("initiatedAt")));
        verify(memory).storeInteraction(eq("agent-a"), isNull(), isNull(),
                eq("Workflow execution: workflow-a"), contains("run-1"));
    }

    @Test
    void continuesWithoutMemoryContextWhenMemoryLookupFails() {
        AgentWorkflowService workflows = mock(AgentWorkflowService.class);
        AgentMemoryService memory = mock(AgentMemoryService.class);
        WorkflowTenantContext tenant = mock(WorkflowTenantContext.class);
        when(tenant.requireTenantId()).thenReturn("tenant-a");
        when(memory.getContextPrompt("agent-a", 5)).thenReturn(
                Uni.createFrom().failure(new IllegalStateException("memory unavailable")));
        WorkflowRunId runId = new WorkflowRunId("run-2");
        RunResponse expected = new RunResponse(runId, "workflow-a",
                new RunStatus(runId, "RUNNING", 0, 1, 0, null, null), Map.of(), null, 0, null);
        when(workflows.createAndStart(eq("workflow-a"), eq("tenant-a"), isNull(), anyMap(), anyMap()))
                .thenReturn(Uni.createFrom().item(expected));
        when(memory.storeInteraction(anyString(), any(), any(), anyString(), anyString()))
                .thenReturn(Uni.createFrom().voidItem());

        assertThat(facade(workflows, memory, tenant)
                .createAndStart("agent-a", "workflow-a", Map.of())
                .await().indefinitely()).isEqualTo(expected);

        verify(workflows).createAndStart(eq("workflow-a"), eq("tenant-a"), isNull(),
                argThat(inputs -> !inputs.containsKey("_agentContext")),
                anyMap());
    }

    @Test
    void continuesWhenMemoryInteractionRecordingFails() {
        AgentWorkflowService workflows = mock(AgentWorkflowService.class);
        AgentMemoryService memory = mock(AgentMemoryService.class);
        WorkflowTenantContext tenant = mock(WorkflowTenantContext.class);
        when(tenant.requireTenantId()).thenReturn("tenant-a");
        when(memory.getContextPrompt("agent-a", 5)).thenReturn(Uni.createFrom().item(""));
        WorkflowRunId runId = new WorkflowRunId("run-memory-failure");
        RunResponse expected = new RunResponse(runId, "workflow-a",
                new RunStatus(runId, "COMPLETED", 1, 1, 5, Instant.EPOCH, Instant.EPOCH.plusMillis(5)),
                Map.of(), null, 5, null);
        when(workflows.createAndStart(eq("workflow-a"), eq("tenant-a"), isNull(), anyMap(), anyMap()))
                .thenReturn(Uni.createFrom().item(expected));
        when(memory.storeInteraction(anyString(), any(), any(), anyString(), anyString()))
                .thenReturn(Uni.createFrom().failure(new IllegalStateException("memory write failed")));

        assertThat(facade(workflows, memory, tenant)
                .createAndStart("agent-a", "workflow-a", Map.of())
                .await().indefinitely()).isEqualTo(expected);
    }

    @Test
    void forwardsTrustedTenantToBackendNeutralLifecycleAndHistoryOperations() {
        AgentWorkflowService workflows = mock(AgentWorkflowService.class);
        AgentMemoryService memory = mock(AgentMemoryService.class);
        WorkflowTenantContext tenant = mock(WorkflowTenantContext.class);
        when(tenant.requireTenantId()).thenReturn("tenant-a");

        WorkflowRunId runId = new WorkflowRunId("run-tenant-bound");
        RunStatus status = new RunStatus(runId, "RUNNING", 1, 2, 5, null, null);
        tech.kayys.andalus.agent.spi.WorkflowTypes.RunHistory history =
                new tech.kayys.andalus.agent.spi.WorkflowTypes.RunHistory(
                        runId, "workflow-a", List.of(), Map.of(), Map.of(), status);
        when(workflows.status("tenant-a", runId)).thenReturn(Uni.createFrom().item(status));
        when(workflows.history("tenant-a", runId)).thenReturn(Uni.createFrom().item(history));

        AgentWorkflowFacade facade = facade(workflows, memory, tenant);
        assertThat(facade.status(runId).await().indefinitely()).isEqualTo(status);
        assertThat(facade.history(runId).await().indefinitely()).isEqualTo(history);

        verify(workflows).status("tenant-a", runId);
        verify(workflows).history("tenant-a", runId);
    }

    @Test
    void requiresAuthenticatedTenantBeforeRunIdOperations() {
        AgentWorkflowService workflows = mock(AgentWorkflowService.class);
        AgentMemoryService memory = mock(AgentMemoryService.class);
        WorkflowTenantContext tenant = mock(WorkflowTenantContext.class);
        when(tenant.requireTenantId()).thenThrow(new IllegalStateException("no authenticated tenant"));

        assertThatThrownBy(() -> facade(workflows, memory, tenant)
                .status(new WorkflowRunId("run-tenant-check")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("authenticated tenant");
        verifyNoInteractions(workflows);
    }

    @Test
    void keepsAgentAttributionOutOfExecutionInputs() {
        AgentWorkflowService workflows = mock(AgentWorkflowService.class);
        AgentMemoryService memory = mock(AgentMemoryService.class);
        WorkflowTenantContext tenant = mock(WorkflowTenantContext.class);
        when(tenant.requireTenantId()).thenReturn("tenant-a");
        WorkflowRun expected = new WorkflowRun(
                new WorkflowRunId("run-3"), "workflow-a", "tenant-a", Instant.EPOCH,
                new RunStatus(new WorkflowRunId("run-3"), "CREATED", 0, 1, 0, null, null),
                Map.of("agentId", "agent-a"));
        when(workflows.create(eq("workflow-a"), eq("tenant-a"), isNull(), anyMap(), anyMap()))
                .thenReturn(Uni.createFrom().item(expected));

        assertThat(facade(workflows, memory, tenant)
                .create("agent-a", "workflow-a", Map.of("prompt", "hello"))
                .await().indefinitely()).isEqualTo(expected);

        verify(workflows).create(eq("workflow-a"), eq("tenant-a"), isNull(),
                argThat(inputs -> "hello".equals(inputs.get("prompt"))
                        && "agent-a".equals(inputs.get("_agentId"))),
                argThat(metadata -> "agent-a".equals(metadata.get("agentId"))
                        && metadata.containsKey("createdAt")));
    }

    @Test
    void computesOnlyTheDocumentedFirstHundredRunWindow() {
        AgentWorkflowService workflows = mock(AgentWorkflowService.class);
        AgentMemoryService memory = mock(AgentMemoryService.class);
        WorkflowTenantContext tenant = mock(WorkflowTenantContext.class);
        when(tenant.requireTenantId()).thenReturn("tenant-a");
        when(workflows.list("tenant-a", 0, 100)).thenReturn(Uni.createFrom().item(List.of(
                run("run-1", "agent-a", "COMPLETED", 120),
                run("run-2", "agent-a", "FAILED", 80),
                run("run-3", "agent-b", "COMPLETED", 200))));

        AgentWorkflowMetrics metrics = facade(workflows, memory, tenant).metrics("agent-a").await().indefinitely();

        assertThat(metrics.totalRuns()).isEqualTo(2);
        assertThat(metrics.completedRuns()).isEqualTo(1);
        assertThat(metrics.failedRuns()).isEqualTo(1);
        assertThat(metrics.averageDurationMs()).isEqualTo(100.0);
        assertThat(metrics.successRate()).isEqualTo(0.5);
        verify(workflows).list("tenant-a", 0, 100);
    }

    @Test
    void failsClosedWhenTenantContextIsUnavailable() {
        AgentWorkflowService workflows = mock(AgentWorkflowService.class);
        AgentMemoryService memory = mock(AgentMemoryService.class);
        WorkflowTenantContext tenant = mock(WorkflowTenantContext.class);
        when(tenant.requireTenantId()).thenThrow(new IllegalStateException("no trusted tenant"));

        assertThatThrownBy(() -> facade(workflows, memory, tenant)
                .create("agent-a", "workflow-a", Map.of()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("trusted tenant");
        verifyNoInteractions(workflows);
    }

    private static AgentWorkflowFacade facade(
            AgentWorkflowService workflows,
            AgentMemoryService memory,
            WorkflowTenantContext tenant) {
        AgentWorkflowFacade facade = new AgentWorkflowFacade(workflows, memory, tenant);
        facade.logger = mock(Logger.class);
        return facade;
    }

    private static WorkflowRun run(String runId, String agentId, String state, long durationMs) {
        WorkflowRunId id = new WorkflowRunId(runId);
        return new WorkflowRun(id, "workflow.metrics", "tenant-a", Instant.EPOCH,
                new RunStatus(id, state, 1, 1, durationMs, null, null), Map.of("agentId", agentId));
    }
}
