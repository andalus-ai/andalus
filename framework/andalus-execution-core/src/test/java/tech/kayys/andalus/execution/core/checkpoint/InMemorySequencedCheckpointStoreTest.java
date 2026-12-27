package tech.kayys.andalus.execution.core.checkpoint;

import org.junit.jupiter.api.Test;
import tech.kayys.andalus.execution.attempt.AttemptId;
import tech.kayys.andalus.execution.checkpoint.CheckpointDraft;
import tech.kayys.andalus.execution.checkpoint.ExecutionCheckpoint;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

class InMemorySequencedCheckpointStoreTest {

    @Test
    void appendAllocatesMonotonicSequenceForConcurrentWriters() throws Exception {
        InMemoryExecutionCheckpointStore store = new InMemoryExecutionCheckpointStore();
        int writers = 64;
        int workers = 8;
        ExecutorService pool = Executors.newFixedThreadPool(workers);
        // Only the active worker threads can reach the start barrier. Waiting for all
        // 64 submitted tasks would deadlock: the first 8 occupy every pool thread.
        CountDownLatch ready = new CountDownLatch(workers);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<ExecutionCheckpoint>> futures = new java.util.ArrayList<>();
            for (int i = 0; i < writers; i++) {
                final int index = i;
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    return store.append(draft("same-execution", "cp-" + index,
                            AttemptId.of("attempt-1"), "payload-" + index));
                }));
            }
            assertTrue(ready.await(30, TimeUnit.SECONDS));
            start.countDown();

            for (Future<ExecutionCheckpoint> future : futures) {
                future.get(30, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        List<ExecutionCheckpoint> history = store.list("same-execution");
        assertEquals(writers, history.size());
        assertEquals(writers, history.stream().map(ExecutionCheckpoint::sequence).distinct().count());
        assertEquals(java.util.stream.LongStream.rangeClosed(1, writers).boxed().toList(),
                history.stream().map(ExecutionCheckpoint::sequence).toList());
    }

    @Test
    void independentExecutionsAllocateSequencesIndependently() {
        InMemoryExecutionCheckpointStore store = new InMemoryExecutionCheckpointStore();

        assertEquals(1, store.append(draft("execution-a", "a-1", AttemptId.of("attempt-a"), "a")).sequence());
        assertEquals(1, store.append(draft("execution-b", "b-1", AttemptId.of("attempt-b"), "b")).sequence());
        assertEquals(2, store.append(draft("execution-a", "a-2", AttemptId.of("attempt-a"), "a2")).sequence());
    }

    @Test
    void identicalReplayIsIdempotentAndConflictingIdReuseIsRejected() {
        InMemoryExecutionCheckpointStore store = new InMemoryExecutionCheckpointStore();
        CheckpointDraft draft = draft("execution", "stable-id", AttemptId.of("attempt-1"), "same");

        ExecutionCheckpoint first = store.append(draft);
        ExecutionCheckpoint replay = store.append(draft);

        assertSame(first, replay);
        assertEquals(1, store.list("execution").size());
        assertThrows(IllegalArgumentException.class, () -> store.append(
                draft("execution", "stable-id", AttemptId.of("attempt-1"), "different")));
    }

    @Test
    void retryAttemptUsesNewAttemptIdentityButContinuesExecutionSequence() {
        InMemoryExecutionCheckpointStore store = new InMemoryExecutionCheckpointStore();

        ExecutionCheckpoint firstAttempt = store.append(
                draft("execution", "attempt-one", AttemptId.of("attempt-1"), "before-retry"));
        ExecutionCheckpoint retry = store.append(
                draft("execution", "attempt-two", AttemptId.of("attempt-2"), "after-retry"));

        assertEquals(1, firstAttempt.sequence());
        assertEquals(2, retry.sequence());
        assertNotEquals(firstAttempt.attemptId(), retry.attemptId());
    }

    private static CheckpointDraft draft(
            String executionId, String checkpointId, AttemptId attemptId, String payload) {
        return new CheckpointDraft(
                checkpointId,
                executionId,
                attemptId,
                payload.getBytes(StandardCharsets.UTF_8),
                List.of("agent.context"),
                List.of(),
                List.of(),
                Instant.parse("2026-12-01T00:00:00Z"),
                Map.of("source", "test"));
    }
}
