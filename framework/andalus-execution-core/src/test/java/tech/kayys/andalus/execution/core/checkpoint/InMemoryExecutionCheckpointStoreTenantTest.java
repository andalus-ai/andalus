package tech.kayys.andalus.execution.core.checkpoint;

import org.junit.jupiter.api.Test;
import tech.kayys.andalus.execution.attempt.AttemptId;
import tech.kayys.andalus.execution.checkpoint.*;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class InMemoryExecutionCheckpointStoreTenantTest {

    @Test
    void sameCheckpointAndExecutionIdsAreIsolatedByTenant() {
        InMemoryExecutionCheckpointStore store = new InMemoryExecutionCheckpointStore();
        ExecutionCheckpoint tenantA = checkpoint("cp-1", "exec-1", 1);
        ExecutionCheckpoint tenantB = checkpoint("cp-1", "exec-1", 1);

        store.save("tenant-a", tenantA);
        store.save("tenant-b", tenantB);

        assertEquals(tenantA, store.get("tenant-a", "cp-1").orElseThrow());
        assertEquals(tenantB, store.get("tenant-b", "cp-1").orElseThrow());
        assertTrue(store.get("tenant-c", "cp-1").isEmpty());
        assertEquals(List.of(tenantA), store.list("tenant-a", "exec-1"));
        assertEquals(List.of(tenantB), store.list("tenant-b", "exec-1"));
        assertTrue(store.getLatest("tenant-c", "exec-1").isEmpty());
    }

    @Test
    void sequenceValidationIsScopedToTenantAndExecution() {
        InMemoryExecutionCheckpointStore store = new InMemoryExecutionCheckpointStore();
        store.save("tenant-a", checkpoint("cp-1", "exec-1", 1));
        store.save("tenant-b", checkpoint("cp-1", "exec-1", 1));
        store.save("tenant-a", checkpoint("cp-2", "exec-1", 2));

        assertThrows(IllegalArgumentException.class,
                () -> store.save("tenant-a", checkpoint("cp-3", "exec-1", 2)));
    }

    @Test
    void blankTenantIsRejected() {
        InMemoryExecutionCheckpointStore store = new InMemoryExecutionCheckpointStore();
        assertThrows(IllegalArgumentException.class, () -> store.get(" ", "cp-1"));
    }

    private static ExecutionCheckpoint checkpoint(String checkpointId, String executionId, long sequence) {
        byte[] payload = ("payload-" + checkpointId + "-" + executionId).getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Instant now = Instant.parse("2027-01-01T00:00:00Z");
        CheckpointManifest manifest = new CheckpointManifest(checkpointId, sequence, List.of(), List.of(),
                List.of(), CheckpointIntegrity.sha256(payload), now, Map.of());
        return new ExecutionCheckpoint(checkpointId, executionId, AttemptId.of("attempt-1"), sequence,
                payload, manifest, now, Map.of());
    }
}
