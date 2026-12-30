package tech.kayys.andalus.agent.integration.gamelan;

import org.junit.jupiter.api.Test;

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
