package tech.kayys.andalus.execution;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import tech.kayys.andalus.agent.AgentContext;

class ExecutionCheckpointContractTest {

    private static final AgentContext CONTEXT =
        AgentContext.builder().sessionId("checkpoint-contract-session").build();

    @Test
    void acceptsZeroBasedAttemptAndIterationCounters() {
        ExecutionCheckpoint checkpoint = checkpoint("execution-1", 0, 0, Map.of());

        assertThat(checkpoint.attempt()).isZero();
        assertThat(checkpoint.iteration()).isZero();
    }

    @Test
    void rejectsBlankExecutionId() {
        assertThatThrownBy(() -> checkpoint("  ", 0, 0, Map.of()))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("executionId must not be blank");
    }

    @Test
    void rejectsNegativeAttempt() {
        assertThatThrownBy(() -> checkpoint("execution-1", -1, 0, Map.of()))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("attempt must not be negative");
    }

    @Test
    void rejectsNegativeIteration() {
        assertThatThrownBy(() -> checkpoint("execution-1", 0, -1, Map.of()))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("iteration must not be negative");
    }

    @Test
    void normalizesNullMetadataAndDefensivelyCopiesMetadata() {
        ExecutionCheckpoint withoutMetadata = checkpoint("execution-1", 0, 0, null);
        assertThat(withoutMetadata.metadata()).isEmpty();

        Map<String, Object> mutable = new HashMap<>();
        mutable.put("origin", "test");
        ExecutionCheckpoint withMetadata = checkpoint("execution-2", 0, 0, mutable);
        mutable.put("origin", "mutated");

        assertThat(withMetadata.metadata()).containsEntry("origin", "test");
        assertThatThrownBy(() -> withMetadata.metadata().put("other", "value"))
            .isInstanceOf(UnsupportedOperationException.class);
    }

    private static ExecutionCheckpoint checkpoint(
        String executionId,
        int attempt,
        int iteration,
        Map<String, Object> metadata
    ) {
        return new ExecutionCheckpoint(
            ExecutionCheckpointId.create(),
            executionId,
            ExecutionStatus.RUNNING,
            ExecutionPhase.INFERENCE,
            attempt,
            iteration,
            CONTEXT,
            Instant.parse("2026-12-01T00:00:00Z"),
            metadata
        );
    }
}
