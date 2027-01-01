package tech.kayys.andalus.execution;

import java.util.Optional;
import tech.kayys.andalus.execution.event.ExecutionEvent;

/**
 * Atomic persistence boundary for the current execution state and its lifecycle event.
 *
 * <p>Implementations must commit the new versioned state and event together,
 * or commit neither. The expected version is a compare-and-set fence across
 * runtime instances: zero means that no record is expected to exist.</p>
 *
 * <p>This contract does not claim atomicity with checkpoint persistence or
 * external side effects. Those require explicit participation in the same
 * transaction and are intentionally outside this first capability.</p>
 */
public interface ExecutionLifecycleTransaction {

    Optional<ExecutionLifecycleRecord> load(String tenantId, String executionId);

    /**
     * Commits the next state and its corresponding immutable event atomically.
     *
     * @param tenantId trusted tenant scope supplied by the runtime
     * @param expectedVersion current version observed by the caller, or zero if absent
     * @param nextState complete next in-process state projection
     * @param event immutable event describing the state transition
     * @return the committed record with its incremented version
     * @throws java.util.ConcurrentModificationException if the expected version is stale
     */
    ExecutionLifecycleRecord commit(
            String tenantId,
            long expectedVersion,
            AgentExecutionState nextState,
            ExecutionEvent event);
}
