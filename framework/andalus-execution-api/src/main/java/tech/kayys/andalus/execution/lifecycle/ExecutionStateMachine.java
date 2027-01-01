package tech.kayys.andalus.execution.lifecycle;

public interface ExecutionStateMachine {

    /** Tenant-scoped reads and writes fail closed until the implementation enforces tenant keys. */
    default ExecutionState state(String tenantId, String executionId) {
        throw new UnsupportedOperationException("Tenant-scoped execution state is not implemented");
    }

    default TransitionResult transition(String tenantId, String executionId, ExecutionTransition transition) {
        throw new UnsupportedOperationException("Tenant-scoped execution state is not implemented");
    }

    default java.util.List<ExecutionTransition> history(String tenantId, String executionId) {
        throw new UnsupportedOperationException("Tenant-scoped execution history is not implemented");
    }
    ExecutionState state(String executionId);
    TransitionResult transition(String executionId, ExecutionTransition transition);
    boolean isValidTransition(ExecutionState from, ExecutionState to);
}
