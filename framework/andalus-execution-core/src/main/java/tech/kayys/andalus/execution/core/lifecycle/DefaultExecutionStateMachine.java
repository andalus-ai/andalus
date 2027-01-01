package tech.kayys.andalus.execution.core.lifecycle;

import tech.kayys.andalus.execution.lifecycle.*;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Thread-safe execution state machine with transition rule validation.
 */
public class DefaultExecutionStateMachine implements ExecutionStateMachine {

    private final Map<String, ExecutionState> stateMap = new ConcurrentHashMap<>();
    private final Map<String, List<ExecutionTransition>> historyMap = new ConcurrentHashMap<>();
    private final Map<TenantExecutionKey, ExecutionState> tenantStateMap = new ConcurrentHashMap<>();
    private final Map<TenantExecutionKey, List<ExecutionTransition>> tenantHistoryMap = new ConcurrentHashMap<>();

    private record TenantExecutionKey(String tenantId, String executionId) {}

    private static final Map<ExecutionState, Set<ExecutionState>> ALLOWED_TRANSITIONS = new EnumMap<>(ExecutionState.class);

    static {
        ALLOWED_TRANSITIONS.put(ExecutionState.CREATED, Set.of(ExecutionState.ADMITTED, ExecutionState.CANCELLED, ExecutionState.FAILED));
        ALLOWED_TRANSITIONS.put(ExecutionState.ADMITTED, Set.of(ExecutionState.STARTING, ExecutionState.CANCELLED, ExecutionState.FAILED));
        ALLOWED_TRANSITIONS.put(ExecutionState.STARTING, Set.of(ExecutionState.RUNNING, ExecutionState.FAILED, ExecutionState.CRASHED));
        ALLOWED_TRANSITIONS.put(ExecutionState.RUNNING, Set.of(
                ExecutionState.CHECKPOINTING,
                ExecutionState.PAUSED,
                ExecutionState.COMPLETED,
                ExecutionState.FAILED,
                ExecutionState.CRASHED,
                ExecutionState.LOST,
                ExecutionState.PREEMPTED,
                ExecutionState.CANCELLED
        ));
        ALLOWED_TRANSITIONS.put(ExecutionState.CHECKPOINTING, Set.of(
                ExecutionState.RUNNING,
                ExecutionState.PAUSED,
                ExecutionState.FAILED,
                ExecutionState.CRASHED
        ));
        ALLOWED_TRANSITIONS.put(ExecutionState.PAUSED, Set.of(ExecutionState.RESUMING, ExecutionState.CANCELLED));
        ALLOWED_TRANSITIONS.put(ExecutionState.RESUMING, Set.of(ExecutionState.RUNNING, ExecutionState.FAILED, ExecutionState.CRASHED));
        ALLOWED_TRANSITIONS.put(ExecutionState.CRASHED, Set.of(ExecutionState.RECOVERABLE, ExecutionState.FAILED));
        ALLOWED_TRANSITIONS.put(ExecutionState.LOST, Set.of(ExecutionState.RECOVERABLE, ExecutionState.FAILED));
        ALLOWED_TRANSITIONS.put(ExecutionState.PREEMPTED, Set.of(ExecutionState.RECOVERABLE, ExecutionState.CANCELLED));
        ALLOWED_TRANSITIONS.put(ExecutionState.RECOVERABLE, Set.of(ExecutionState.RESUMING, ExecutionState.STARTING, ExecutionState.FAILED));
        ALLOWED_TRANSITIONS.put(ExecutionState.COMPLETED, Set.of());
        ALLOWED_TRANSITIONS.put(ExecutionState.FAILED, Set.of());
        ALLOWED_TRANSITIONS.put(ExecutionState.CANCELLED, Set.of());
    }

    @Override
    public ExecutionState state(String tenantId, String executionId) {
        TenantExecutionKey key = tenantKey(tenantId, executionId);
        return tenantStateMap.getOrDefault(key, ExecutionState.CREATED);
    }

    @Override
    public TransitionResult transition(String tenantId, String executionId, ExecutionTransition transition) {
        TenantExecutionKey key = tenantKey(tenantId, executionId);
        Objects.requireNonNull(transition, "transition cannot be null");

        AtomicBoolean transitioned = new AtomicBoolean(false);
        ExecutionState resultingState = tenantStateMap.compute(key, (ignored, current) -> {
            ExecutionState fromState = current == null ? ExecutionState.CREATED : current;
            if (fromState != transition.from() || !isValidTransition(fromState, transition.to())) {
                return fromState;
            }
            List<ExecutionTransition> history = tenantHistoryMap.computeIfAbsent(
                    key, unused -> Collections.synchronizedList(new ArrayList<>()));
            synchronized (history) {
                history.add(transition);
            }
            transitioned.set(true);
            return transition.to();
        });

        return transitioned.get()
                ? TransitionResult.success(transition.to())
                : TransitionResult.failure(resultingState,
                        "Invalid transition from " + transition.from() + " to " + transition.to());
    }

    @Override
    public List<ExecutionTransition> history(String tenantId, String executionId) {
        TenantExecutionKey key = tenantKey(tenantId, executionId);
        List<ExecutionTransition> history = tenantHistoryMap.get(key);
        if (history == null) {
            return List.of();
        }
        synchronized (history) {
            return List.copyOf(history);
        }
    }

    private static TenantExecutionKey tenantKey(String tenantId, String executionId) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("tenantId must not be blank");
        }
        if (executionId == null || executionId.isBlank()) {
            throw new IllegalArgumentException("executionId must not be blank");
        }
        return new TenantExecutionKey(tenantId, executionId);
    }

    public ExecutionState state(String executionId) {
        return stateMap.getOrDefault(executionId, ExecutionState.CREATED);
    }

    public TransitionResult transition(String executionId, ExecutionTransition transition) {
        Objects.requireNonNull(executionId, "executionId cannot be null");
        Objects.requireNonNull(transition, "transition cannot be null");

        return stateMap.compute(executionId, (id, current) -> {
            ExecutionState fromState = current == null ? ExecutionState.CREATED : current;
            if (fromState != transition.from()) {
                return fromState;
            }

            if (!isValidTransition(fromState, transition.to())) {
                return fromState;
            }

            historyMap.computeIfAbsent(executionId, k -> new ArrayList<>()).add(transition);
            return transition.to();
        }).equals(transition.to())
                ? TransitionResult.success(transition.to())
                : TransitionResult.failure(state(executionId), "Invalid transition from " + transition.from() + " to " + transition.to());
    }

    @Override
    public boolean isValidTransition(ExecutionState from, ExecutionState to) {
        Set<ExecutionState> allowed = ALLOWED_TRANSITIONS.get(from);
        return allowed != null && allowed.contains(to);
    }

    public List<ExecutionTransition> history(String executionId) {
        List<ExecutionTransition> list = historyMap.get(executionId);
        return list == null ? List.of() : List.copyOf(list);
    }

    private record TenantExecutionKey(String tenantId, String executionId) {}
    private final Map<TenantExecutionKey, ExecutionState> tenantStateMap = new ConcurrentHashMap<>();
    private final Map<TenantExecutionKey, List<ExecutionTransition>> tenantHistoryMap = new ConcurrentHashMap<>();

    @Override
    public ExecutionState state(String tenantId, String executionId) {
        TenantExecutionKey key = tenantKey(tenantId, executionId);
        return tenantStateMap.getOrDefault(key, ExecutionState.CREATED);
    }

    @Override
    public TransitionResult transition(String tenantId, String executionId, ExecutionTransition transition) {
        TenantExecutionKey key = tenantKey(tenantId, executionId);
        Objects.requireNonNull(transition, "transition cannot be null");
        AtomicBoolean transitioned = new AtomicBoolean(false);
        ExecutionState next = tenantStateMap.compute(key, (ignored, current) -> {
            ExecutionState fromState = current == null ? ExecutionState.CREATED : current;
            if (fromState != transition.from() || !isValidTransition(fromState, transition.to())) {
                return fromState;
            }
            List<ExecutionTransition> history = tenantHistoryMap.computeIfAbsent(key, unused ->
                    Collections.synchronizedList(new ArrayList<>()));
            history.add(transition);
            transitioned.set(true);
            return transition.to();
        });
        return transitioned.get()
                ? TransitionResult.success(transition.to())
                : TransitionResult.failure(next,
                        "Invalid transition from " + transition.from() + " to " + transition.to());
    }

    @Override
    public List<ExecutionTransition> history(String tenantId, String executionId) {
        TenantExecutionKey key = tenantKey(tenantId, executionId);
        List<ExecutionTransition> history = tenantHistoryMap.get(key);
        if (history == null) {
            return List.of();
        }
        synchronized (history) {
            return List.copyOf(history);
        }
    }

    private static TenantExecutionKey tenantKey(String tenantId, String executionId) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("tenantId must not be blank");
        }
        if (executionId == null || executionId.isBlank()) {
            throw new IllegalArgumentException("executionId must not be blank");
        }
        return new TenantExecutionKey(tenantId, executionId);
    }

}
