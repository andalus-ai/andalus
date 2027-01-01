package tech.kayys.andalus.execution.recovery;

import tech.kayys.andalus.execution.checkpoint.ExecutionCheckpoint;

import java.util.Optional;

/**
 * Immutable recovery decision evidence. Tenant-scoped assessments retain the
 * tenant coordinate used to select their checkpoint evidence.
 */
public record RecoveryAssessment(
        String executionId,
        boolean recoverable,
        RecoveryMode recommendedMode,
        Optional<ExecutionCheckpoint> latestCheckpoint,
        String explanation,
        String tenantId
) {
    /** Compatibility constructor for legacy, unscoped recovery callers. */
    public RecoveryAssessment(
            String executionId,
            boolean recoverable,
            RecoveryMode recommendedMode,
            Optional<ExecutionCheckpoint> latestCheckpoint,
            String explanation
    ) {
        this(executionId, recoverable, recommendedMode, latestCheckpoint, explanation, null);
    }

    public RecoveryAssessment {
        if (executionId == null || executionId.isBlank()) {
            throw new IllegalArgumentException("executionId must not be blank");
        }
        if (recommendedMode == null) {
            throw new IllegalArgumentException("recommendedMode cannot be null");
        }
        latestCheckpoint = latestCheckpoint == null ? Optional.empty() : latestCheckpoint;
        if (tenantId != null && (tenantId.isBlank() || !tenantId.equals(tenantId.trim()))) {
            throw new IllegalArgumentException("tenantId must be non-blank and trimmed when supplied");
        }
    }

    public boolean isTenantScoped() {
        return tenantId != null;
    }
}
