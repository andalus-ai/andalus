package tech.kayys.andalus.execution;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Map;

import org.junit.jupiter.api.Test;

import tech.kayys.andalus.agent.AgentContext;

class TenantScopedExecutionCheckpointStoreTest {

    @Test
    void sameExecutionIdIsIsolatedAcrossTenantsForReadsHistoryAndDeletion() {
        InMemoryExecutionCheckpointStore store = new InMemoryExecutionCheckpointStore();
        ExecutionCheckpoint tenantA = checkpoint("tenant-a", "shared-execution", "cp-a");
        ExecutionCheckpoint tenantB = checkpoint("tenant-b", "shared-execution", "cp-a");

        store.save("tenant-a", tenantA);
        store.save("tenant-b", tenantB);

        assertThat(store.load("tenant-a", "shared-execution")).contains(tenantA);
        assertThat(store.load("tenant-b", "shared-execution")).contains(tenantB);
        assertThat(store.load("tenant-a", "shared-execution", tenantA.checkpointId())).contains(tenantA);
        assertThat(store.history("tenant-a", "shared-execution")).containsExactly(tenantA);
        assertThat(store.history("tenant-b", "shared-execution")).containsExactly(tenantB);

        store.delete("tenant-a", "shared-execution");

        assertThat(store.load("tenant-a", "shared-execution")).isEmpty();
        assertThat(store.history("tenant-a", "shared-execution")).isEmpty();
        assertThat(store.load("tenant-b", "shared-execution")).contains(tenantB);
    }

    @Test
    void rejectsCheckpointContextFromAnotherTenant() {
        InMemoryExecutionCheckpointStore store = new InMemoryExecutionCheckpointStore();
        ExecutionCheckpoint checkpoint = checkpoint("tenant-b", "execution-1", "cp-1");

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> store.save("tenant-a", checkpoint))
                .isInstanceOf(SecurityException.class)
                .hasMessageContaining("tenant");
    }

    @Test
    void legacyMethodsCannotReadTenantOwnedCheckpoints() {
        InMemoryExecutionCheckpointStore store = new InMemoryExecutionCheckpointStore();
        store.save("tenant-a", checkpoint("tenant-a", "legacy-collision", "tenant-cp"));

        assertThat(store.load("legacy-collision")).isEmpty();
        assertThat(store.history("legacy-collision")).isEmpty();
    }

    private static ExecutionCheckpoint checkpoint(String tenantId, String executionId, String checkpointId) {
        return new ExecutionCheckpoint(
                new ExecutionCheckpointId(checkpointId),
                executionId,
                ExecutionStatus.RUNNING,
                ExecutionPhase.INFERENCE,
                1,
                ExecutionAttemptId.create(),
                0,
                AgentContext.builder().tenantId(tenantId).build(),
                Instant.parse("2026-12-30T00:00:00Z"),
                Map.of("tenantId", tenantId));
    }
}
