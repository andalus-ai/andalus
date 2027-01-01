package tech.kayys.andalus.execution;

import org.junit.jupiter.api.Test;
import tech.kayys.andalus.execution.event.InMemoryEventLedger;
import tech.kayys.andalus.execution.event.ExecutionEventType;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DefaultExecutionStateStoreTenantEventLedgerTest {

    @Test
    void lifecycle_events_are_written_to_the_configured_tenant_namespace() {
        InMemoryEventLedger ledger = new InMemoryEventLedger();
        DefaultExecutionStateStore stateStore = new DefaultExecutionStateStore(
                null, ledger, new InMemoryExecutionCheckpointStore(), "tenant-a");

        stateStore.transitionStatus("execution-1", ExecutionStatus.PENDING, ExecutionStatus.RUNNING);

        assertEquals(1, ledger.events("tenant-a", "execution-1").size());
        assertEquals(ExecutionEventType.EXECUTION_STARTED,
                ledger.events("tenant-a", "execution-1").getFirst().type());
        assertTrue(ledger.events("execution-1").isEmpty(),
                "tenant-scoped lifecycle events must not leak into the legacy namespace");
    }

    @Test
    void default_constructor_keeps_legacy_lifecycle_events_visible_to_legacy_readers() {
        InMemoryEventLedger ledger = new InMemoryEventLedger();
        DefaultExecutionStateStore stateStore = new DefaultExecutionStateStore(null, ledger);

        stateStore.transitionStatus("legacy-execution", ExecutionStatus.PENDING, ExecutionStatus.RUNNING);

        assertEquals(1, ledger.events("legacy-execution").size());
        assertEquals(ExecutionEventType.EXECUTION_STARTED, ledger.events("legacy-execution").getFirst().type());
        assertTrue(ledger.events("tenant-a", "legacy-execution").isEmpty());
    }

    @Test
    void tenant_aware_queries_preserve_append_order_even_when_sequence_values_are_out_of_order() {
        InMemoryEventLedger ledger = new InMemoryEventLedger();
        ledger.record("tenant-a", tech.kayys.andalus.execution.event.ExecutionEvent.of(
                "execution-1", 2, ExecutionEventType.EXECUTION_STARTED, "first", java.util.Map.of()));
        ledger.record("tenant-a", tech.kayys.andalus.execution.event.ExecutionEvent.of(
                "execution-1", 1, ExecutionEventType.EXECUTION_PAUSED, "second", java.util.Map.of()));

        assertEquals("first", ledger.events("tenant-a", "execution-1").getFirst().actor());
        assertEquals("second", ledger.events("tenant-a", "execution-1").get(1).actor());
    }

    @Test
    void event_append_failure_does_not_publish_lifecycle_state() {
        java.util.concurrent.atomic.AtomicBoolean failWrites = new java.util.concurrent.atomic.AtomicBoolean();
        InMemoryEventLedger ledger = new InMemoryEventLedger() {
            @Override
            public void record(String tenantId, tech.kayys.andalus.execution.event.ExecutionEvent event) {
                if (failWrites.get()) {
                    throw new IllegalStateException("event ledger unavailable");
                }
                super.record(tenantId, event);
            }
        };
        DefaultExecutionStateStore stateStore = new DefaultExecutionStateStore(
                null, ledger, new InMemoryExecutionCheckpointStore(), "tenant-a");

        stateStore.transitionStatus("execution-atomicity", ExecutionStatus.PENDING, ExecutionStatus.RUNNING);
        failWrites.set(true);

        assertThrows(IllegalStateException.class, () -> stateStore.transitionStatus(
                "execution-atomicity", ExecutionStatus.RUNNING, ExecutionStatus.PAUSED));
        assertEquals(ExecutionStatus.RUNNING, stateStore.get("execution-atomicity").status());

        assertThrows(IllegalStateException.class, () -> stateStore.complete("execution-atomicity", null));
        assertEquals(ExecutionStatus.RUNNING, stateStore.get("execution-atomicity").status());

        assertThrows(IllegalStateException.class,
                () -> stateStore.fail("execution-atomicity", new IllegalStateException("agent failed")));
        assertEquals(ExecutionStatus.RUNNING, stateStore.get("execution-atomicity").status());

        assertThrows(IllegalStateException.class,
                () -> stateStore.transition("execution-atomicity", ExecutionPhase.CONTEXT, java.util.Map.of()));
        assertEquals(ExecutionPhase.INPUT, stateStore.get("execution-atomicity").phase());
    }

}
