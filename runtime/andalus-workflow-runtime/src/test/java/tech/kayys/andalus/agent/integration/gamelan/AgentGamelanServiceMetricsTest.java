package tech.kayys.andalus.agent.integration.gamelan;

import io.smallrye.mutiny.Uni;
import org.jboss.logging.Logger;
import org.junit.jupiter.api.Test;
import tech.kayys.gamelan.sdk.client.GamelanClient;
import tech.kayys.gamelan.sdk.client.GamelanClientConfig;
import tech.kayys.gamelan.sdk.client.TransportType;
import tech.kayys.andalus.agent.integration.workflow.AgentWorkflowService;
import tech.kayys.andalus.agent.integration.workflow.WorkflowTenantContext;
import tech.kayys.andalus.agent.spi.WorkflowTypes.RunStatus;
import tech.kayys.andalus.agent.spi.WorkflowTypes.WorkflowRun;
import tech.kayys.andalus.agent.spi.WorkflowTypes.WorkflowRunId;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AgentGamelanServiceMetricsTest {

    @Test
    void calculatesLegacyMetricWindowThroughBackendNeutralWorkflowFacade() {
        GamelanClient client = mock(GamelanClient.class);
        AgentWorkflowService workflowService = mock(AgentWorkflowService.class);
        GamelanClientConfig config = GamelanClientConfig.builder()
                .endpoint("http://localhost:8080")
                .tenantId("tenant-a")
                .transport(TransportType.LOCAL)
                .build();
        when(client.config()).thenReturn(config);

        when(workflowService.list("tenant-a", 0, 100)).thenReturn(Uni.createFrom().item(List.of(
                run("run-1", "agent-a", "COMPLETED", 120),
                run("run-2", "agent-a", "FAILED", 80),
                run("run-3", "agent-b", "COMPLETED", 200))));

        AgentGamelanService service = new AgentGamelanService();
        service.logger = mock(Logger.class);
        service.gamelanClient = client;
        service.workflowService = workflowService;
        WorkflowTenantContext tenantContext = mock(WorkflowTenantContext.class);
        when(tenantContext.requireTenantId()).thenReturn("tenant-a");
        service.tenantContext = tenantContext;

        WorkflowMetrics metrics = service.getMetrics("agent-a").await().indefinitely();

        assertThat(metrics.getTotalRuns()).isEqualTo(2);
        assertThat(metrics.getCompletedRuns()).isEqualTo(1);
        assertThat(metrics.getFailedRuns()).isEqualTo(1);
        assertThat(metrics.getAverageDurationMs()).isEqualTo(100.0);
        assertThat(metrics.getSuccessRate()).isEqualTo(0.5);
    }

    @Test
    void rejectsBlankAgentIdBeforeAccessingWorkflowBackend() {
        AgentGamelanService service = new AgentGamelanService();

        org.assertj.core.api.Assertions.assertThatThrownBy(
                () -> service.getMetrics(" ").await().indefinitely())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("agentId must not be blank");
    }

    private static WorkflowRun run(String runId, String agentId, String state, long durationMs) {
        WorkflowRunId id = new WorkflowRunId(runId);
        return new WorkflowRun(
                id,
                "workflow.metrics",
                "tenant-a",
                Instant.parse("2026-06-01T10:00:00Z"),
                new RunStatus(id, state, 1, 1, durationMs, null, null),
                Map.of("agentId", agentId));
    }
}
