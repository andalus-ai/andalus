package tech.kayys.andalus.execution;

import org.junit.jupiter.api.Test;
import tech.kayys.andalus.agent.AgentContext;
import tech.kayys.andalus.execution.event.EventLedger;
import tech.kayys.andalus.execution.event.ExecutionEvent;
import tech.kayys.andalus.execution.event.ExecutionEventType;
import tech.kayys.andalus.execution.event.ExecutionMetrics;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class DefaultExecutionStateStoreCheckpointFailureTest {

    @Test
    void committedCheckpointRemainsSuccessfulWhenEventLedgerAppendFails() {
        InMemoryExecutionCheckpointStore checkpoints = new InMemoryExecutionCheckpointStore();
        EventLedger failingLedger = new EventLedger() {
            @Override
            public void record(ExecutionEvent event) {
                throw new IllegalStateException("audit sink unavailable");
            }

            @Override
            public List<ExecutionEvent> events(String executionId) {
                return List.of();
            }

            @Override
            public List<ExecutionEvent> events(String executionId, ExecutionEventType type) {
                return List.of();
            }

            @Override
            public Optional<ExecutionMetrics> metrics(String executionId) {
                return Optional.empty();
            }

            @Override
            public void purge(String executionId) {
            }

            @Override
            public long totalEventCount() {
                return 0;
            }
        };
        DefaultExecutionStateStore stateStore =
                new DefaultExecutionStateStore(null, failingLedger, checkpoints);

        ExecutionCheckpoint checkpoint = assertDoesNotThrow(() ->
                stateStore.checkpoint("execution-ledger-failure",
                        AgentContext.builder().sessionId("session-1").build()));

        assertEquals(checkpoint.checkpointId().value(),
                stateStore.get("execution-ledger-failure").checkpointId());
        assertEquals(checkpoint, checkpoints.load("execution-ledger-failure").orElseThrow());
    }
}
