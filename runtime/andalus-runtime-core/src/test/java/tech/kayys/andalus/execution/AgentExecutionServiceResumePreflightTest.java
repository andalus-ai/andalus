package tech.kayys.andalus.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Instant;
import java.util.Map;

import org.junit.jupiter.api.Test;

import tech.kayys.andalus.agent.AgentContext;

class AgentExecutionServiceResumePreflightTest {

    @Test
    void rejectsPausedCheckpointWhoseSafePointIsOnlyDescriptive() {
        ExecutionCheckpoint checkpoint = checkpoint(
                ExecutionStatus.PAUSED,
                Map.of("andalus.runtime.react-safe-point", Map.of(
                        "schemaVersion", 1,
                        "completedModelSteps", 3,
                        "boundary", "BETWEEN_PROVIDER_OPERATIONS",
                        "continuationRestorationAvailable", false)));

        UnsupportedOperationException failure = assertThrows(
                UnsupportedOperationException.class,
                () -> AgentExecutionService.requireContinuationSnapshot(checkpoint));

        assertEquals(
                "The checkpoint does not explicitly declare an executable ReAct continuation.",
                failure.getMessage());
    }

    @Test
    void rejectsCheckpointWithoutExplicitContinuationReadiness() {
        ExecutionCheckpoint checkpoint = checkpoint(ExecutionStatus.PAUSED, Map.of());

        UnsupportedOperationException failure = assertThrows(
                UnsupportedOperationException.class,
                () -> AgentExecutionService.requireContinuationSnapshot(checkpoint));

        assertEquals(
                "The checkpoint records no executable ReAct continuation. "
                        + "The current safe-point marker is descriptive only.",
                failure.getMessage());
    }

    @Test
    void requiresVersionedSnapshotEvenWhenSafePointClaimsReadiness() {
        ExecutionCheckpoint checkpoint = checkpoint(
                ExecutionStatus.PAUSED,
                Map.of("andalus.runtime.react-safe-point", Map.of(
                        "schemaVersion", 1,
                        "completedModelSteps", 3,
                        "boundary", "BETWEEN_PROVIDER_OPERATIONS",
                        "continuationRestorationAvailable", true)));

        UnsupportedOperationException failure = assertThrows(
                UnsupportedOperationException.class,
                () -> AgentExecutionService.requireContinuationSnapshot(checkpoint));

        assertEquals(
                "The checkpoint has no versioned agent continuation snapshot.",
                failure.getMessage());
    }

    @Test
    void rejectsNonPausedCheckpointBeforeReadingContinuationMetadata() {
        ExecutionCheckpoint checkpoint = checkpoint(ExecutionStatus.RUNNING, Map.of());

        assertThrows(
                IllegalStateException.class,
                () -> AgentExecutionService.requireContinuationSnapshot(checkpoint));
    }

    private static ExecutionCheckpoint checkpoint(
            ExecutionStatus status, Map<String, Object> metadata) {
        return new ExecutionCheckpoint(
                ExecutionCheckpointId.create(),
                "execution-1",
                status,
                ExecutionPhase.INFERENCE,
                0,
                ExecutionAttemptId.of("attempt-1"),
                3,
                AgentContext.builder().sessionId("session-1").build(),
                Instant.parse("2026-12-27T00:00:00Z"),
                metadata);
    }
}
