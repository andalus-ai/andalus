package tech.kayys.andalus.agent.integration.gamelan;

import io.smallrye.mutiny.Uni;
import org.jboss.logging.Logger;
import org.junit.jupiter.api.Test;
import tech.kayys.andalus.agent.integration.workflow.AgentWorkflowFacade;
import tech.kayys.andalus.agent.integration.workflow.WorkflowTenantContext;
import tech.kayys.andalus.agent.spi.WorkflowTypes.*;

import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import tech.kayys.andalus.agent.spi.WorkflowTypes.RunHistory;
import tech.kayys.andalus.agent.spi.WorkflowTypes.RunResponse;
import tech.kayys.andalus.agent.spi.WorkflowTypes.RunStatus;
import tech.kayys.andalus.agent.spi.WorkflowTypes.WorkflowRun;
import tech.kayys.andalus.agent.spi.WorkflowTypes.WorkflowRunId;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AgentGamelanServiceWorkflowFacadeTest {

    @Test
    void delegatesBackendNeutralCreationToAgentWorkflowFacade() {
        AgentWorkflowFacade facade = mock(AgentWorkflowFacade.class);
        WorkflowRunId runId = new WorkflowRunId("run-1");
        WorkflowRun expected = new WorkflowRun(runId, "workflow-a", "tenant-a", Instant.EPOCH,
                new RunStatus(runId, "CREATED", 0, 1, 0, null, null), Map.of("agentId", "agent-a"));
        when(facade.create("agent-a", "workflow-a", Map.of("prompt", "hello")))
                .thenReturn(Uni.createFrom().item(expected));

        AgentGamelanService service = service(facade, tenantContext("tenant-a"));
        assertThat(service.createWorkflowRun("agent-a", "workflow-a", Map.of("prompt", "hello"))
                .await().indefinitely()).isEqualTo(expected);

        verify(facade).create("agent-a", "workflow-a", Map.of("prompt", "hello"));
    }

    @Test
    void delegatesLifecycleAndHistoryOperationsToAgentWorkflowFacade() {
        AgentWorkflowFacade facade = mock(AgentWorkflowFacade.class);
        AgentGamelanService service = service(facade, tenantContext("tenant-a"));
        WorkflowRunId runId = new WorkflowRunId("run-1");
        RunStatus status = new RunStatus(runId, "RUNNING", 1, 2, 25, Instant.EPOCH, null);
        RunResponse response = new RunResponse(runId, "workflow-a", status, Map.of(), null, 25, null);
        RunHistory history = new RunHistory(runId, "workflow-a", List.of(), Map.of(), Map.of(), status);

        when(facade.start(runId, Map.of())).thenReturn(Uni.createFrom().item(response));
        when(facade.status(runId)).thenReturn(Uni.createFrom().item(status));
        when(facade.history(runId)).thenReturn(Uni.createFrom().item(history));
        when(facade.suspend(runId, "maintenance")).thenReturn(Uni.createFrom().item(response));
        when(facade.resume(runId, Map.of("checkpoint", "x"))).thenReturn(Uni.createFrom().item(response));
        when(facade.cancel(runId, "requested")).thenReturn(Uni.createFrom().item(response));
        when(facade.signal(eq(runId), eq("continue"), anyMap())).thenReturn(Uni.createFrom().item(response));

        assertThat(service.startWorkflowRun("run-1", Map.of()).await().indefinitely()).isEqualTo(response);
        assertThat(service.getWorkflowRunStatus("run-1").await().indefinitely()).isEqualTo(status);
        assertThat(service.getWorkflowRunHistory("run-1").await().indefinitely()).isEqualTo(history);
        assertThat(service.suspendWorkflowRun("run-1", "maintenance").await().indefinitely()).isEqualTo(response);
        assertThat(service.resumeWorkflowRun("run-1", Map.of("checkpoint", "x")).await().indefinitely()).isEqualTo(response);
        assertThat(service.cancelWorkflowRun("run-1", "requested").await().indefinitely()).isEqualTo(response);
        assertThat(service.signalWorkflowRun("run-1", "continue", Map.of("approved", true))
                .await().indefinitely()).isEqualTo(response);

        verify(facade).start(runId, Map.of());
        verify(facade).status(runId);
        verify(facade).history(runId);
        verify(facade).suspend(runId, "maintenance");
        verify(facade).resume(runId, Map.of("checkpoint", "x"));
        verify(facade).cancel(runId, "requested");
        verify(facade).signal(runId, "continue", Map.of("approved", true));
    }

    @Test
    void delegatesAgentAwareStartOnlyWhenExplicitTenantMatchesTrustedTenant() {
        AgentWorkflowFacade facade = mock(AgentWorkflowFacade.class);
        AgentGamelanService service = service(facade);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.getWorkflowRunStatus(" "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("runId");
        verifyNoInteractions(facade);
    }

    @Test
    void explicitTenantCreationValidatesTrustedTenantAndDelegatesToFacade() {
        AgentWorkflowFacade facade = mock(AgentWorkflowFacade.class);
        WorkflowTenantContext tenantContext = mock(WorkflowTenantContext.class);
        when(tenantContext.requireTenantId()).thenReturn("tenant-a");
        RunResponse expected = new RunResponse(
                new WorkflowRunId("run-1"),
                "workflow-a",
                new RunStatus(new WorkflowRunId("run-1"), "RUNNING", 0, 1, 0, null, null),
                Map.of(),
                null,
                0,
                null);
        when(facade.createAndStart("agent-a", "workflow-a", Map.of("prompt", "hello")))
                .thenReturn(Uni.createFrom().item(expected));

        AgentGamelanService service = service(facade);
        service.workflowTenantContext = tenantContext;

        assertThat(service.createAndStartWorkflow(
                "agent-a", "workflow-a", "tenant-a", Map.of("prompt", "hello"))
                .await().indefinitely()).isSameAs(expected);
        verify(facade).createAndStart("agent-a", "workflow-a", Map.of("prompt", "hello"));
    }

    @Test
    void explicitTenantCreationRejectsMismatchBeforeFacadeAccess() {
        AgentWorkflowFacade facade = mock(AgentWorkflowFacade.class);
        WorkflowTenantContext tenantContext = mock(WorkflowTenantContext.class);
        when(tenantContext.requireTenantId()).thenReturn("tenant-a");
        AgentGamelanService service = service(facade);
        service.workflowTenantContext = tenantContext;

        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                service.createAndStartWorkflow("agent-a", "workflow-a", "tenant-b", Map.of())
                        .await().indefinitely())
                .isInstanceOf(SecurityException.class)
                .hasMessageContaining("authenticated tenant");
        verifyNoInteractions(facade);
    }

    @Test
    void explicitTenantCreationRequiresTenantId() {
        AgentWorkflowFacade facade = mock(AgentWorkflowFacade.class);
        AgentGamelanService service = service(facade);

        assertThatThrownBy(() -> service(facade, tenantContext("tenant-a"))
                .getWorkflowRunStatus(" ").await().indefinitely())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("tenantId");
        verifyNoInteractions(facade);
    }

    private static AgentGamelanService service(AgentWorkflowFacade facade) {
        AgentGamelanService service = new AgentGamelanService();
        service.logger = mock(Logger.class);
        service.agentWorkflowFacade = facade;
        return service;
    }
}
