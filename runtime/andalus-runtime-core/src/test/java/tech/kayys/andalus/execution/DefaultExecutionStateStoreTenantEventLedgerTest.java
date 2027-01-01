package tech.kayys.andalus.execution;

import org.junit.jupiter.api.Test;
import tech.kayys.andalus.execution.event.InMemoryEventLedger;
import tech.kayys.andalus.execution.event.ExecutionEventType;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
}
