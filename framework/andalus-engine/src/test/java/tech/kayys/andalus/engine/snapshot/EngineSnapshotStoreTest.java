package tech.kayys.andalus.engine.snapshot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import tech.kayys.andalus.execution.ExecutionSnapshot;

/**
 * Contract tests for the default latest-snapshot selection behavior.
 *
 * <p>These tests intentionally exercise the interface default method so every
 * store implementation inherits the same execution scoping and ordering rules
 * unless it supplies an indexed equivalent.</p>
 */
class EngineSnapshotStoreTest {

    @Test
    void returnsEmptyWhenExecutionHasNoSnapshots() {
        EngineSnapshotStore store = storeWith(List.of());

        assertTrue(store.getLatest(UUID.randomUUID()).isEmpty());
    }

    @Test
    void returnsEmptyForNullExecutionId() {
        EngineSnapshotStore store = storeWith(List.of());

        assertTrue(store.getLatest(null).isEmpty());
    }

    @Test
    void selectsNewestSnapshotForRequestedExecutionOnly() {
        UUID executionId = UUID.randomUUID();
        UUID otherExecutionId = UUID.randomUUID();
        ExecutionSnapshot older = snapshot(executionId, Instant.parse("2026-01-01T00:00:00Z"));
        ExecutionSnapshot newer = snapshot(executionId, Instant.parse("2026-01-02T00:00:00Z"));
        ExecutionSnapshot unrelatedButNewest = snapshot(
                otherExecutionId, Instant.parse("2026-02-01T00:00:00Z"));

        EngineSnapshotStore store = storeWith(
                List.of(older, unrelatedButNewest, newer));

        assertEquals(newer, store.getLatest(executionId).orElseThrow());
    }

    private static EngineSnapshotStore storeWith(List<ExecutionSnapshot> snapshots) {
        return new EngineSnapshotStore() {
            @Override
            public void save(ExecutionSnapshot snapshot) {
                throw new UnsupportedOperationException("not needed by this contract test");
            }

            @Override
            public ExecutionSnapshot restore(UUID executionId) {
                return getLatest(executionId).orElse(null);
            }

            @Override
            public void delete(UUID executionId) {
                throw new UnsupportedOperationException("not needed by this contract test");
            }

            @Override
            public List<ExecutionSnapshot> list() {
                return snapshots;
            }
        };
    }

    private static ExecutionSnapshot snapshot(UUID executionId, Instant createdAt) {
        return ExecutionSnapshot.builder()
                .executionId(executionId)
                .createdAt(createdAt)
                .build();
    }
}
