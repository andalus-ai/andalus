package tech.kayys.andalus.agent.integration.gamelan;

import io.smallrye.mutiny.Uni;
import org.jboss.logging.Logger;
import org.junit.jupiter.api.Test;
import tech.kayys.andalus.agent.integration.workflow.AgentWorkflowFacade;
import tech.kayys.andalus.agent.integration.workflow.AgentWorkflowMetrics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class AgentGamelanServiceMetricsTest {

    @Test
    void delegatesMetricsToBackendNeutralAgentWorkflowFacade() {
        AgentWorkflowFacade facade = mock(AgentWorkflowFacade.class);
        WorkflowMetrics expected = new WorkflowMetrics(3, 2, 1, 125.0, 2.0 / 3.0);
        when(facade.metrics("agent-a")).thenReturn(Uni.createFrom().item(
                new AgentWorkflowMetrics(3, 2, 1, 125.0, 2.0 / 3.0)));

        AgentGamelanService service = new AgentGamelanService();
        service.logger = mock(Logger.class);
        service.agentWorkflowFacade = facade;

        assertThat(service.getMetrics("agent-a").await().indefinitely()).isEqualTo(expected);
        verify(facade).metrics("agent-a");
    }

    @Test
    void rejectsBlankAgentIdInFacadeWithoutRequiringLegacyGamelanClient() {
        AgentWorkflowFacade facade = mock(AgentWorkflowFacade.class);
        when(facade.metrics(" ")).thenReturn(Uni.createFrom().failure(
                new IllegalArgumentException("agentId must not be blank")));

        AgentGamelanService service = new AgentGamelanService();
        service.logger = mock(Logger.class);
        service.agentWorkflowFacade = facade;

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.getMetrics(" ").await().indefinitely())
                .isInstanceOf(IllegalArgumentException.class);
    }
}
