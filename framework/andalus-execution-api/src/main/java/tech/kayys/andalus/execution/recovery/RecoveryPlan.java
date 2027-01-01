package tech.kayys.andalus.execution.recovery;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Immutable recovery intent. Tenant-scoped plans carry the authenticated tenant
 * coordinate through the execution boundary; legacy plans remain explicitly unscoped.
 */
public record RecoveryPlan(
        String executionId,
        RecoveryMode mode,
        Optional<String> checkpointId,
        Map<String, Object> requiredResources,
        Map<String, Object> coordinationRequirements,
        Instant plannedAt,
        String tenantId
) {
    /**
     * Compatibility constructor for existing single-tenant callers.
     * Such plans are unscoped and must not be used by tenant-scoped recovery APIs.
     */
    public RecoveryPlan(
            String executionId,
            RecoveryMode mode,
            Optional<String> checkpointId,
            Map<String, Object> requiredResources,
            Map<String, Object> coordinationRequirements,
            Instant plannedAt
    ) {
        this(executionId, mode, checkpointId, requiredResources, coordinationRequirements, plannedAt, null);
    }

    public RecoveryPlan {
        if (executionId == null || executionId.isBlank()) {
            throw new IllegalArgumentException("executionId must not be blank");
        }
        Objects.requireNonNull(mode, "mode cannot be null");
        checkpointId = checkpointId == null ? Optional.empty() : checkpointId;
        requiredResources = requiredResources == null ? Map.of() : Map.copyOf(requiredResources);
        coordinationRequirements = coordinationRequirements == null ? Map.of() : Map.copyOf(coordinationRequirements);
        if (tenantId != null && (tenantId.isBlank() || !tenantId.equals(tenantId.trim()))) {
            throw new IllegalArgumentException("tenantId must be non-blank and trimmed when supplied");
        }
    }

    public boolean isTenantScoped() {
        return tenantId != null;
    }
}
