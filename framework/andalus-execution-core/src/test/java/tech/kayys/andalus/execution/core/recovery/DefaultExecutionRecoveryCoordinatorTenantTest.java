package tech.kayys.andalus.execution.core.recovery;

import org.junit.jupiter.api.Test;
import tech.kayys.andalus.execution.attempt.AttemptId;
import tech.kayys.andalus.execution.checkpoint.*;
import tech.kayys.andalus.execution.recovery.*;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class DefaultExecutionRecoveryCoordinatorTenantTest {

    @Test
    void recoveryAssessmentAndPlanUseOnlyTheRequestedTenantCheckpointHistory() {
        InMemoryExecutionCheckpointStore store = new InMemoryExecutionCheckpointStore();
        store.save("tenant-a", checkpoint("cp-1", "exec-1"));
        DefaultRecoveryManager manager = new DefaultRecoveryManager(store);
        DefaultExecutionRecoveryCoordinator coordinator = new DefaultExecutionRecoveryCoordinator(manager);

        RecoveryAssessment tenantA = coordinator.assess("tenant-a", "exec-1");
        RecoveryAssessment tenantB = coordinator.assess("tenant-b", "exec-1");

        assertEquals(RecoveryMode.RESUME, tenantA.recommendedMode());
        assertEquals(RecoveryMode.RESTART, tenantB.recommendedMode());
        RecoveryPlan tenantAPlan = coordinator.plan("tenant-a", "exec-1", tenantA);
        RecoveryPlan tenantBPlan = coordinator.plan("tenant-b", "exec-1", tenantB);
        assertEquals("cp-1", tenantAPlan.checkpointId().orElseThrow());
        assertEquals("tenant-a", tenantAPlan.tenantId());
        assertEquals(RecoveryMode.RESTART, tenantBPlan.mode());
        assertEquals("tenant-b", tenantBPlan.tenantId());
    }

    @Test
    void tenantScopedPlansRetainTenantAndCannotBeReplayedAcrossTenants() {
        InMemoryExecutionCheckpointStore store = new InMemoryExecutionCheckpointStore();
        DefaultExecutionRecoveryCoordinator coordinator = new DefaultExecutionRecoveryCoordinator(
                new DefaultRecoveryManager(store));
        RecoveryAssessment assessment = coordinator.assess("tenant-a", "exec-1");
        RecoveryPlan plan = coordinator.plan("tenant-a", "exec-1", assessment);

        assertTrue(plan.isTenantScoped());
        assertEquals("tenant-a", plan.tenantId());
        assertThrows(IllegalArgumentException.class, () -> coordinator.execute("tenant-b", plan));
        assertThrows(UnsupportedOperationException.class, () -> coordinator.execute("tenant-a", plan));
    }

    @Test
    void legacyUnscopedPlansCannotEnterTenantScopedRecovery() {
        InMemoryExecutionCheckpointStore store = new InMemoryExecutionCheckpointStore();
        DefaultExecutionRecoveryCoordinator coordinator = new DefaultExecutionRecoveryCoordinator(
                new DefaultRecoveryManager(store));
        RecoveryPlan legacyPlan = new RecoveryPlan("exec-1", RecoveryMode.RESTART, java.util.Optional.empty(),
                Map.of(), Map.of(), Instant.now());

        assertFalse(legacyPlan.isTenantScoped());
        assertThrows(IllegalArgumentException.class, () -> coordinator.execute("tenant-a", legacyPlan));
    }

    private static ExecutionCheckpoint checkpoint(String checkpointId, String executionId) {
        byte[] payload = "tenant checkpoint".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Instant now = Instant.parse("2027-01-01T00:00:00Z");
        CheckpointManifest manifest = new CheckpointManifest(checkpointId, 1, List.of(), List.of(),
                List.of(), CheckpointIntegrity.sha256(payload), now, Map.of());
        return new ExecutionCheckpoint(checkpointId, executionId, AttemptId.of("attempt-1"), 1,
                payload, manifest, now, Map.of());
    }
}
