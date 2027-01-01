package tech.kayys.andalus.execution;

import java.util.Objects;

/**
 * Versioned, tenant-scoped current-state projection committed with a lifecycle event.
 *
 * <p>Version zero is reserved for the absence of a persisted record. A committed
 * record always has a positive version.</p>
 */
public record ExecutionLifecycleRecord(
        String tenantId,
        String executionId,
        long version,
        AgentExecutionState state) {

    public ExecutionLifecycleRecord {
        requireText(tenantId, "tenantId");
        requireText(executionId, "executionId");
        if (version < 1) {
            throw new IllegalArgumentException("version must be positive");
        }
        Objects.requireNonNull(state, "state");
        if (!executionId.equals(state.executionId())) {
            throw new IllegalArgumentException("state executionId does not match record executionId");
        }
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " cannot be blank");
        }
    }
}
