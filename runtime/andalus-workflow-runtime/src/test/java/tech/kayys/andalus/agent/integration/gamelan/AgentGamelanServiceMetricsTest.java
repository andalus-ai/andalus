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

        WorkflowMetrics actual = service.getMetrics("agent-a").await().indefinitely();
        assertThat(actual.getTotalRuns()).isEqualTo(expected.getTotalRuns());
        assertThat(actual.getCompletedRuns()).isEqualTo(expected.getCompletedRuns());
        assertThat(actual.getFailedRuns()).isEqualTo(expected.getFailedRuns());
        assertThat(actual.getAverageDurationMs()).isEqualTo(expected.getAverageDurationMs());
        assertThat(actual.getSuccessRate()).isEqualTo(expected.getSuccessRate());
        verify(facade).metrics("agent-a");
    }

    @Test
    void propagatesAgentIdentifierValidationFailureFromFacade() {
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
