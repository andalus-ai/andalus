package tech.kayys.andalus.agent.backend.gamelan;

import io.smallrye.mutiny.Uni;
import org.junit.jupiter.api.Test;
import tech.kayys.gamelan.engine.run.RunResponse;
import tech.kayys.gamelan.sdk.client.GamelanClient;
import tech.kayys.gamelan.sdk.client.GamelanClientConfig;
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

        var result = adapter.startRun(new WorkflowRunId("run-1"), Map.of()).await().indefinitely();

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

}
