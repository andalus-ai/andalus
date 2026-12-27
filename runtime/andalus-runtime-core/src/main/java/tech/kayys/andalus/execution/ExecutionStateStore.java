package tech.kayys.andalus.execution;

import tech.kayys.andalus.agent.AgentContext;
import tech.kayys.andalus.agent.AgentResponse;
import tech.kayys.andalus.execution.lifecycle.ExecutionSemantics;

import java.time.Instant;
import java.util.Map;

/**
 * Execution state transition API.
 */
public interface ExecutionStateStore {

    AgentExecutionState get(String executionId);

    AgentExecutionState transition(
        String executionId,
        ExecutionPhase phase,
        Map<String, Object> metadata
    );

    AgentExecutionState transitionStatus(
        String executionId,
        ExecutionStatus expectedCurrent,
        ExecutionStatus newStatus
    );

    /**
     * Compatibility wrapper for a guarded lifecycle status transition.
     *
     * @deprecated Prefer {@link #transitionStatus(String, ExecutionStatus, ExecutionStatus)}
     *             so the expected current status is explicit and callers can
     *             handle concurrent transition conflicts.
     */
    @Deprecated(since = "2026.12", forRemoval = false)
    AgentExecutionState changeStatus(
        String executionId,
        ExecutionStatus status
    );

    AgentExecutionState incrementAttempt(
        String executionId
    );

    AgentExecutionState heartbeat(
        String executionId
    );

    AgentExecutionState configure(
        String executionId,
        Instant deadline,
        String idempotencyKey,
        ExecutionSemantics semantics
    );

    ExecutionCheckpoint checkpoint(
        String executionId,
        AgentContext context
    );

    /**
     * Checkpoints execution state with immutable metadata such as its owner identity.
     * Implementations that do not support metadata retain source compatibility.
     */
    default ExecutionCheckpoint checkpoint(
        String executionId,
        AgentContext context,
        Map<String, Object> metadata
    ) {
        return checkpoint(executionId, context);
    }

    default void checkpoint(AgentExecutionState state) {
        // Deprecated marker
    }


    /**
     * Persists a PAUSED lifecycle checkpoint before publishing PAUSED in the
     * local state projection. Implementations that cannot provide this ordering
     * must fail explicitly rather than emulate it with two independent writes.
     *
     * <p>This operation does not itself stop an execution loop. Callers must
     * invoke it only after the owning runtime has reached a cooperative safe
     * point and quiesced in-flight work.</p>
     */
    default ExecutionCheckpoint pauseAndCheckpoint(
            String executionId, AgentContext context, Map<String, Object> metadata) {
        throw new UnsupportedOperationException(
                "Atomic pause checkpointing is not supported by this ExecutionStateStore");
    }

    void complete(String executionId, AgentResponse response);

    void fail(String executionId, Throwable error);
}
