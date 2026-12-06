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
}
