package tech.kayys.andalus.execution.event;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class TenantScopedInMemoryEventLedgerTest {

    @Test
    void same_execution_id_is_isolated_between_tenants_and_legacy_namespace() {
        InMemoryEventLedger ledger = new InMemoryEventLedger();
        ledger.record("tenant-a", ExecutionEvent.of("exec-1", 1, ExecutionEventType.EXECUTION_STARTED, "a", Map.of()));
        ledger.record("tenant-b", ExecutionEvent.of("exec-1", 1, ExecutionEventType.EXECUTION_FAILED, "b", Map.of()));
        ledger.record(ExecutionEvent.of("exec-1", 1, ExecutionEventType.TOOL_EXECUTED, "legacy", Map.of()));

        assertEquals(1, ledger.events("tenant-a", "exec-1").size());
        assertEquals(ExecutionEventType.EXECUTION_STARTED, ledger.events("tenant-a", "exec-1").getFirst().type());
        assertEquals(ExecutionEventType.EXECUTION_FAILED, ledger.events("tenant-b", "exec-1").getFirst().type());
        assertEquals(ExecutionEventType.TOOL_EXECUTED, ledger.events("exec-1").getFirst().type());
        assertEquals(3, ledger.totalEventCount());
    }

    @Test
    void purge_is_limited_to_the_selected_tenant() {
        InMemoryEventLedger ledger = new InMemoryEventLedger();
        ledger.record("tenant-a", ExecutionEvent.of("exec-1", 1, ExecutionEventType.EXECUTION_STARTED, "a", Map.of()));
        ledger.record("tenant-b", ExecutionEvent.of("exec-1", 1, ExecutionEventType.EXECUTION_STARTED, "b", Map.of()));

        ledger.purge("tenant-a", "exec-1");

        assertTrue(ledger.events("tenant-a", "exec-1").isEmpty());
        assertEquals(1, ledger.events("tenant-b", "exec-1").size());
    }

    @Test
    void tenantless_implementations_fail_closed_for_non_legacy_tenants() {
        EventLedger legacyOnly = new EventLedger() {
            @Override public void record(ExecutionEvent event) { }
            @Override public java.util.List<ExecutionEvent> events(String id) { return java.util.List.of(); }
            @Override public java.util.List<ExecutionEvent> events(String id, ExecutionEventType type) { return java.util.List.of(); }
            @Override public java.util.Optional<ExecutionMetrics> metrics(String id) { return java.util.Optional.empty(); }
            @Override public void purge(String id) { }
            @Override public long totalEventCount() { return 0; }
        };
        assertThrows(UnsupportedOperationException.class,
                () -> legacyOnly.record("tenant-a", ExecutionEvent.of("exec-1", 1, ExecutionEventType.EXECUTION_STARTED, "a", Map.of())));
    }

    @Test
    void blank_tenant_is_rejected() {
        InMemoryEventLedger ledger = new InMemoryEventLedger();
        assertThrows(IllegalArgumentException.class,
                () -> ledger.record(" ", ExecutionEvent.of("exec-1", 1, ExecutionEventType.EXECUTION_STARTED, "a", Map.of())));
    }
}
