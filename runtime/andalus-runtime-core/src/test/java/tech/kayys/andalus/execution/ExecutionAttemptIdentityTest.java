package tech.kayys.andalus.execution;

import org.junit.jupiter.api.Test;
import tech.kayys.andalus.agent.AgentContext;

import java.time.Instant;
import java.util.Map;
import tech.kayys.andalus.execution.lifecycle.ExecutionSemantics;

import static org.assertj.core.api.Assertions.assertThat;

class ExecutionAttemptIdentityTest {

    private static final AgentContext CONTEXT =
            AgentContext.builder().sessionId("attempt-identity-session").build();

    @Test
    void checkpointsWithinOneAttemptShareIdentity() {
        InMemoryExecutionCheckpointStore checkpoints = new InMemoryExecutionCheckpointStore();
        DefaultExecutionStateStore state = new DefaultExecutionStateStore(null, null, checkpoints);

        ExecutionCheckpoint first = state.checkpoint("execution-1", CONTEXT, Map.of());
        ExecutionCheckpoint second = state.checkpoint("execution-1", CONTEXT, Map.of());

        assertThat(second.attemptId()).isEqualTo(first.attemptId());
        assertThat(second.attempt()).isEqualTo(first.attempt());
    }

    @Test
    void newAttemptReceivesNewIdentity() {
        InMemoryExecutionCheckpointStore checkpoints = new InMemoryExecutionCheckpointStore();
        DefaultExecutionStateStore state = new DefaultExecutionStateStore(null, null, checkpoints);

        ExecutionCheckpoint first = state.checkpoint("execution-1", CONTEXT, Map.of());
        state.incrementAttempt("execution-1");
        ExecutionCheckpoint retry = state.checkpoint("execution-1", CONTEXT, Map.of());

        assertThat(retry.attempt()).isEqualTo(first.attempt() + 1);
        assertThat(retry.attemptId()).isNotEqualTo(first.attemptId());
    }


    @Test
    void reconstructingExecutionHydratesLifecyclePositionAndStableAttemptIdentity() {
        InMemoryExecutionCheckpointStore checkpoints = new InMemoryExecutionCheckpointStore();
        ExecutionAttemptId attemptId = ExecutionAttemptId.of("attempt-restored-4");
        ExecutionCheckpoint persisted = ExecutionCheckpoint.of(
                "execution-restore",
                ExecutionStatus.PAUSED,
                ExecutionPhase.TOOL,
                4,
                attemptId,
                17,
                CONTEXT,
                Map.of());
        checkpoints.save(persisted);

        DefaultAgentExecution execution = new DefaultAgentExecution(
                "execution-restore",
                null,
                CONTEXT,
                ExecutionBudget.fast(),
                null,
                checkpoints,
                null,
                java.util.List.of(),
                null,
                null,
                null,
                null,
                null,
                null,
                null);

        AgentExecutionState restored = execution.stateStore().get("execution-restore");
        assertThat(execution.status()).isEqualTo(ExecutionStatus.PAUSED);
        assertThat(restored.status()).isEqualTo(ExecutionStatus.PAUSED);
        assertThat(restored.phase()).isEqualTo(ExecutionPhase.TOOL);
        assertThat(restored.attempt()).isEqualTo(4);
        assertThat(restored.iteration()).isEqualTo(17);
        assertThat(restored.checkpointId()).isEqualTo(persisted.checkpointId().value());

        ExecutionCheckpoint next = execution.stateStore().checkpoint("execution-restore", CONTEXT, Map.of());
        assertThat(next.attemptId()).isEqualTo(attemptId);
        assertThat(next.attempt()).isEqualTo(4);
        assertThat(next.iteration()).isEqualTo(17);
        assertThat(next.phase()).isEqualTo(ExecutionPhase.TOOL);
        assertThat(next.status()).isEqualTo(ExecutionStatus.PAUSED);
    }

    @Test
    void reconstructingStateStoreReusesLatestIdentityForSameAttempt() {
        InMemoryExecutionCheckpointStore checkpoints = new InMemoryExecutionCheckpointStore();
        DefaultExecutionStateStore firstState = new DefaultExecutionStateStore(null, null, checkpoints);
        ExecutionCheckpoint persisted = firstState.checkpoint("execution-1", CONTEXT, Map.of());

        DefaultExecutionStateStore reconstructed =
                new DefaultExecutionStateStore(null, null, checkpoints);
        ExecutionCheckpoint resumed = reconstructed.checkpoint("execution-1", CONTEXT, Map.of());

        assertThat(resumed.attemptId()).isEqualTo(persisted.attemptId());
    }
    @Test
    void reconstructingStateStoreHydratesNonZeroAttemptAndExecutionPosition() {
        InMemoryExecutionCheckpointStore checkpoints = new InMemoryExecutionCheckpointStore();
        ExecutionAttemptId attemptId = ExecutionAttemptId.create();
        ExecutionCheckpoint persisted = ExecutionCheckpoint.of(
                "execution-2",
                ExecutionStatus.RUNNING,
                ExecutionPhase.TOOL,
                4,
                attemptId,
                9,
                CONTEXT,
                Map.of()
        );
        checkpoints.save(persisted);

        DefaultExecutionStateStore reconstructed =
                new DefaultExecutionStateStore(null, null, checkpoints);
        AgentExecutionState restored = reconstructed.get("execution-2");
        ExecutionCheckpoint next = reconstructed.checkpoint("execution-2", CONTEXT, Map.of());

        assertThat(restored.status()).isEqualTo(ExecutionStatus.RUNNING);
        assertThat(restored.phase()).isEqualTo(ExecutionPhase.TOOL);
        assertThat(restored.attempt()).isEqualTo(4);
        assertThat(restored.iteration()).isEqualTo(9);
        assertThat(restored.checkpointId()).isEqualTo(persisted.checkpointId().value());
        assertThat(next.attempt()).isEqualTo(4);
        assertThat(next.iteration()).isEqualTo(9);
        assertThat(next.attemptId()).isEqualTo(attemptId);
    }

    @Test
    void reconstructingStateStoreRestoresVersionedLifecycleSnapshotFields() {
        InMemoryExecutionCheckpointStore checkpoints = new InMemoryExecutionCheckpointStore();
        Instant started = Instant.parse("2026-12-01T10:00:00Z");
        Instant updated = Instant.parse("2026-12-01T10:05:00Z");
        Instant deadline = Instant.parse("2026-12-01T11:00:00Z");
        Instant heartbeat = Instant.parse("2026-12-01T10:04:00Z");
        ExecutionStateSnapshot snapshot = new ExecutionStateSnapshot(
                ExecutionStateSnapshot.SCHEMA_VERSION,
                "event-77",
                "provider/model-x",
                1234,
                567,
                started,
                updated,
                deadline,
                heartbeat,
                "idem-abc",
                ExecutionSemantics.EXACTLY_ONCE);
        ExecutionCheckpoint persisted = ExecutionCheckpoint.of(
                "execution-snapshot",
                ExecutionStatus.RUNNING,
                ExecutionPhase.INFERENCE,
                2,
                ExecutionAttemptId.of("attempt-snapshot-2"),
                8,
                CONTEXT,
                Map.of(ExecutionStateSnapshot.METADATA_KEY, snapshot.toMetadataValue()));
        checkpoints.save(persisted);

        AgentExecutionState restored = new DefaultExecutionStateStore(null, null, checkpoints)
                .get("execution-snapshot");

        assertThat(restored.lastEventId()).isEqualTo("event-77");
        assertThat(restored.modelId()).isEqualTo("provider/model-x");
        assertThat(restored.inputTokens()).isEqualTo(1234);
        assertThat(restored.outputTokens()).isEqualTo(567);
        assertThat(restored.startedAt()).isEqualTo(started);
        assertThat(restored.updatedAt()).isEqualTo(updated);
        assertThat(restored.deadline()).isEqualTo(deadline);
        assertThat(restored.lastHeartbeatAt()).isEqualTo(heartbeat);
        assertThat(restored.idempotencyKey()).isEqualTo("idem-abc");
        assertThat(restored.executionSemantics()).isEqualTo(ExecutionSemantics.EXACTLY_ONCE);
    }

    @Test
    void retryAfterHydrationAllocatesANewAttemptIdentity() {
        InMemoryExecutionCheckpointStore checkpoints = new InMemoryExecutionCheckpointStore();
        DefaultExecutionStateStore firstState = new DefaultExecutionStateStore(null, null, checkpoints);
        firstState.incrementAttempt("execution-3");
        ExecutionCheckpoint persisted = firstState.checkpoint("execution-3", CONTEXT, Map.of());

        DefaultExecutionStateStore reconstructed =
                new DefaultExecutionStateStore(null, null, checkpoints);
        assertThat(reconstructed.get("execution-3").attempt()).isEqualTo(1);

        reconstructed.incrementAttempt("execution-3");
        ExecutionCheckpoint retry = reconstructed.checkpoint("execution-3", CONTEXT, Map.of());

        assertThat(retry.attempt()).isEqualTo(2);
        assertThat(retry.attemptId()).isNotEqualTo(persisted.attemptId());
    }

}
