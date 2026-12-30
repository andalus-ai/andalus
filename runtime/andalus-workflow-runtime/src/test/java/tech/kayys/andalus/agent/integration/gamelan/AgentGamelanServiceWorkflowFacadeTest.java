package tech.kayys.andalus.agent.integration.gamelan;

import io.smallrye.mutiny.Uni;
import org.jboss.logging.Logger;
import org.junit.jupiter.api.Test;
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
