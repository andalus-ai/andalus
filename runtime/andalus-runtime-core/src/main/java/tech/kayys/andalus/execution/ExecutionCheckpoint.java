package tech.kayys.andalus.execution;

import tech.kayys.andalus.agent.AgentContext;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

/**
 * A lifecycle checkpoint for an agent execution.
 *
 * <p>The checkpoint combines the agent context snapshot with the
 * execution position required to reason about recovery. The attempt identity
 * remains stable across checkpoints in one attempt and changes for a retry.</p>
 */
public record ExecutionCheckpoint(
    ExecutionCheckpointId checkpointId,
    String executionId,
    ExecutionStatus status,
    ExecutionPhase phase,
    int attempt,
    ExecutionAttemptId attemptId,
    int iteration,
    AgentContext context,
    Instant createdAt,
    Map<String, Object> metadata
) {

    /**
     * Source-compatible constructor for existing callers. Callers that need
     * cross-checkpoint attempt correlation should use the explicit attemptId
     * constructor or the corresponding factory overload.
     */
    public ExecutionCheckpoint(
        ExecutionCheckpointId checkpointId,
        String executionId,
        ExecutionStatus status,
        ExecutionPhase phase,
        int attempt,
        int iteration,
        AgentContext context,
        Instant createdAt,
        Map<String, Object> metadata
    ) {
        this(checkpointId, executionId, status, phase, attempt,
            ExecutionAttemptId.create(), iteration, context, createdAt, metadata);
    }

    public ExecutionCheckpoint {
        Objects.requireNonNull(checkpointId, "checkpointId");
        Objects.requireNonNull(executionId, "executionId");
        if (executionId.isBlank()) {
            throw new IllegalArgumentException("executionId must not be blank");
        }
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(phase, "phase");
        if (attempt < 0) {
            throw new IllegalArgumentException("attempt must not be negative");
        }
        Objects.requireNonNull(attemptId, "attemptId");
        if (iteration < 0) {
            throw new IllegalArgumentException("iteration must not be negative");
        }
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(createdAt, "createdAt");

        metadata = metadata == null
            ? Map.of()
            : Map.copyOf(metadata);
    }

    public static ExecutionCheckpoint of(
        String executionId,
        ExecutionStatus status,
        ExecutionPhase phase,
        int attempt,
        int iteration,
        AgentContext context
    ) {
        return of(executionId, status, phase, attempt, ExecutionAttemptId.create(),
            iteration, context, Map.of());
    }

    public static ExecutionCheckpoint of(
        String executionId,
        ExecutionStatus status,
        ExecutionPhase phase,
        int attempt,
        int iteration,
        AgentContext context,
        Map<String, Object> metadata
    ) {
        return of(executionId, status, phase, attempt, ExecutionAttemptId.create(),
            iteration, context, metadata);
    }

    public static ExecutionCheckpoint of(
        String executionId,
        ExecutionStatus status,
        ExecutionPhase phase,
        int attempt,
        ExecutionAttemptId attemptId,
        int iteration,
        AgentContext context,
        Map<String, Object> metadata
    ) {
        return new ExecutionCheckpoint(
            ExecutionCheckpointId.create(),
            executionId,
            status,
            phase,
            attempt,
            attemptId,
            iteration,
            context,
            Instant.now(),
            metadata
        );
    }
}
