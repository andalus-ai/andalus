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
        assertThat(backend.operationTenantId).isEqualTo("tenant-a");
        assertThat(response.runId()).isEqualTo(new WorkflowRunId("created-run"));
    }

    @Test
    void tenantBoundOperationsFailClosedForLegacyBackends() {
        AgentWorkflowService service = new AgentWorkflowService(new LegacyOnlyBackend());
        WorkflowRunId runId = new WorkflowRunId("run-legacy");

        assertThatThrownBy(() -> service.start("tenant-a", runId, Map.of()).await().indefinitely())
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessageContaining("refusing unscoped run-ID access");
        assertThatThrownBy(() -> service.status("tenant-a", runId).await().indefinitely())
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessageContaining("refusing unscoped run-ID access");
    }

    @Test
    void unscopedApplicationOperationsFailClosedWithoutCallingBackend() {
        RecordingBackend backend = new RecordingBackend();
        AgentWorkflowService service = new AgentWorkflowService(backend);
        WorkflowRunId runId = new WorkflowRunId("run-unscoped");

        assertThatThrownBy(() -> service.start(runId, Map.of()).await().indefinitely())
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessageContaining("tenantId");
        assertThatThrownBy(() -> service.status(runId).await().indefinitely())
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessageContaining("tenantId");
        assertThatThrownBy(() -> service.history(runId).await().indefinitely())
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessageContaining("tenantId");

        assertThat(backend.startedRunId).isNull();
        assertThat(backend.operationTenantId).isNull();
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
    void tenantBoundLifecycleOperationsPassTenantToBackend() {
        RecordingBackend backend = new RecordingBackend();
        AgentWorkflowService service = new AgentWorkflowService(backend);
        WorkflowRunId runId = new WorkflowRunId("run-tenant-a");

        service.start("tenant-a", runId, Map.of()).await().indefinitely();
        assertThat(backend.operationTenantId).isEqualTo("tenant-a");
        service.suspend("tenant-a", runId, "maintenance").await().indefinitely();
        assertThat(backend.operationTenantId).isEqualTo("tenant-a");
        service.resume("tenant-a", runId, Map.of()).await().indefinitely();
        assertThat(backend.operationTenantId).isEqualTo("tenant-a");
        service.cancel("tenant-a", runId, "requested").await().indefinitely();
        assertThat(backend.operationTenantId).isEqualTo("tenant-a");
        service.signal("tenant-a", runId, new Signal("approve", Map.of())).await().indefinitely();
        assertThat(backend.operationTenantId).isEqualTo("tenant-a");
        service.status("tenant-a", runId).await().indefinitely();
        assertThat(backend.operationTenantId).isEqualTo("tenant-a");
        service.history("tenant-a", runId).await().indefinitely();
        assertThat(backend.operationTenantId).isEqualTo("tenant-a");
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

    private static final class LegacyOnlyBackend implements WorkflowBackend {
        @Override public String name() { return "legacy-only"; }
        @Override public String version() { return "test"; }
        @Override public Uni<WorkflowRun> createRun(CreateRunRequest request) { return unsupported(); }
        @Override public Uni<RunResponse> startRun(WorkflowRunId id, Map<String, Object> inputs) { return unsupported(); }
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
            return Uni.createFrom().failure(new UnsupportedOperationException("legacy operation not used"));
        }
    }

    private static final class RecordingBackend implements WorkflowBackend {
        private CreateRunRequest createdRequest;
        private WorkflowRunId startedRunId;
        private String operationTenantId;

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

        @Override
        public Uni<RunResponse> startRun(String tenantId, WorkflowRunId runId, Map<String, Object> inputs) {
            operationTenantId = tenantId;
            return startRun(runId, inputs);
        }

        @Override
        public Uni<RunResponse> suspendRun(String tenantId, WorkflowRunId runId, String reason) {
            operationTenantId = tenantId;
            return response(runId, "SUSPENDED");
        }

        @Override
        public Uni<RunResponse> resumeRun(String tenantId, WorkflowRunId runId, Map<String, Object> inputs) {
            operationTenantId = tenantId;
            return response(runId, "RUNNING");
        }

        @Override
        public Uni<RunResponse> cancelRun(String tenantId, WorkflowRunId runId, String reason) {
            operationTenantId = tenantId;
            return response(runId, "CANCELLED");
        }

        @Override
        public Uni<RunResponse> signalRun(String tenantId, WorkflowRunId runId, Signal signal) {
            operationTenantId = tenantId;
            return response(runId, "RUNNING");
        }

        @Override
        public Uni<RunHistory> getRunHistory(String tenantId, WorkflowRunId runId) {
            operationTenantId = tenantId;
            return Uni.createFrom().item(new RunHistory(runId, "workflow-a", List.of(), Map.of(), Map.of(),
                    new RunStatus(runId, "COMPLETED", 1, 1, 0, null, null)));
        }

        @Override
        public Uni<RunStatus> getRunStatus(String tenantId, WorkflowRunId runId) {
            operationTenantId = tenantId;
            return Uni.createFrom().item(new RunStatus(runId, "RUNNING", 1, 1, 5, null, null));
        }

        private Uni<RunResponse> response(WorkflowRunId runId, String state) {
            RunStatus status = new RunStatus(runId, state, 1, 1, 5, null, null);
            return Uni.createFrom().item(new RunResponse(runId, "workflow-a", status, Map.of(), null, 5, null));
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
