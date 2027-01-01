package tech.kayys.andalus.execution.recovery;

public interface RecoveryManager {
    RecoveryAssessment assess(String executionId);
    RecoveryPlan plan(String executionId, RecoveryAssessment assessment);
    RecoveryResult recover(RecoveryPlan plan);

    /**
     * Executes a tenant-bound recovery plan.
     *
     * <p>Legacy managers must fail closed until all checkpoint, attempt, durable
     * state and lease operations enforce the same tenant scope.</p>
     */
    default RecoveryResult recover(String tenantId, RecoveryPlan plan) {
        throw new UnsupportedOperationException("Tenant-scoped recovery execution is not implemented");
    }
}
