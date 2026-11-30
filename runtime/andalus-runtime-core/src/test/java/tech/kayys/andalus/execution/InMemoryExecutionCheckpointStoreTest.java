package tech.kayys.andalus.execution;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

import tech.kayys.andalus.agent.AgentContext;

class InMemoryExecutionCheckpointStoreTest {

    @Test
    void rejectsDuplicateCheckpointIdsWithinAnExecution() {
        InMemoryExecutionCheckpointStore store = new InMemoryExecutionCheckpointStore();
        ExecutionCheckpoint checkpoint = checkpoint("execution-1", "checkpoint-1", 1);

        store.save(checkpoint);

        assertThatThrownBy(() -> store.save(checkpoint))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("Checkpoint ID already exists");

        assertThat(store.history("execution-1"))
            .extracting(ExecutionCheckpoint::checkpointId)
            .containsExactly(checkpoint.checkpointId());
        assertThat(store.load("execution-1", checkpoint.checkpointId()))
            .contains(checkpoint);
    }

    @Test
    void allowsTheSameCheckpointIdForDifferentExecutions() {
        InMemoryExecutionCheckpointStore store = new InMemoryExecutionCheckpointStore();
        ExecutionCheckpointId sharedId = new ExecutionCheckpointId("shared-id");

        ExecutionCheckpoint first = checkpoint("execution-1", sharedId, 1);
        ExecutionCheckpoint second = checkpoint("execution-2", sharedId, 1);

        store.save(first);
        store.save(second);

        assertThat(store.load("execution-1", sharedId)).contains(first);
        assertThat(store.load("execution-2", sharedId)).contains(second);
    }

    private static ExecutionCheckpoint checkpoint(
        String executionId,
        String checkpointId,
        int iteration
    ) {
        return checkpoint(executionId, new ExecutionCheckpointId(checkpointId), iteration);
    }

    private static ExecutionCheckpoint checkpoint(
        String executionId,
        ExecutionCheckpointId checkpointId,
        int iteration
    ) {
        return new ExecutionCheckpoint(
            checkpointId,
            executionId,
            ExecutionStatus.RUNNING,
            ExecutionPhase.INFERENCE,
            1,
            iteration,
            AgentContext.builder().sessionId("session-" + executionId).build(),
            java.time.Instant.parse("2026-11-30T00:00:00Z").plusSeconds(iteration),
            java.util.Map.of()
        );
    }
}
