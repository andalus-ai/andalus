package tech.kayys.andalus.execution.recovery;

public interface ExecutionRecoveryCoordinator {

    /** Tenant-scoped recovery operations fail closed until the coordinator and stores enforce ownership. */
    default RecoveryAssessment assess(String tenantId, String executionId) {
        throw new UnsupportedOperationException("Tenant-scoped recovery is not implemented");
    }

    default RecoveryPlan plan(String tenantId, String executionId, RecoveryAssessment assessment) {
        throw new UnsupportedOperationException("Tenant-scoped recovery is not implemented");
    }

    default RecoveryResult execute(String tenantId, RecoveryPlan plan) {
        throw new UnsupportedOperationException("Tenant-scoped recovery is not implemented");
    }
    RecoveryAssessment assess(String executionId);
    RecoveryPlan plan(String executionId, RecoveryAssessment assessment);
    RecoveryResult execute(RecoveryPlan plan);
}
