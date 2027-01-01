package tech.kayys.andalus.execution.core.recovery;

import tech.kayys.andalus.execution.recovery.*;

import java.util.Objects;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;

public class DefaultExecutionRecoveryCoordinator implements ExecutionRecoveryCoordinator {

    private final RecoveryManager recoveryManager;

    public DefaultExecutionRecoveryCoordinator(RecoveryManager recoveryManager) {
        this.recoveryManager = Objects.requireNonNull(recoveryManager, "recoveryManager cannot be null");
    }


    @Override
    public RecoveryAssessment assess(String tenantId, String executionId) {
        requireTenantAndExecution(tenantId, executionId);
        var latest = tenantCheckpointStore().getLatest(tenantId, executionId);
        if (latest.isPresent()) {
            var checkpoint = latest.get();
            if (!executionId.equals(checkpoint.executionId())) {
                return new RecoveryAssessment(executionId, false, RecoveryMode.ABORT, Optional.empty(),
                        "Checkpoint store returned a checkpoint for a different execution", tenantId);
            }
            return new RecoveryAssessment(executionId, true, RecoveryMode.RESUME, latest,
                    "Checkpoint " + checkpoint.checkpointId() + " available for resumption", tenantId);
        }
        return new RecoveryAssessment(executionId, true, RecoveryMode.RESTART, Optional.empty(),
                "No checkpoint found; clean restart recommended", tenantId);
    }

    @Override
    public RecoveryPlan plan(String tenantId, String executionId, RecoveryAssessment assessment) {
        requireTenantAndExecution(tenantId, executionId);
        Objects.requireNonNull(assessment, "assessment cannot be null");
        if (!executionId.equals(assessment.executionId())) {
            throw new IllegalArgumentException("assessment executionId does not match requested execution");
        }
        if (!assessment.isTenantScoped() || !tenantId.equals(assessment.tenantId())) {
            throw new IllegalArgumentException("Recovery assessment tenant does not match the authenticated tenant");
        }
        var current = tenantCheckpointStore().getLatest(tenantId, executionId);
        if (!sameCheckpoint(assessment.latestCheckpoint(), current)) {
            throw new IllegalStateException("Recovery assessment is stale; reassess before planning");
        }
        if (!assessment.recoverable() || assessment.recommendedMode() == RecoveryMode.ABORT) {
            return new RecoveryPlan(executionId, RecoveryMode.ABORT, Optional.empty(), Map.of(), Map.of(), Instant.now(), tenantId);
        }
        if (assessment.recommendedMode() == RecoveryMode.RESUME && assessment.latestCheckpoint().isEmpty()) {
            throw new IllegalArgumentException("RESUME recovery requires a checkpoint");
        }
        if (assessment.recommendedMode() == RecoveryMode.RESTART && current.isPresent()) {
            throw new IllegalArgumentException("RESTART recovery cannot discard an available checkpoint");
        }
        return new RecoveryPlan(executionId, assessment.recommendedMode(),
                assessment.latestCheckpoint().map(tech.kayys.andalus.execution.checkpoint.ExecutionCheckpoint::checkpointId),
                Map.of("workspaceLease", "required"), Map.of("fencingToken", "required"), Instant.now(), tenantId);
    }

    private tech.kayys.andalus.execution.checkpoint.CheckpointStore tenantCheckpointStore() {
        if (recoveryManager instanceof DefaultRecoveryManager manager) {
            return manager.checkpointStore();
        }
        throw new UnsupportedOperationException(
                "Tenant-scoped recovery requires a recovery manager with tenant-scoped checkpoint access");
    }

    private static boolean sameCheckpoint(Optional<tech.kayys.andalus.execution.checkpoint.ExecutionCheckpoint> left,
            Optional<tech.kayys.andalus.execution.checkpoint.ExecutionCheckpoint> right) {
        if (left.isEmpty() || right.isEmpty()) {
            return left.isEmpty() && right.isEmpty();
        }
        return left.get().checkpointId().equals(right.get().checkpointId())
                && left.get().sequence() == right.get().sequence();
    }

    private static void requireTenantAndExecution(String tenantId, String executionId) {
        if (tenantId == null || tenantId.isBlank() || executionId == null || executionId.isBlank()) {
            throw new IllegalArgumentException("tenantId and executionId must not be blank");
        }
    }

    @Override
    public RecoveryResult execute(String tenantId, RecoveryPlan plan) {
        requireTenantAndExecution(tenantId, Objects.requireNonNull(plan, "plan cannot be null").executionId());
        if (!plan.isTenantScoped() || !tenantId.equals(plan.tenantId())) {
            throw new IllegalArgumentException("Recovery plan tenant does not match the authenticated tenant");
        }
        return recoveryManager.recover(tenantId, plan);
    }

    @Override
    public RecoveryAssessment assess(String executionId) {
        return recoveryManager.assess(executionId);
    }

    @Override
    public RecoveryPlan plan(String executionId, RecoveryAssessment assessment) {
        return recoveryManager.plan(executionId, assessment);
    }

    @Override
    public RecoveryResult execute(RecoveryPlan plan) {
        return recoveryManager.recover(plan);
    }
}
