package tech.kayys.andalus.agent.backend.gamelan;

import io.smallrye.mutiny.Uni;
import org.junit.jupiter.api.Test;
import tech.kayys.gamelan.engine.run.RunResponse;
import tech.kayys.gamelan.engine.execution.ExecutionHistory;
import tech.kayys.gamelan.engine.execution.ExecutionError;
import tech.kayys.gamelan.engine.workflow.WorkflowId;
import tech.kayys.gamelan.sdk.client.GamelanClient;
import tech.kayys.gamelan.sdk.client.GamelanClientConfig;
import tech.kayys.gamelan.sdk.client.CreateRunBuilder;
import tech.kayys.gamelan.sdk.client.QueryRunsBuilder;
import tech.kayys.gamelan.sdk.client.TransportType;
import tech.kayys.gamelan.sdk.client.WorkflowRunOperations;
import tech.kayys.andalus.agent.spi.WorkflowTypes.WorkflowRunId;

import java.time.Instant;
import java.util.Map;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class GamelanBackendAdapterTest {

    @Test
    void createsRunWithDistinctInputsAndStringMetadataLabels() {
        GamelanClient client = mock(GamelanClient.class);
        WorkflowRunOperations runs = mock(WorkflowRunOperations.class);
        CreateRunBuilder create = mock(CreateRunBuilder.class);
        GamelanClientConfig config = GamelanClientConfig.builder()
                .endpoint("http://localhost:8080")
                .tenantId("tenant-a")
                .transport(TransportType.LOCAL)
                .build();
        RunResponse sdkResponse = RunResponse.builder()
                .runId("run-create")
                .workflowId("workflow.create")
                .status("CREATED")
                .build();

        when(client.config()).thenReturn(config);
        when(client.runs()).thenReturn(runs);
        when(runs.create("workflow.create")).thenReturn(create);
        when(create.inputs(Map.of("prompt", "hello"))).thenReturn(create);
        when(create.correlationId("correlation-a")).thenReturn(create);
        when(create.label("tenantId", "tenant-a")).thenReturn(create);
        when(create.labels(Map.of("agentId", "agent-a"))).thenReturn(create);
        when(create.execute()).thenReturn(Uni.createFrom().item(sdkResponse));

        GamelanBackendAdapter adapter = new GamelanBackendAdapter(client);
        var result = adapter.createRun(new tech.kayys.andalus.agent.spi.WorkflowTypes.CreateRunRequest(
                "workflow.create",
                "tenant-a",
                "correlation-a",
                Map.of("prompt", "hello"),
                Map.of("agentId", "agent-a")))
                .await().indefinitely();

        assertThat(result.workflowId()).isEqualTo("workflow.create");
        verify(create).inputs(Map.of("prompt", "hello"));
        verify(create).labels(Map.of("agentId", "agent-a"));
        adapter.shutdown();
    }

    @Test
    void rejectsNonStringGamelanMetadataInsteadOfStringifyingIt() {
        GamelanClient client = mock(GamelanClient.class);
        GamelanBackendAdapter adapter = new GamelanBackendAdapter(client);

        assertThatThrownBy(() -> adapter.createRun(
                new tech.kayys.andalus.agent.spi.WorkflowTypes.CreateRunRequest(
                        "workflow.create",
                        "tenant-a",
                        null,
                        Map.of("prompt", "hello"),
                        Map.of("priority", 3)))
                .await().indefinitely())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("string-valued");

        // Metadata validation happens before invoking the Gamelan SDK.
        org.mockito.Mockito.verify(client, org.mockito.Mockito.never()).runs();
        adapter.shutdown();
    }

    @Test
    void rejectsNullGamelanMetadataInsteadOfSilentlyDroppingIt() {
        GamelanClient client = mock(GamelanClient.class);
        GamelanBackendAdapter adapter = new GamelanBackendAdapter(client);

        assertThatThrownBy(() -> adapter.createRun(
                new tech.kayys.andalus.agent.spi.WorkflowTypes.CreateRunRequest(
                        "workflow.create",
                        "tenant-a",
                        null,
                        Map.of(),
                        java.util.Collections.singletonMap("agentId", null)))
                .await().indefinitely())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("must not be null");

        org.mockito.Mockito.verify(client, org.mockito.Mockito.never()).runs();
        adapter.shutdown();
    }

    @Test
    void rejectsRunCreationWhenAuthenticatedTenantDoesNotMatchConfiguredClient() {
        GamelanClient client = mock(GamelanClient.class);
        GamelanClientConfig config = GamelanClientConfig.builder()
                .endpoint("http://localhost:8080")
                .tenantId("tenant-a")
                .transport(TransportType.LOCAL)
                .build();
        when(client.config()).thenReturn(config);

        GamelanBackendAdapter adapter = new GamelanBackendAdapter(client);
        assertThatThrownBy(() -> adapter.createRun(
                new tech.kayys.andalus.agent.spi.WorkflowTypes.CreateRunRequest(
                        "workflow.create", "tenant-b", null, Map.of(), Map.of()))
                .await().indefinitely())
                .isInstanceOf(SecurityException.class)
                .hasMessageContaining("does not match");
        org.mockito.Mockito.verify(client, org.mockito.Mockito.never()).runs();
        adapter.shutdown();
    }

    @Test
    void rejectsEveryTenantBoundRunOperationWhenClientTenantDiffers() {
        GamelanClient client = mock(GamelanClient.class);
        GamelanClientConfig config = GamelanClientConfig.builder()
                .endpoint("http://localhost:8080")
                .tenantId("tenant-a")
                .transport(TransportType.LOCAL)
                .build();
        when(client.config()).thenReturn(config);

        GamelanBackendAdapter adapter = new GamelanBackendAdapter(client);
        WorkflowRunId runId = new WorkflowRunId("run-tenant-bound");
        var signal = new tech.kayys.andalus.agent.spi.WorkflowTypes.Signal("approve", Map.of());

        assertThatThrownBy(() -> adapter.startRun("tenant-b", runId, Map.of()).await().indefinitely())
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> adapter.suspendRun("tenant-b", runId, "maintenance").await().indefinitely())
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> adapter.resumeRun("tenant-b", runId, Map.of()).await().indefinitely())
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> adapter.cancelRun("tenant-b", runId, "requested").await().indefinitely())
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> adapter.signalRun("tenant-b", runId, signal).await().indefinitely())
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> adapter.getRunStatus("tenant-b", runId).await().indefinitely())
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> adapter.getRunHistory("tenant-b", runId).await().indefinitely())
                .isInstanceOf(SecurityException.class);

        org.mockito.Mockito.verify(client, org.mockito.Mockito.never()).runs();
        adapter.shutdown();
    }

    @Test
    void healthReportsAdapterLifecycleReadinessWithoutClaimingRemoteReachability() {
        GamelanClient client = mock(GamelanClient.class);
        GamelanBackendAdapter adapter = new GamelanBackendAdapter(client);

        assertThat(adapter.isHealthy()).isFalse();

        adapter.initialize(Map.of());
        assertThat(adapter.isHealthy()).isTrue();

        adapter.shutdown();
        assertThat(adapter.isHealthy()).isFalse();

        // The SDK has no health-probe API; readiness must not trigger a run query.
        verify(client, org.mockito.Mockito.never()).runs();
    }

    @Test
    void mapsStartedRunResponseAndSdkCapabilities() {
        GamelanClient client = mock(GamelanClient.class);
        WorkflowRunOperations runs = mock(WorkflowRunOperations.class);
        GamelanClientConfig config = GamelanClientConfig.builder()
                .endpoint("http://localhost:8080")
                .tenantId("tenant-a")
                .transport(TransportType.LOCAL)
                .build();
        Instant startedAt = Instant.parse("2026-05-26T01:02:03Z");
        Instant completedAt = Instant.parse("2026-05-26T01:02:45Z");
        RunResponse sdkResponse = RunResponse.builder()
                .runId("run-1")
                .workflowId("workflow.alpha")
                .status("running")
                .startedAt(startedAt)
                .completedAt(completedAt)
                .durationMs(42L)
                .nodesExecuted(2)
                .nodesTotal(5)
                .outputs(Map.of("ok", true))
                .build();

        when(client.config()).thenReturn(config);
        when(client.runs()).thenReturn(runs);
        when(runs.start("run-1")).thenReturn(Uni.createFrom().item(sdkResponse));

        GamelanBackendAdapter adapter = new GamelanBackendAdapter(client);

        var result = adapter.startRun("tenant-a", new WorkflowRunId("run-1"), Map.of()).await().indefinitely();

        assertThat(result.runId()).isEqualTo(new WorkflowRunId("run-1"));
        assertThat(result.workflowId()).isEqualTo("workflow.alpha");
        assertThat(result.outputs()).containsEntry("ok", true);
        assertThat(result.durationMs()).isEqualTo(42);
        assertThat(result.updatedAt()).isNull(); // Gamelan does not expose an updatedAt field.
        assertThat(result.status().state()).isEqualTo("running");
        assertThat(result.status().currentStep()).isEqualTo(2);
        assertThat(result.status().totalSteps()).isEqualTo(5);
        assertThat(result.status().startedAt()).isEqualTo(startedAt);
        assertThat(adapter.capabilities().supportedTransports()).containsExactly("LOCAL");
        assertThat(adapter.capabilities().maxConcurrentRuns()).isZero();

        adapter.shutdown();

        verify(client).close();
    }

    @Test
    void cancelRunReturnsTheAuthoritativeUpdatedRunResponse() {
        GamelanClient client = mock(GamelanClient.class);
        WorkflowRunOperations runs = mock(WorkflowRunOperations.class);
        GamelanClientConfig config = GamelanClientConfig.builder()
                .endpoint("http://localhost:8080")
                .tenantId("tenant-a")
                .transport(TransportType.LOCAL)
                .build();
        RunResponse updated = RunResponse.builder()
                .runId("run-cancel")
                .workflowId("workflow.cancel")
                .status("CANCELLED")
                .errorMessage("requested cancellation")
                .outputs(Map.of("checkpoint", "saved"))
                .build();

        when(client.config()).thenReturn(config);
        when(client.runs()).thenReturn(runs);
        when(runs.cancel("run-cancel", "requested cancellation"))
                .thenReturn(Uni.createFrom().voidItem());
        when(runs.get("run-cancel")).thenReturn(Uni.createFrom().item(updated));

        GamelanBackendAdapter adapter = new GamelanBackendAdapter(client);
        var result = adapter.cancelRun(new WorkflowRunId("run-cancel"), "requested cancellation")
                .await().indefinitely();

        assertThat(result.workflowId()).isEqualTo("workflow.cancel");
        assertThat(result.status().state()).isEqualTo("CANCELLED");
        assertThat(result.error()).isEqualTo("requested cancellation");
        assertThat(result.outputs()).containsEntry("checkpoint", "saved");
        verify(runs).get("run-cancel");
        adapter.shutdown();
    }

    @Test
    void signalRunReturnsTheAuthoritativeUpdatedRunResponse() {
        GamelanClient client = mock(GamelanClient.class);
        WorkflowRunOperations runs = mock(WorkflowRunOperations.class);
        tech.kayys.gamelan.sdk.client.SignalBuilder signalBuilder =
                mock(tech.kayys.gamelan.sdk.client.SignalBuilder.class);
        GamelanClientConfig config = GamelanClientConfig.builder()
                .endpoint("http://localhost:8080")
                .tenantId("tenant-a")
                .transport(TransportType.LOCAL)
                .build();
        RunResponse updated = RunResponse.builder()
                .runId("run-signal")
                .workflowId("workflow.signal")
                .status("RUNNING")
                .outputs(Map.of("signalAccepted", true))
                .build();

        when(client.config()).thenReturn(config);
        when(client.runs()).thenReturn(runs);
        when(runs.signal("run-signal")).thenReturn(signalBuilder);
        when(signalBuilder.name("approval")).thenReturn(signalBuilder);
        when(signalBuilder.payload(Map.of("approved", true))).thenReturn(signalBuilder);
        when(signalBuilder.execute()).thenReturn(Uni.createFrom().voidItem());
        when(runs.get("run-signal")).thenReturn(Uni.createFrom().item(updated));

        GamelanBackendAdapter adapter = new GamelanBackendAdapter(client);
        var result = adapter.signalRun(
                new WorkflowRunId("run-signal"),
                new tech.kayys.andalus.agent.spi.WorkflowTypes.Signal("approval", Map.of("approved", true)))
                .await().indefinitely();

        assertThat(result.workflowId()).isEqualTo("workflow.signal");
        assertThat(result.status().state()).isEqualTo("RUNNING");
        assertThat(result.outputs()).containsEntry("signalAccepted", true);
        verify(runs).get("run-signal");
        adapter.shutdown();
    }

    @Test
    void listsRunsUsingTheConfiguredTenantScopedSdkQuery() {
        GamelanClient client = mock(GamelanClient.class);
        WorkflowRunOperations runs = mock(WorkflowRunOperations.class);
        QueryRunsBuilder query = mock(QueryRunsBuilder.class);
        GamelanClientConfig config = GamelanClientConfig.builder()
                .endpoint("http://localhost:8080")
                .tenantId("tenant-a")
                .transport(TransportType.LOCAL)
                .build();
        RunResponse sdkResponse = RunResponse.builder()
                .runId("run-2")
                .workflowId("workflow.beta")
                .status("RUNNING")
                .createdAt(Instant.parse("2026-05-26T01:02:03Z"))
                .nodesExecuted(1)
                .nodesTotal(3)
                .build();

        when(client.config()).thenReturn(config);
        when(client.runs()).thenReturn(runs);
        when(runs.query()).thenReturn(query);
        when(query.page(0)).thenReturn(query);
        when(query.size(25)).thenReturn(query);
        when(query.execute()).thenReturn(Uni.createFrom().item(List.of(sdkResponse)));

        GamelanBackendAdapter adapter = new GamelanBackendAdapter(client);
        var result = adapter.listRuns("tenant-a", 25).await().indefinitely();

        assertThat(result).hasSize(1);
        assertThat(result.get(0).runId()).isEqualTo(new WorkflowRunId("run-2"));
        assertThat(result.get(0).workflowId()).isEqualTo("workflow.beta");
        assertThat(result.get(0).tenantId()).isEqualTo("tenant-a");

        adapter.shutdown();

        verify(query).size(25);
    }

    @Test
    void preservesRunLabelsAsBackendNeutralMetadataWhenListingRuns() {
        GamelanClient client = mock(GamelanClient.class);
        WorkflowRunOperations runs = mock(WorkflowRunOperations.class);
        QueryRunsBuilder query = mock(QueryRunsBuilder.class);
        GamelanClientConfig config = GamelanClientConfig.builder()
                .endpoint("http://localhost:8080")
                .tenantId("tenant-a")
                .transport(TransportType.LOCAL)
                .build();
        RunResponse sdkResponse = mock(RunResponse.class);

        when(sdkResponse.getRunId()).thenReturn("run-agent");
        when(sdkResponse.getWorkflowId()).thenReturn("workflow.agent");
        when(sdkResponse.getStatus()).thenReturn("COMPLETED");
        when(sdkResponse.getLabels()).thenReturn(Map.of(
                "agentId", "agent-a",
                "initiatedBy", "agent-runtime"));

        when(client.config()).thenReturn(config);
        when(client.runs()).thenReturn(runs);
        when(runs.query()).thenReturn(query);
        when(query.page(0)).thenReturn(query);
        when(query.size(25)).thenReturn(query);
        when(query.execute()).thenReturn(Uni.createFrom().item(List.of(sdkResponse)));

        GamelanBackendAdapter adapter = new GamelanBackendAdapter(client);
        var result = adapter.listRuns("tenant-a", 25).await().indefinitely();

        assertThat(result).hasSize(1);
        assertThat(result.get(0).metadata())
                .containsEntry("agentId", "agent-a")
                .containsEntry("initiatedBy", "agent-runtime");

        adapter.shutdown();
    }

    @Test
    void listsRequestedPageUsingTenantScopedSdkQuery() {
        GamelanClient client = mock(GamelanClient.class);
        WorkflowRunOperations runs = mock(WorkflowRunOperations.class);
        QueryRunsBuilder query = mock(QueryRunsBuilder.class);
        GamelanClientConfig config = GamelanClientConfig.builder()
                .endpoint("http://localhost:8080")
                .tenantId("tenant-a")
                .transport(TransportType.LOCAL)
                .build();
        RunResponse sdkResponse = RunResponse.builder()
                .runId("run-page-2")
                .workflowId("workflow.page")
                .status("RUNNING")
                .build();

        when(client.config()).thenReturn(config);
        when(client.runs()).thenReturn(runs);
        when(runs.query()).thenReturn(query);
        when(query.page(2)).thenReturn(query);
        when(query.size(10)).thenReturn(query);
        when(query.execute()).thenReturn(Uni.createFrom().item(List.of(sdkResponse)));

        GamelanBackendAdapter adapter = new GamelanBackendAdapter(client);
        var result = adapter.listRuns("tenant-a", 2, 10).await().indefinitely();

        assertThat(result).hasSize(1);
        assertThat(result.get(0).runId()).isEqualTo(new WorkflowRunId("run-page-2"));
        verify(query).page(2);
        verify(query).size(10);
        adapter.shutdown();
    }

    @Test
    void rejectsNegativePageBeforeCallingTheSdk() {
        GamelanClient client = mock(GamelanClient.class);
        GamelanClientConfig config = GamelanClientConfig.builder()
                .endpoint("http://localhost:8080")
                .tenantId("tenant-a")
                .transport(TransportType.LOCAL)
                .build();
        when(client.config()).thenReturn(config);

        GamelanBackendAdapter adapter = new GamelanBackendAdapter(client);

        assertThatThrownBy(() -> adapter.listRuns("tenant-a", -1, 10).await().indefinitely())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("page must not be negative");

        adapter.shutdown();
    }

    @Test
    void countsActiveRunsUsingTheConfiguredTenantScopedSdkOperation() {
        GamelanClient client = mock(GamelanClient.class);
        WorkflowRunOperations runs = mock(WorkflowRunOperations.class);
        GamelanClientConfig config = GamelanClientConfig.builder()
                .endpoint("http://localhost:8080")
                .tenantId("tenant-a")
                .transport(TransportType.LOCAL)
                .build();

        when(client.config()).thenReturn(config);
        when(client.runs()).thenReturn(runs);
        when(runs.getActiveCount()).thenReturn(Uni.createFrom().item(7L));

        GamelanBackendAdapter adapter = new GamelanBackendAdapter(client);
        Long count = adapter.countActiveRuns("tenant-a").await().indefinitely();

        assertThat(count).isEqualTo(7L);
        verify(runs).getActiveCount();
        adapter.shutdown();
    }

    @Test
    void rejectsActiveRunCountForTenantDifferentFromConfiguredClient() {
        GamelanClient client = mock(GamelanClient.class);
        GamelanClientConfig config = GamelanClientConfig.builder()
                .endpoint("http://localhost:8080")
                .tenantId("tenant-a")
                .transport(TransportType.LOCAL)
                .build();
        when(client.config()).thenReturn(config);

        GamelanBackendAdapter adapter = new GamelanBackendAdapter(client);
        assertThatThrownBy(() -> adapter.countActiveRuns("tenant-b").await().indefinitely())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("does not match");
        adapter.shutdown();
    }

    @Test
    void rejectsRunListingForTenantDifferentFromConfiguredClient() {
        GamelanClient client = mock(GamelanClient.class);
        GamelanClientConfig config = GamelanClientConfig.builder()
                .endpoint("http://localhost:8080")
                .tenantId("tenant-a")
                .transport(TransportType.LOCAL)
                .build();
        when(client.config()).thenReturn(config);

        GamelanBackendAdapter adapter = new GamelanBackendAdapter(client);

        assertThatThrownBy(() -> adapter.listRuns("tenant-b", 25).await().indefinitely())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("does not match");

        adapter.shutdown();
    }

    @Test
    void rejectsStartInputOverridesInsteadOfSilentlyIgnoringThem() {
        GamelanClient client = mock(GamelanClient.class);
        GamelanClientConfig config = GamelanClientConfig.builder()
                .endpoint("http://localhost:8080")
                .tenantId("tenant-a")
                .transport(TransportType.LOCAL)
                .build();
        when(client.config()).thenReturn(config);

        GamelanBackendAdapter adapter = new GamelanBackendAdapter(client);

        assertThatThrownBy(() -> adapter.startRun(
                new WorkflowRunId("run-start-inputs"),
                Map.of("approval", true)).await().indefinitely())
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessageContaining("cannot apply input overrides");

        adapter.shutdown();
    }

    @Test
    void preservesMissingSdkTimestampsAsUnknownInsteadOfInventingCurrentTime() {
        GamelanClient client = mock(GamelanClient.class);
        WorkflowRunOperations runs = mock(WorkflowRunOperations.class);
        GamelanClientConfig config = GamelanClientConfig.builder()
                .endpoint("http://localhost:8080")
                .tenantId("tenant-a")
                .transport(TransportType.LOCAL)
                .build();
        RunResponse sdkResponse = RunResponse.builder()
                .runId("run-without-times")
                .workflowId("workflow.timestamps")
                .status("CREATED")
                .build();

        when(client.config()).thenReturn(config);
        when(client.runs()).thenReturn(runs);
        when(runs.start("run-without-times")).thenReturn(Uni.createFrom().item(sdkResponse));

        GamelanBackendAdapter adapter = new GamelanBackendAdapter(client);
        var result = adapter.startRun(new WorkflowRunId("run-without-times"), Map.of())
                .await().indefinitely();

        assertThat(result.updatedAt()).isNull();
        assertThat(result.status().startedAt()).isNull();
        assertThat(result.status().completedAt()).isNull();
        adapter.shutdown();
    }

    @Test
    void preservesHistoryEventMetadataAndUsesRecordedNodeStatistics() {
        GamelanClient client = mock(GamelanClient.class);
        WorkflowRunOperations runs = mock(WorkflowRunOperations.class);
        GamelanClientConfig config = GamelanClientConfig.builder()
                .endpoint("http://localhost:8080")
                .tenantId("tenant-a")
                .transport(TransportType.LOCAL)
                .build();

        ExecutionHistory history = mock(ExecutionHistory.class);
        ExecutionHistory.ExecutionEventHistory event =
                mock(ExecutionHistory.ExecutionEventHistory.class);
        ExecutionHistory.ExecutionStatistics statistics =
                mock(ExecutionHistory.ExecutionStatistics.class);
        ExecutionError error = mock(ExecutionError.class);
        Instant eventTime = Instant.parse("2026-06-01T10:15:30Z");

        when(client.config()).thenReturn(config);
        when(client.runs()).thenReturn(runs);
        when(runs.getHistory("run-history")).thenReturn(Uni.createFrom().item(history));
        when(history.getRunId()).thenReturn(
                new tech.kayys.gamelan.engine.workflow.WorkflowRunId("run-history"));
        when(history.getWorkflowId()).thenReturn(WorkflowId.of("workflow.history"));
        when(history.getEvents()).thenReturn(List.of(event));
        when(history.getStatistics()).thenReturn(statistics);
        when(history.getCreated()).thenReturn(eventTime);
        when(history.getLastUpdated()).thenReturn(eventTime.plusSeconds(10));
        when(history.getTotalDuration()).thenReturn(java.time.Duration.ofSeconds(10));
        when(history.getInputSnapshots()).thenReturn(Map.of(eventTime, Map.of("input", "value")));
        when(history.getOutputSnapshots()).thenReturn(Map.of(eventTime, Map.of("output", "result")));
        when(event.getTimestamp()).thenReturn(eventTime);
        when(event.getEventType()).thenReturn(
                ExecutionHistory.ExecutionEventHistory.ExecutionEventType.NODE_COMPLETED);
        when(event.getSource()).thenReturn("worker-1");
        when(event.getMetadata()).thenReturn(Map.of("nodeId", "node-1", "nodeName", "Validate"));
        when(event.getPayload()).thenReturn(Map.of("attempt", 2, "result", "ok"));
        when(event.getError()).thenReturn(error);
        when(error.getMessage()).thenReturn("diagnostic message");
        when(statistics.getCompletedNodes()).thenReturn(3);
        when(statistics.getTotalNodeExecutions()).thenReturn(5);

        GamelanBackendAdapter adapter = new GamelanBackendAdapter(client);
        var result = adapter.getRunHistory(new WorkflowRunId("run-history"))
                .await().indefinitely();

        assertThat(result.workflowId()).isEqualTo("workflow.history");
        assertThat(result.events()).hasSize(1);
        assertThat(result.events().get(0).timestamp()).isEqualTo(eventTime);
        assertThat(result.events().get(0).eventType()).isEqualTo("NODE_COMPLETED");
        assertThat(result.events().get(0).nodeId()).isEqualTo("node-1");
        assertThat(result.events().get(0).nodeName()).isEqualTo("Validate");
        assertThat(result.events().get(0).data())
                .containsEntry("attempt", 2)
                .containsEntry("nodeId", "node-1")
                .containsEntry("result", "ok");
        assertThat(result.events().get(0).error()).isEqualTo("diagnostic message");
        assertThat(result.finalStatus().currentStep()).isEqualTo(3);
        assertThat(result.finalStatus().totalSteps()).isEqualTo(5);
        assertThat(result.inputs()).containsEntry("input", "value");
        assertThat(result.outputs()).containsEntry("output", "result");

        adapter.shutdown();
    }

}
