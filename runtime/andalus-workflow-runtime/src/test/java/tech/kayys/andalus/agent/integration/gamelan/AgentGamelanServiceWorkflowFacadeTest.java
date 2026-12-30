package tech.kayys.andalus.agent.integration.gamelan;

import io.smallrye.mutiny.Uni;
import org.jboss.logging.Logger;
import org.junit.jupiter.api.Test;
import tech.kayys.gamelan.sdk.client.GamelanClient;
import tech.kayys.gamelan.sdk.client.GamelanClientConfig;
import tech.kayys.gamelan.sdk.client.TransportType;
import tech.kayys.andalus.agent.integration.workflow.AgentWorkflowService;
import tech.kayys.andalus.agent.integration.workflow.WorkflowTenantContext;
import tech.kayys.andalus.agent.spi.WorkflowTypes.*;

import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import org.mockito.ArgumentCaptor;
import tech.kayys.andalus.agent.core.memory.AgentMemoryService;
import tech.kayys.andalus.agent.integration.workflow.AgentWorkflowService;
import tech.kayys.andalus.agent.spi.WorkflowTypes.RunResponse;
import tech.kayys.andalus.agent.spi.WorkflowTypes.RunStatus;
import tech.kayys.andalus.agent.spi.WorkflowTypes.WorkflowRunId;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AgentGamelanServiceWorkflowFacadeTest {

    @Test
    void createsRunsWithSeparateExecutionInputsAndAgentMetadata() {
        GamelanClient client = configuredClient();
        AgentWorkflowService workflowService = mock(AgentWorkflowService.class);
        WorkflowRunId runId = new WorkflowRunId("run-1");
        WorkflowRun expected = new WorkflowRun(
                runId, "workflow-a", "tenant-a", Instant.EPOCH,
                new RunStatus(runId, "CREATED", 0, 1, 0, null, null),
                Map.of("agentId", "agent-a"));

        when(workflowService.create(eq("workflow-a"), eq("tenant-a"), isNull(),
                anyMap(), anyMap())).thenReturn(Uni.createFrom().item(expected));

        AgentGamelanService service = service(client, workflowService);

        WorkflowRun actual = service.createWorkflowRun(
                "agent-a", "workflow-a", Map.of("prompt", "hello"))
                .await().indefinitely();

        assertThat(actual).isEqualTo(expected);
        verify(workflowService).create(
                eq("workflow-a"),
                eq("tenant-a"),
                isNull(),
                argThat(inputs -> "hello".equals(inputs.get("prompt"))
                        && "agent-a".equals(inputs.get("_agentId"))
                        && inputs.containsKey("_createdAt")),
                argThat(metadata -> "agent-a".equals(metadata.get("agentId"))
                        && metadata.containsKey("createdAt")));
    }

    @Test
    void delegatesLifecycleAndHistoryOperationsToBackendNeutralFacade() {
        GamelanClient client = configuredClient();
        AgentWorkflowService workflowService = mock(AgentWorkflowService.class);
        AgentGamelanService service = service(client, workflowService);
        WorkflowRunId runId = new WorkflowRunId("run-1");
        RunStatus status = new RunStatus(runId, "RUNNING", 1, 2, 25, Instant.EPOCH, null);
        RunResponse response = new RunResponse(runId, "workflow-a", status, Map.of(), null, 25, null);
        RunHistory history = new RunHistory(runId, "workflow-a", java.util.List.of(),
                Map.of(), Map.of(), status);

        when(workflowService.start(runId, Map.of())).thenReturn(Uni.createFrom().item(response));
        when(workflowService.status(runId)).thenReturn(Uni.createFrom().item(status));
        when(workflowService.history(runId)).thenReturn(Uni.createFrom().item(history));
        when(workflowService.suspend(runId, "maintenance")).thenReturn(Uni.createFrom().item(response));
        when(workflowService.resume(runId, Map.of("checkpoint", "x"))).thenReturn(Uni.createFrom().item(response));
        when(workflowService.cancel(runId, "requested")).thenReturn(Uni.createFrom().item(response));
        when(workflowService.signal(eq(runId), any(Signal.class))).thenReturn(Uni.createFrom().item(response));

        assertThat(service.startWorkflowRun("run-1", Map.of()).await().indefinitely()).isEqualTo(response);
        assertThat(service.getWorkflowRunStatus("run-1").await().indefinitely()).isEqualTo(status);
        assertThat(service.getWorkflowRunHistory("run-1").await().indefinitely()).isEqualTo(history);
        assertThat(service.suspendWorkflowRun("run-1", "maintenance").await().indefinitely()).isEqualTo(response);
        assertThat(service.resumeWorkflowRun("run-1", Map.of("checkpoint", "x")).await().indefinitely()).isEqualTo(response);
        assertThat(service.cancelWorkflowRun("run-1", "requested").await().indefinitely()).isEqualTo(response);
        assertThat(service.signalWorkflowRun("run-1", "continue", Map.of("approved", true))
                .await().indefinitely()).isEqualTo(response);

        verify(workflowService).start(runId, Map.of());
        verify(workflowService).status(runId);
        verify(workflowService).history(runId);
        verify(workflowService).suspend(runId, "maintenance");
        verify(workflowService).resume(runId, Map.of("checkpoint", "x"));
        verify(workflowService).cancel(runId, "requested");
        verify(workflowService).signal(eq(runId), argThat(signal ->
                "continue".equals(signal.name())
                        && Boolean.TRUE.equals(signal.payload().get("approved"))));
    }

    @Test
    void rejectsInvalidAgentAndRunIdentifiers() {
        AgentGamelanService service = service(configuredClient(), mock(AgentWorkflowService.class));

        org.assertj.core.api.Assertions.assertThatThrownBy(
                () -> service.createWorkflowRun(" ", "workflow-a", Map.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("agentId");

        org.assertj.core.api.Assertions.assertThatThrownBy(
                () -> service.getWorkflowRunStatus(" "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("runId");
    }

    private static AgentGamelanService service(
            GamelanClient client,
            AgentWorkflowService workflowService) {
        AgentGamelanService service = new AgentGamelanService();
        service.logger = mock(Logger.class);
        service.gamelanClient = client;
        service.workflowService = workflowService;
        WorkflowTenantContext tenantContext = mock(WorkflowTenantContext.class);
        when(tenantContext.requireTenantId()).thenReturn("tenant-a");
        service.tenantContext = tenantContext;
        return service;
    }

    private static GamelanClient configuredClient() {
        GamelanClient client = mock(GamelanClient.class);
        when(client.config()).thenReturn(GamelanClientConfig.builder()
                .endpoint("http://localhost:8080")
                .tenantId("tenant-a")
                .transport(TransportType.LOCAL)
                .build());
        return client;
    @SuppressWarnings("unchecked")
    void createsRunThroughBackendNeutralFacadeAndPreservesAgentEnrichment() {
        AgentWorkflowService workflowService = mock(AgentWorkflowService.class);
        AgentMemoryService memoryService = mock(AgentMemoryService.class);
        RunResponse response = new RunResponse(
                new WorkflowRunId("run-1"),
                "workflow-a",
                new RunStatus(new WorkflowRunId("run-1"), "RUNNING", 0, 2, 15, null, null),
                Map.of(),
                null,
                15,
                null);

        when(memoryService.getContextPrompt("agent-a", 5))
                .thenReturn(Uni.createFrom().item("remembered context"));
        when(memoryService.storeInteraction(
                eq("agent-a"), isNull(), isNull(),
                eq("Workflow execution: workflow-a"), anyString()))
                .thenReturn(Uni.createFrom().voidItem());
        when(workflowService.createAndStart(
                eq("workflow-a"), eq("tenant-a"), isNull(), anyMap(), anyMap()))
                .thenReturn(Uni.createFrom().item(response));

        AgentGamelanService service = new AgentGamelanService();
        service.logger = mock(Logger.class);
        service.workflowService = workflowService;
        service.memoryService = memoryService;

        RunResponse actual = service.createAndStartWorkflow(
                "agent-a", "workflow-a", "tenant-a", Map.of("prompt", "hello"))
                .await().indefinitely();

        ArgumentCaptor<Map<String, Object>> inputs = ArgumentCaptor.forClass(Map.class);
        ArgumentCaptor<Map<String, Object>> metadata = ArgumentCaptor.forClass(Map.class);
        verify(workflowService).createAndStart(
                eq("workflow-a"), eq("tenant-a"), isNull(), inputs.capture(), metadata.capture());

        assertThat(actual).isSameAs(response);
        assertThat(inputs.getValue())
                .containsEntry("prompt", "hello")
                .containsEntry("_agentId", "agent-a")
                .containsEntry("_agentContext", "remembered context")
                .containsKey("_initiatedAt");
        assertThat(metadata.getValue())
                .containsEntry("agentId", "agent-a")
                .containsKey("initiatedAt");
        verify(memoryService).storeInteraction(
                eq("agent-a"), isNull(), isNull(),
                eq("Workflow execution: workflow-a"), contains("run-1"));
    }

    @Test
    void requiresExplicitTenantForBackendNeutralExecution() {
        AgentGamelanService service = new AgentGamelanService();

        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                service.createAndStartWorkflow("agent-a", "workflow-a", " ", Map.of())
                        .await().indefinitely())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("tenantId");
    }
}
