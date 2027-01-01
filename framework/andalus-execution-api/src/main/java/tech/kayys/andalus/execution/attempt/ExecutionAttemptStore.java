package tech.kayys.andalus.execution.attempt;

import tech.kayys.andalus.execution.mobility.FencingToken;

import java.util.List;
import java.util.Optional;

/**
 * Durable persistence port for physical execution attempts and their lineage.
 * Implementations must reject stale fencing generations and duplicate attempt IDs.
 */
public interface ExecutionAttemptStore {

    /** Persist a newly claimed attempt and its immutable lineage under the active fencing token. */
    void save(ExecutionAttempt attempt, AttemptLineage lineage, FencingToken fencingToken);

    /**
     * Update an existing attempt state under the same active fencing generation.
     * Implementations must enforce legal state transitions and reject stale tokens.
     */
    default void updateState(AttemptId attemptId, AttemptState newState, FencingToken fencingToken) {
        throw new UnsupportedOperationException("This attempt store does not support fenced state updates");
    }

    Optional<ExecutionAttempt> get(AttemptId attemptId);

    Optional<ExecutionAttempt> getLatest(String executionId);

    Optional<AttemptLineage> getLineage(AttemptId attemptId);

    List<ExecutionAttempt> list(String executionId);
    /**
     * Tenant-scoped attempt persistence. Implementations must partition attempt IDs,
     * execution ordering, lineage and fencing validation by tenant.
     */
    default void save(String tenantId, ExecutionAttempt attempt, AttemptLineage lineage, FencingToken fencingToken) {
        requireTenant(tenantId);
        if (attempt == null || lineage == null) {
            throw new IllegalArgumentException("attempt and lineage cannot be null");
        }
        if (!attempt.executionId().equals(lineage.executionId()) || !attempt.attemptId().equals(lineage.attemptId())) {
            throw new IllegalArgumentException("attempt and lineage identities must match");
        }
        throw new UnsupportedOperationException("This attempt store does not support tenant-scoped writes");
    }

    default void updateState(String tenantId, AttemptId attemptId, AttemptState newState, FencingToken fencingToken) {
        requireTenant(tenantId);
        if (attemptId == null || newState == null) {
            throw new IllegalArgumentException("attemptId and newState cannot be null");
        }
        throw new UnsupportedOperationException("This attempt store does not support tenant-scoped state updates");
    }

    default Optional<ExecutionAttempt> get(String tenantId, AttemptId attemptId) {
        requireTenant(tenantId);
        if (attemptId == null) {
            throw new IllegalArgumentException("attemptId cannot be null");
        }
        throw new UnsupportedOperationException("This attempt store does not support tenant-scoped reads");
    }

    default Optional<ExecutionAttempt> getLatest(String tenantId, String executionId) {
        requireTenantExecution(tenantId, executionId);
        throw new UnsupportedOperationException("This attempt store does not support tenant-scoped reads");
    }

    default Optional<AttemptLineage> getLineage(String tenantId, AttemptId attemptId) {
        requireTenant(tenantId);
        if (attemptId == null) {
            throw new IllegalArgumentException("attemptId cannot be null");
        }
        throw new UnsupportedOperationException("This attempt store does not support tenant-scoped reads");
    }

    default List<ExecutionAttempt> list(String tenantId, String executionId) {
        requireTenantExecution(tenantId, executionId);
        throw new UnsupportedOperationException("This attempt store does not support tenant-scoped listing");
    }

    private static void requireTenant(String tenantId) {
        if (tenantId == null || tenantId.isBlank() || !tenantId.equals(tenantId.trim())) {
            throw new IllegalArgumentException("tenantId must be non-blank and trimmed");
        }
    }

    private static void requireTenantExecution(String tenantId, String executionId) {
        requireTenant(tenantId);
        if (executionId == null || executionId.isBlank() || !executionId.equals(executionId.trim())) {
            throw new IllegalArgumentException("executionId must be non-blank and trimmed");
        }
    }

}
