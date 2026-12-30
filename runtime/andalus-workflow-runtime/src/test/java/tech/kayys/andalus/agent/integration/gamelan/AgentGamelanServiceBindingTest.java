package tech.kayys.andalus.agent.integration.gamelan;

import org.junit.jupiter.api.Test;
import tech.kayys.gamelan.sdk.client.GamelanClient;
import tech.kayys.gamelan.sdk.client.GamelanClientConfig;
import tech.kayys.gamelan.sdk.client.TransportType;
import tech.kayys.andalus.agent.integration.workflow.WorkflowTenantContext;

import static org.mockito.Mockito.*;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentGamelanServiceBindingTest {

    private final AgentGamelanService service = new AgentGamelanService();

    @Test
    void legacyRunIdOperationsFailClosedWithoutTrustedTenantContext() {
        assertThatThrownBy(() -> service.startWorkflow("run-a").await().indefinitely())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("WorkflowTenantContext");
        assertThatThrownBy(() -> service.getWorkflowStatus("run-a").await().indefinitely())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("WorkflowTenantContext");
    }

    @Test
    void legacyRunIdOperationsRejectTenantMismatchBeforeSdkAccess() {
        AgentGamelanService guarded = new AgentGamelanService();
        GamelanClient client = mock(GamelanClient.class);
        GamelanClientConfig config = GamelanClientConfig.builder()
                .endpoint("http://localhost:8080")
                .tenantId("tenant-a")
                .transport(TransportType.LOCAL)
                .build();
        WorkflowTenantContext tenantContext = mock(WorkflowTenantContext.class);
        when(tenantContext.requireTenantId()).thenReturn("tenant-b");
        when(client.config()).thenReturn(config);
        guarded.gamelanClient = client;
        guarded.workflowTenantContext = tenantContext;

        assertThatThrownBy(() -> guarded.startWorkflow("run-a").await().indefinitely())
                .isInstanceOf(SecurityException.class)
                .hasMessageContaining("does not match");
        verify(client, never()).runs();
    }

    @Test
    void bindAgentToWorkflowFailsInsteadOfSilentlyDiscardingTheBinding() {
        assertThatThrownBy(() -> service.bindAgentToWorkflow("agent-a", "workflow-a"))
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessageContaining("no association repository");
    }

    @Test
    void unbindAgentFromWorkflowFailsInsteadOfPretendingToRemoveTheBinding() {
        assertThatThrownBy(() -> service.unbindAgentFromWorkflow("agent-a", "workflow-a"))
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessageContaining("no association repository");
    }

    @Test
    void getBoundWorkflowsFailsInsteadOfReturningAnUnverifiedEmptyList() {
        assertThatThrownBy(() -> service.getBoundWorkflows("agent-a").await().indefinitely())
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessageContaining("no association repository");
    }
}
