package tech.kayys.andalus.execution;

import org.junit.jupiter.api.Test;
import tech.kayys.andalus.agent.AgentContext;

import java.util.Map;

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
        DefaultExecutionStateStore firstState = new DefaultExecutionStateStore(null, null, checkpoints);

        firstState.transitionStatus("execution-2", ExecutionStatus.PENDING, ExecutionStatus.RUNNING);
        firstState.incrementAttempt("execution-2");
        firstState.transition("execution-2", ExecutionPhase.TOOL, Map.of());
        ExecutionCheckpoint persisted = firstState.checkpoint("execution-2", CONTEXT, Map.of());

        DefaultExecutionStateStore reconstructed =
                new DefaultExecutionStateStore(null, null, checkpoints);
        AgentExecutionState restored = reconstructed.get("execution-2");
        ExecutionCheckpoint next = reconstructed.checkpoint("execution-2", CONTEXT, Map.of());

        assertThat(restored.status()).isEqualTo(persisted.status());
        assertThat(restored.phase()).isEqualTo(persisted.phase());
        assertThat(restored.attempt()).isEqualTo(1);
        assertThat(restored.iteration()).isEqualTo(persisted.iteration());
        assertThat(restored.checkpointId()).isEqualTo(persisted.checkpointId().value());
        assertThat(next.attempt()).isEqualTo(persisted.attempt());
        assertThat(next.attemptId()).isEqualTo(persisted.attemptId());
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
