package tech.kayys.andalus.execution;

import org.junit.jupiter.api.Test;
import tech.kayys.andalus.agent.AgentContext;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class DefaultExecutionStateStorePrimaryCheckpointFailureTest {

    @Test
    void failedPrimarySaveDoesNotPublishCheckpointIdOrAppendHistory() {
        FailingExecutionCheckpointStore checkpoints = new FailingExecutionCheckpointStore();
        DefaultExecutionStateStore stateStore =
                new DefaultExecutionStateStore(null, null, checkpoints);
        String executionId = "execution-primary-store-failure";

        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> stateStore.checkpoint(executionId, AgentContext.builder().build()));

        assertEquals("primary checkpoint store unavailable", failure.getMessage());
        assertEquals(1, checkpoints.saveAttempts);
        assertTrue(checkpoints.history(executionId).isEmpty());

        AgentExecutionState state = stateStore.get(executionId);
        assertEquals(ExecutionStatus.PENDING, state.status());
        assertNull(state.checkpointId(),
                "A checkpoint ID must not be published when the primary save fails");
    }

    private static final class FailingExecutionCheckpointStore implements ExecutionCheckpointStore {
        private int saveAttempts;

        @Override
        public void save(ExecutionCheckpoint checkpoint) {
            saveAttempts++;
            throw new IllegalStateException("primary checkpoint store unavailable");
        }

        @Override
        public Optional<ExecutionCheckpoint> load(String executionId) {
            return Optional.empty();
        }

        @Override
        public Optional<ExecutionCheckpoint> load(
                String executionId, ExecutionCheckpointId checkpointId) {
            return Optional.empty();
        }

        @Override
        public List<ExecutionCheckpoint> history(String executionId) {
            return List.of();
        }

        @Override
        public void delete(String executionId) {
        }
    }
}
