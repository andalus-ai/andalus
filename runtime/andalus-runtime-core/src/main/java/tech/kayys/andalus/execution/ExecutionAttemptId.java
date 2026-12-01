package tech.kayys.andalus.execution;

import java.util.Objects;
import java.util.UUID;

/**
 * Stable identity for one execution attempt.
 *
 * <p>An attempt ID is shared by every lifecycle checkpoint written during the
 * same attempt. A retry receives a new ID even when it belongs to the same
 * logical execution.</p>
 */
public record ExecutionAttemptId(String value) {

    public ExecutionAttemptId {
        Objects.requireNonNull(value, "value");
        if (value.isBlank()) {
            throw new IllegalArgumentException("value must not be blank");
        }
    }

    public static ExecutionAttemptId create() {
        return new ExecutionAttemptId(UUID.randomUUID().toString());
    }

    public static ExecutionAttemptId of(String value) {
        return new ExecutionAttemptId(value);
    }
}
