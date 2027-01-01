package tech.kayys.andalus.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentModificationException;
import org.junit.jupiter.api.Test;
import tech.kayys.andalus.agent.AgentContext;
import tech.kayys.andalus.execution.event.ExecutionEvent;
import tech.kayys.andalus.execution.event.ExecutionEventType;

class DefaultExecutionStateStoreLifecycleTransactionTest {

    @Test
    void commitsStatusAndTerminalEventsBeforePublishingLocalState() {
        InMemoryLifecycleTransaction transaction = new InMemoryLifecycleTransaction();
        DefaultExecutionStateStore store = store(transaction);

        store.transitionStatus("execution-1", ExecutionStatus.PENDING, ExecutionStatus.RUNNING);
        assertEquals(ExecutionStatus.RUNNING, store.get("execution-1").status());
        assertEquals(1L, transaction.load("tenant-a", "execution-1").orElseThrow().version());
        assertEquals(ExecutionEventType.EXECUTION_STARTED, transaction.events.getFirst().type());

        store.complete("execution-1", null);

        ExecutionLifecycleRecord completed = transaction.load("tenant-a", "execution-1").orElseThrow();
        assertEquals(2L, completed.version());
        assertEquals(ExecutionStatus.COMPLETED, completed.state().status());
        assertEquals(ExecutionEventType.EXECUTION_COMPLETED, transaction.events.getLast().type());
    }

    @Test
    void failureOutcomeUsesTheAtomicLifecycleTransaction() {
        InMemoryLifecycleTransaction transaction = new InMemoryLifecycleTransaction();
        DefaultExecutionStateStore store = store(transaction);
        store.transitionStatus("execution-failed", ExecutionStatus.PENDING, ExecutionStatus.RUNNING);

        store.fail("execution-failed", new IllegalStateException("provider failed"));

        ExecutionLifecycleRecord failed = transaction.load("tenant-a", "execution-failed").orElseThrow();
        assertEquals(2L, failed.version());
        assertEquals(ExecutionStatus.FAILED, failed.state().status());
        assertEquals(ExecutionEventType.EXECUTION_FAILED, transaction.events.getLast().type());
    }

    @Test
    void failedDurableCommitDoesNotPublishTheProposedState() {
        InMemoryLifecycleTransaction transaction = new InMemoryLifecycleTransaction();
        DefaultExecutionStateStore store = store(transaction);
        store.transitionStatus("execution-2", ExecutionStatus.PENDING, ExecutionStatus.RUNNING);

        transaction.failNextCommit = true;
        assertThrows(IllegalStateException.class, () -> store.transitionStatus(
                "execution-2", ExecutionStatus.RUNNING, ExecutionStatus.PAUSED));

        assertEquals(ExecutionStatus.RUNNING, store.get("execution-2").status());
        assertEquals(1L, transaction.load("tenant-a", "execution-2").orElseThrow().version());
        assertEquals(1, transaction.events.size());
    }

    @Test
    void staleRuntimeRefreshesItsProjectionAfterVersionConflict() {
        InMemoryLifecycleTransaction transaction = new InMemoryLifecycleTransaction();
        DefaultExecutionStateStore first = store(transaction);
        DefaultExecutionStateStore stale = store(transaction);

        assertEquals(ExecutionStatus.PENDING, stale.get("execution-3").status());
        first.transitionStatus("execution-3", ExecutionStatus.PENDING, ExecutionStatus.RUNNING);

        assertThrows(ConcurrentModificationException.class, () -> stale.transitionStatus(
                "execution-3", ExecutionStatus.PENDING, ExecutionStatus.PAUSED));

        assertEquals(ExecutionStatus.RUNNING, stale.get("execution-3").status());
        assertEquals(1L, transaction.load("tenant-a", "execution-3").orElseThrow().version());
    }

    @Test
    void durableLifecycleModeFailsClosedForPauseUntilCheckpointIsAtomic() {
        InMemoryLifecycleTransaction transaction = new InMemoryLifecycleTransaction();
        InMemoryExecutionCheckpointStore checkpoints = new InMemoryExecutionCheckpointStore();
        DefaultExecutionStateStore store = new DefaultExecutionStateStore(
                null, null, checkpoints, "tenant-a", transaction);
        store.transitionStatus("execution-4", ExecutionStatus.PENDING, ExecutionStatus.RUNNING);

        assertThrows(UnsupportedOperationException.class, () -> store.pauseAndCheckpoint(
                "execution-4", AgentContext.builder().sessionId("pause-session").build(), Map.of()));

        assertEquals(ExecutionStatus.RUNNING, store.get("execution-4").status());
        assertTrue(checkpoints.load("tenant-a", "execution-4").isEmpty());
        assertEquals(1L, transaction.load("tenant-a", "execution-4").orElseThrow().version());
    }

    @Test
    void atomicLifecycleBackendCannotBeAttachedToLegacyTenantNamespace() {
        assertThrows(IllegalArgumentException.class, () -> new DefaultExecutionStateStore(
                null, null, new InMemoryExecutionCheckpointStore(),
                ExecutionCheckpointStore.LEGACY_TENANT_ID, new InMemoryLifecycleTransaction()));
    }

    private static DefaultExecutionStateStore store(InMemoryLifecycleTransaction transaction) {
        return new DefaultExecutionStateStore(
                null, null, new InMemoryExecutionCheckpointStore(), "tenant-a", transaction);
    }

    private static final class InMemoryLifecycleTransaction implements ExecutionLifecycleTransaction {
        private final Map<Key, ExecutionLifecycleRecord> records = new HashMap<>();
        private final List<ExecutionEvent> events = new ArrayList<>();
        private boolean failNextCommit;

        @Override
        public synchronized Optional<ExecutionLifecycleRecord> load(String tenantId, String executionId) {
            return Optional.ofNullable(records.get(new Key(tenantId, executionId)));
        }

        @Override
        public synchronized ExecutionLifecycleRecord commit(
                String tenantId,
                long expectedVersion,
                AgentExecutionState nextState,
                ExecutionEvent event) {
            if (failNextCommit) {
                failNextCommit = false;
                throw new IllegalStateException("lifecycle database unavailable");
            }
            Key key = new Key(tenantId, nextState.executionId());
            ExecutionLifecycleRecord current = records.get(key);
            long actualVersion = current != null ? current.version() : 0L;
            if (actualVersion != expectedVersion) {
                throw new ConcurrentModificationException(
                        "expected " + expectedVersion + " but found " + actualVersion);
            }
            if (!nextState.executionId().equals(event.executionId())) {
                throw new IllegalArgumentException("event execution does not match state");
            }
            ExecutionLifecycleRecord committed = new ExecutionLifecycleRecord(
                    tenantId, nextState.executionId(), expectedVersion + 1, nextState);
            records.put(key, committed);
            events.add(event);
            return committed;
        }
    }

    private record Key(String tenantId, String executionId) {}
}
