package tech.kayys.andalus.execution;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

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

    @Test
    void preservesAppendOrderAndReturnsAnImmutableHistorySnapshot() {
        InMemoryExecutionCheckpointStore store = new InMemoryExecutionCheckpointStore();
        ExecutionCheckpoint first = checkpoint("execution-1", "checkpoint-1", 1);
        ExecutionCheckpoint second = checkpoint("execution-1", "checkpoint-2", 2);

        store.save(first);
        List<ExecutionCheckpoint> snapshot = store.history("execution-1");
        store.save(second);

        assertThat(store.load("execution-1")).contains(second);
        assertThat(snapshot).containsExactly(first);
        assertThatThrownBy(() -> snapshot.add(second))
            .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void concurrentSavesForOneExecutionAreAllVisibleWithoutDuplicateIds() throws Exception {
        InMemoryExecutionCheckpointStore store = new InMemoryExecutionCheckpointStore();
        int writers = 24;
        CountDownLatch ready = new CountDownLatch(writers);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(writers);
        List<Future<?>> tasks = new ArrayList<>();

        try {
            for (int i = 0; i < writers; i++) {
                int iteration = i;
                tasks.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    store.save(checkpoint(
                        "execution-concurrent",
                        "checkpoint-" + iteration,
                        iteration
                    ));
                    return null;
                }));
            }

            ready.await();
            start.countDown();
            for (Future<?> task : tasks) {
                task.get();
            }
        } finally {
            executor.shutdownNow();
        }

        assertThat(store.history("execution-concurrent")).hasSize(writers);
        assertThat(store.history("execution-concurrent"))
            .extracting(checkpoint -> checkpoint.checkpointId().value())
            .doesNotHaveDuplicates();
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
