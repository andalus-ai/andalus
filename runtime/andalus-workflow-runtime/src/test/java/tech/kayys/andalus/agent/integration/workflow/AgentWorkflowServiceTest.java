package tech.kayys.andalus.agent.integration.workflow;

import io.smallrye.mutiny.Uni;
import org.junit.jupiter.api.Test;
import tech.kayys.andalus.agent.spi.WorkflowBackend;
import tech.kayys.andalus.agent.spi.WorkflowTypes.*;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentWorkflowServiceTest {

    @Test
    void createAndStartUsesTheBackendCreatedRunIdentifier() {
        RecordingBackend backend = new RecordingBackend();
        AgentWorkflowService service = new AgentWorkflowService(backend);

        RunResponse response = service.createAndStart(
                "workflow-a", "tenant-a", "correlation-a", Map.of("input", "value"))
                .await().indefinitely();

        assertThat(backend.createdRequest.workflowId()).isEqualTo("workflow-a");
        assertThat(backend.createdRequest.tenantId()).isEqualTo("tenant-a");
        assertThat(backend.createdRequest.runId()).isEqualTo("correlation-a");
        assertThat(backend.startedRunId).isEqualTo(new WorkflowRunId("created-run"));
        assertThat(response.runId()).isEqualTo(new WorkflowRunId("created-run"));
    }

    @Test
    void keepsExecutionInputsSeparateFromRunMetadata() {
        RecordingBackend backend = new RecordingBackend();
        AgentWorkflowService service = new AgentWorkflowService(backend);

        service.create(
                "workflow-a",
                "tenant-a",
                "correlation-a",
                Map.of("prompt", "hello"),
                Map.of("agentId", "agent-a"))
                .await().indefinitely();

        assertThat(backend.createdRequest.inputs()).containsEntry("prompt", "hello");
        assertThat(backend.createdRequest.metadata()).containsEntry("agentId", "agent-a");
        assertThat(backend.createdRequest.inputs()).doesNotContainKey("agentId");
        assertThat(backend.createdRequest.metadata()).doesNotContainKey("prompt");
    }

    @Test
    void legacyCreateRequestBuilderStillTreatsMetadataAsExecutionInputs() {
        CreateRunRequest legacy = CreateRunRequest.builder()
                .workflowId("workflow-a")
                .metadata(Map.of("prompt", "legacy"))
                .build();

        assertThat(legacy.inputs()).containsEntry("prompt", "legacy");
        assertThat(legacy.metadata()).isEmpty();

        CreateRunRequest separated = CreateRunRequest.builder()
                .workflowId("workflow-a")
                .inputs(Map.of("prompt", "new"))
                .runMetadata(Map.of("agentId", "agent-a"))
                .build();

        assertThat(separated.inputs()).containsEntry("prompt", "new");
        assertThat(separated.metadata()).containsEntry("agentId", "agent-a");
    }

    @Test
    void createRequiresExplicitTenantAndWorkflowIdentifiers() {
        AgentWorkflowService service = new AgentWorkflowService(new RecordingBackend());

        assertThatThrownBy(() -> service.create("workflow-a", " ", null, Map.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("tenantId");

        assertThatThrownBy(() -> service.create(" ", "tenant-a", null, Map.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("workflowId");
    }

    private static final class RecordingBackend implements WorkflowBackend {
        private CreateRunRequest createdRequest;
        private WorkflowRunId startedRunId;

        @Override public String name() { return "recording"; }
        @Override public String version() { return "test"; }

        @Override
        public Uni<WorkflowRun> createRun(CreateRunRequest request) {
            createdRequest = request;
            WorkflowRunId id = new WorkflowRunId("created-run");
            RunStatus status = new RunStatus(id, "CREATED", 0, 1, 0, null, null);
            return Uni.createFrom().item(new WorkflowRun(
                    id, request.workflowId(), request.tenantId(), Instant.EPOCH, status, request.metadata()));
        }

        @Override
        public Uni<RunResponse> startRun(WorkflowRunId runId, Map<String, Object> inputs) {
            startedRunId = runId;
            RunStatus status = new RunStatus(runId, "RUNNING", 0, 1, 0, Instant.EPOCH, null);
            return Uni.createFrom().item(new RunResponse(runId, "workflow-a", status, Map.of(), null, 0, null));
        }

        @Override public Uni<RunResponse> suspendRun(WorkflowRunId id) { return unsupported(); }
        @Override public Uni<RunResponse> resumeRun(WorkflowRunId id, Map<String, Object> inputs) { return unsupported(); }
        @Override public Uni<RunResponse> cancelRun(WorkflowRunId id, String reason) { return unsupported(); }
        @Override public Uni<RunResponse> signalRun(WorkflowRunId id, Signal signal) { return unsupported(); }
        @Override public Uni<RunHistory> getRunHistory(WorkflowRunId id) { return unsupported(); }
        @Override public Uni<RunStatus> getRunStatus(WorkflowRunId id) { return unsupported(); }
        @Override public Uni<List<WorkflowRun>> listRuns(String tenantId, int limit) { return unsupported(); }
        @Override public boolean isHealthy() { return true; }
        @Override public WorkflowCapabilities capabilities() {
            return new WorkflowCapabilities(false, false, false, false, 0, List.of());
        }

        private static <T> Uni<T> unsupported() {
            return Uni.createFrom().failure(new UnsupportedOperationException("not used by this test"));
        }
    }
}
