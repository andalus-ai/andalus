package tech.kayys.andalus.execution;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import tech.kayys.andalus.agent.AgentContext;
import tech.kayys.andalus.execution.snapshot.AgentContextCheckpointCodec;
import tech.kayys.andalus.execution.snapshot.AgentMessageCheckpointCodec;
import tech.kayys.andalus.execution.snapshot.ArtifactCheckpointCodec;
import tech.kayys.andalus.execution.snapshot.CheckpointValueCodec;
import tech.kayys.andalus.execution.snapshot.ContextDataCheckpointCodec;
import tech.kayys.andalus.execution.snapshot.ExecutionCheckpointEnvelopeCodec;
import tech.kayys.andalus.execution.snapshot.OutputResultCheckpointCodec;

class EncodedExecutionCheckpointStoreTest {

    @Test
    void persistsOnlyEncodedValuesAndRehydratesDomainCheckpoints() {
        CheckpointValueCodec values = new CheckpointValueCodec();
        ArtifactCheckpointCodec artifacts = new ArtifactCheckpointCodec(values);
        AgentContextCheckpointCodec contexts = new AgentContextCheckpointCodec(
                values, artifacts,
                new AgentMessageCheckpointCodec(values, artifacts),
                new ContextDataCheckpointCodec(values),
                new OutputResultCheckpointCodec(values, artifacts));
        ExecutionCheckpointEnvelopeCodec codec = new ExecutionCheckpointEnvelopeCodec(contexts, values);
        InMemoryValueStore repository = new InMemoryValueStore();
        EncodedExecutionCheckpointStore store = new EncodedExecutionCheckpointStore(repository, codec);

        ExecutionCheckpoint first = ExecutionCheckpoint.of(
                "execution-1", ExecutionStatus.RUNNING, ExecutionPhase.INFERENCE, 1, 2,
                AgentContext.builder().sessionId("session-1").build(),
                Map.of("tenantId", "tenant-1", "principalType", "USER"));
        ExecutionCheckpoint second = ExecutionCheckpoint.of(
                "execution-1", ExecutionStatus.PAUSED, ExecutionPhase.TOOL, 1, 3,
                AgentContext.builder().sessionId("session-1").build(),
                Map.of("tenantId", "tenant-1", "principalType", "USER"));

        store.save(first);
        store.save(second);

        assertThat(repository.raw).allMatch(value -> value instanceof
                ExecutionCheckpointEnvelopeCodec.ExecutionCheckpointValue);
        assertThat(store.load("execution-1")).get()
                .extracting(ExecutionCheckpoint::checkpointId).isEqualTo(second.checkpointId());
        assertThat(store.load("execution-1", first.checkpointId())).get()
                .extracting(ExecutionCheckpoint::checkpointId).isEqualTo(first.checkpointId());
        assertThat(store.history("execution-1"))
                .extracting(ExecutionCheckpoint::checkpointId)
                .containsExactly(first.checkpointId(), second.checkpointId());

        store.delete("execution-1");
        assertThat(store.load("execution-1")).isEmpty();
        assertThat(store.history("execution-1")).isEmpty();
    }

    @Test
    void persistsAndRestoresAgentContinuationMetadataThroughTheEncodedStore() {
        CheckpointValueCodec values = new CheckpointValueCodec();
        ArtifactCheckpointCodec artifacts = new ArtifactCheckpointCodec(values);
        AgentContextCheckpointCodec contexts = new AgentContextCheckpointCodec(
                values, artifacts,
                new AgentMessageCheckpointCodec(values, artifacts),
                new ContextDataCheckpointCodec(values),
                new OutputResultCheckpointCodec(values, artifacts));
        ExecutionCheckpointEnvelopeCodec codec = new ExecutionCheckpointEnvelopeCodec(contexts, values);
        InMemoryValueStore repository = new InMemoryValueStore();
        EncodedExecutionCheckpointStore store = new EncodedExecutionCheckpointStore(repository, codec);

        AgentContinuationSnapshot continuation = new AgentContinuationSnapshot(
                AgentContinuationSnapshot.SCHEMA_VERSION,
                "execution-continuation", "tenant-1", "subject-1", "USER",
                "agent-1", "logical-agent-1", "resource-agent-1",
                "revision-7", "a".repeat(64), "invocation-3",
                Map.of("prompt", "continue", "options", Map.of("temperature", 0.3)),
                new AgentContinuationSnapshot.ExecutionBudgetSnapshot(20, 12000, 3000, null),
                new AgentContinuationSnapshot.ReactCursor(
                        4, 2, AgentContinuationSnapshot.SafePoint.AFTER_TOOL_RESULT, null),
                new AgentContinuationSnapshot.ProviderModelReference(
                        "provider-1", "model-1", "provider-config-2", "b".repeat(64)),
                List.of(new AgentContinuationSnapshot.ToolReference(
                        "lookup", "tool-revision-5", "c".repeat(64))));
        ExecutionCheckpoint checkpoint = ExecutionCheckpoint.of(
                "execution-continuation", ExecutionStatus.PAUSED, ExecutionPhase.TOOL,
                2, 4, AgentContext.builder().tenantId("tenant-1").sessionId("session-1").build(),
                Map.of(
                        "tenantId", "tenant-1",
                        "agentId", "agent-1",
                        AgentContinuationSnapshot.LOGICAL_AGENT_ID_METADATA_KEY, "logical-agent-1",
                        AgentContinuationSnapshot.DEFINITION_RESOURCE_ID_METADATA_KEY, "resource-agent-1",
                        "principalType", "USER",
                        "principalId", "subject-1",
                        AgentContinuationSnapshot.REACT_CURSOR_METADATA_KEY,
                                continuation.cursor().toMetadataValue(),
                        AgentContinuationSnapshot.METADATA_KEY,
                                continuation.toMetadataValue()));

        continuation.validateAgainst(checkpoint);
        store.save("tenant-1", checkpoint);

        ExecutionCheckpoint restored = store.load("tenant-1", "execution-continuation").orElseThrow();
        AgentContinuationSnapshot restoredContinuation =
                AgentContinuationSnapshot.fromMetadata(restored.metadata()).orElseThrow();

        assertThat(repository.raw).hasSize(1);
        assertThat(repository.raw.get(0)).isInstanceOf(ExecutionCheckpointEnvelopeCodec.ExecutionCheckpointValue.class);
        assertThat(restoredContinuation).isEqualTo(continuation);
        assertThat(restoredContinuation.executionId()).isEqualTo(restored.executionId());
        assertThat(restored.status()).isEqualTo(ExecutionStatus.PAUSED);
        assertThat(restoredContinuation.normalizedInvocation().get("options"))
                .isEqualTo(Map.of("temperature", new java.math.BigDecimal("0.3")));
    }

    @Test
    void rejectsContinuationMetadataAttachedToAnotherExecutionCheckpoint() {
        AgentContinuationSnapshot continuation = new AgentContinuationSnapshot(
                AgentContinuationSnapshot.SCHEMA_VERSION,
                "execution-original", "tenant-1", "subject-1", "USER",
                "agent-1", "logical-agent-1", "resource-agent-1",
                "revision-7", "a".repeat(64), "invocation-3", Map.of(),
                new AgentContinuationSnapshot.ExecutionBudgetSnapshot(20, 12000, 3000, null),
                new AgentContinuationSnapshot.ReactCursor(
                        0, 0, AgentContinuationSnapshot.SafePoint.BETWEEN_MODEL_AND_TOOL, null),
                new AgentContinuationSnapshot.ProviderModelReference(
                        "provider-1", "model-1", "provider-config-2", "b".repeat(64)), List.of());
        ExecutionCheckpoint otherExecution = ExecutionCheckpoint.of(
                "execution-other", ExecutionStatus.PAUSED, ExecutionPhase.TOOL,
                1, 0, AgentContext.builder().build());

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> continuation.validateAgainst(otherExecution))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("does not match lifecycle checkpoint");
    }

    private static final class InMemoryValueStore implements ExecutionCheckpointValueStore {
        private final Map<ExecutionKey, List<ExecutionCheckpointEnvelopeCodec.ExecutionCheckpointValue>> data =
                new HashMap<>();
        private final List<Object> raw = new ArrayList<>();

        @Override
        public void save(ExecutionCheckpointEnvelopeCodec.ExecutionCheckpointValue checkpoint) {
            save(ExecutionCheckpointStore.LEGACY_TENANT_ID, checkpoint);
        }

        @Override
        public void save(
                String tenantId, ExecutionCheckpointEnvelopeCodec.ExecutionCheckpointValue checkpoint) {
            raw.add(checkpoint);
            data.computeIfAbsent(new ExecutionKey(tenantId, checkpoint.executionId()),
                    ignored -> new ArrayList<>()).add(checkpoint);
        }

        @Override
        public Optional<ExecutionCheckpointEnvelopeCodec.ExecutionCheckpointValue> loadLatest(String executionId) {
            return loadLatest(ExecutionCheckpointStore.LEGACY_TENANT_ID, executionId);
        }

        @Override
        public Optional<ExecutionCheckpointEnvelopeCodec.ExecutionCheckpointValue> loadLatest(
                String tenantId, String executionId) {
            List<ExecutionCheckpointEnvelopeCodec.ExecutionCheckpointValue> history =
                    data.get(new ExecutionKey(tenantId, executionId));
            return history == null || history.isEmpty()
                    ? Optional.empty() : Optional.of(history.get(history.size() - 1));
        }

        @Override
        public Optional<ExecutionCheckpointEnvelopeCodec.ExecutionCheckpointValue> load(
                String executionId, String checkpointId) {
            return load(ExecutionCheckpointStore.LEGACY_TENANT_ID, executionId, checkpointId);
        }

        @Override
        public Optional<ExecutionCheckpointEnvelopeCodec.ExecutionCheckpointValue> load(
                String tenantId, String executionId, String checkpointId) {
            return data.getOrDefault(new ExecutionKey(tenantId, executionId), List.of()).stream()
                    .filter(value -> value.checkpointId().equals(checkpointId)).findFirst();
        }

        @Override
        public List<ExecutionCheckpointEnvelopeCodec.ExecutionCheckpointValue> history(String executionId) {
            return history(ExecutionCheckpointStore.LEGACY_TENANT_ID, executionId);
        }

        @Override
        public List<ExecutionCheckpointEnvelopeCodec.ExecutionCheckpointValue> history(
                String tenantId, String executionId) {
            return List.copyOf(data.getOrDefault(new ExecutionKey(tenantId, executionId), List.of()));
        }

        @Override
        public void delete(String executionId) {
            delete(ExecutionCheckpointStore.LEGACY_TENANT_ID, executionId);
        }

        @Override
        public void delete(String tenantId, String executionId) {
            data.remove(new ExecutionKey(tenantId, executionId));
        }

        private record ExecutionKey(String tenantId, String executionId) {
        }
    }
}
