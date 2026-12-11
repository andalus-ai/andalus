package tech.kayys.andalus.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.Test;
import tech.kayys.andalus.agent.AgentContext;
import tech.kayys.andalus.execution.snapshot.ExecutionCheckpointEnvelopeCodec.ExecutionCheckpointValue;

class ExecutionCheckpointStoreProducerTest {

    @Test
    void producesEncodedStoreThatRoundTripsLifecycleCheckpoint() {
        InMemoryValueStore values = new InMemoryValueStore();
        ExecutionCheckpointStore store =
                new ExecutionCheckpointStoreProducer().postgresExecutionCheckpointStore(values);
        ExecutionCheckpoint checkpoint = ExecutionCheckpoint.of(
                "execution-producer",
                ExecutionStatus.PAUSED,
                ExecutionPhase.TOOL,
                3,
                ExecutionAttemptId.of("attempt-producer-3"),
                8,
                AgentContext.builder().sessionId("session-producer").build(),
                Map.of("tenantId", "tenant-1", "principalId", "user-1"));

        assertInstanceOf(EncodedExecutionCheckpointStore.class, store);
        store.save(checkpoint);

        ExecutionCheckpoint restored = store.load("execution-producer").orElseThrow();
        assertEquals(checkpoint.checkpointId(), restored.checkpointId());
        assertEquals(checkpoint.executionId(), restored.executionId());
        assertEquals(checkpoint.status(), restored.status());
        assertEquals(checkpoint.phase(), restored.phase());
        assertEquals(checkpoint.attempt(), restored.attempt());
        assertEquals(checkpoint.attemptId(), restored.attemptId());
        assertEquals(checkpoint.iteration(), restored.iteration());
        assertEquals(checkpoint.context().sessionId(), restored.context().sessionId());
        assertEquals(checkpoint.metadata(), restored.metadata());
        assertEquals(1, store.history("execution-producer").size());
        assertEquals(checkpoint.checkpointId(), store.history("execution-producer").get(0).checkpointId());
    }

    private static final class InMemoryValueStore implements ExecutionCheckpointValueStore {
        private final Map<String, List<ExecutionCheckpointValue>> values = new ConcurrentHashMap<>();

        @Override
        public void save(ExecutionCheckpointValue checkpoint) {
            values.compute(checkpoint.executionId(), (ignored, current) -> {
                List<ExecutionCheckpointValue> history = current == null ? new ArrayList<>() : current;
                synchronized (history) {
                    history.add(checkpoint);
                }
                return history;
            });
        }

        @Override
        public Optional<ExecutionCheckpointValue> loadLatest(String executionId) {
            List<ExecutionCheckpointValue> history = values.get(executionId);
            if (history == null) return Optional.empty();
            synchronized (history) {
                return history.isEmpty() ? Optional.empty() : Optional.of(history.get(history.size() - 1));
            }
        }

        @Override
        public Optional<ExecutionCheckpointValue> load(String executionId, String checkpointId) {
            List<ExecutionCheckpointValue> history = values.get(executionId);
            if (history == null) return Optional.empty();
            synchronized (history) {
                return history.stream().filter(value -> value.checkpointId().equals(checkpointId)).findFirst();
            }
        }

        @Override
        public List<ExecutionCheckpointValue> history(String executionId) {
            List<ExecutionCheckpointValue> history = values.get(executionId);
            if (history == null) return List.of();
            synchronized (history) {
                return List.copyOf(history);
            }
        }

        @Override
        public void delete(String executionId) {
            values.remove(executionId);
        }
    }
}
