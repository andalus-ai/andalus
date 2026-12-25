package tech.kayys.andalus.execution;

import org.junit.jupiter.api.Test;
import tech.kayys.andalus.agent.AgentContext;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class DefaultExecutionStateStorePauseCheckpointTest {

    @Test
    void pauseCheckpointIsPersistedBeforePausedProjectionIsPublished() {
        InMemoryExecutionCheckpointStore checkpoints = new InMemoryExecutionCheckpointStore();
        DefaultExecutionStateStore stateStore =
                new DefaultExecutionStateStore(null, null, checkpoints);
        String executionId = "execution-atomic-pause";

        stateStore.transitionStatus(executionId, ExecutionStatus.PENDING, ExecutionStatus.RUNNING);

        ExecutionCheckpoint checkpoint = stateStore.pauseAndCheckpoint(
                executionId,
                AgentContext.builder().sessionId("pause-session").build(),
                java.util.Map.of("tenantId", "tenant-a"));

        assertEquals(ExecutionStatus.PAUSED, checkpoint.status());
        assertEquals(ExecutionStatus.PAUSED, stateStore.get(executionId).status());
        assertEquals(checkpoint.checkpointId().value(), stateStore.get(executionId).checkpointId());
        assertEquals(checkpoint, checkpoints.load(executionId).orElseThrow());

        DefaultExecutionStateStore restored =
                new DefaultExecutionStateStore(null, null, checkpoints);
        assertEquals(ExecutionStatus.PAUSED, restored.get(executionId).status());
        assertEquals(checkpoint.checkpointId().value(), restored.get(executionId).checkpointId());
    }

    @Test
    void failedPauseCheckpointDoesNotPublishPausedStatus() {
        FailingExecutionCheckpointStore checkpoints = new FailingExecutionCheckpointStore();
        DefaultExecutionStateStore stateStore =
                new DefaultExecutionStateStore(null, null, checkpoints);
        String executionId = "execution-pause-store-failure";
        stateStore.transitionStatus(executionId, ExecutionStatus.PENDING, ExecutionStatus.RUNNING);

        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> stateStore.pauseAndCheckpoint(
                        executionId,
                        AgentContext.builder().sessionId("pause-session").build(),
                        java.util.Map.of()));

        assertEquals("primary checkpoint store unavailable", failure.getMessage());
        assertEquals(1, checkpoints.saveAttempts);
        assertEquals(ExecutionStatus.RUNNING, stateStore.get(executionId).status());
        assertNull(stateStore.get(executionId).checkpointId());
        assertTrue(checkpoints.history(executionId).isEmpty());
    }

    @Test
    void pauseCheckpointRejectsNonRunningExecution() {
        InMemoryExecutionCheckpointStore checkpoints = new InMemoryExecutionCheckpointStore();
        DefaultExecutionStateStore stateStore =
                new DefaultExecutionStateStore(null, null, checkpoints);
        String executionId = "execution-not-running";

        assertThrows(InvalidExecutionTransitionException.class,
                () -> stateStore.pauseAndCheckpoint(
                        executionId,
                        AgentContext.builder().build(),
                        java.util.Map.of()));

        assertEquals(ExecutionStatus.PENDING, stateStore.get(executionId).status());
        assertTrue(checkpoints.history(executionId).isEmpty());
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
