package tech.kayys.andalus.execution.checkpoint;

import tech.kayys.andalus.execution.attempt.AttemptId;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Checkpoint content before the store assigns its per-execution sequence.
 * The caller supplies a stable checkpoint ID so retries can be recognized.
 */
public record CheckpointDraft(
        String checkpointId,
        String executionId,
        AttemptId attemptId,
        byte[] payload,
        List<String> stateKeys,
        List<String> artifactIds,
        List<String> externalResourceUris,
        Instant timestamp,
        Map<String, Object> metadata
) {
    public CheckpointDraft {
        requireText(checkpointId, "checkpointId");
        requireText(executionId, "executionId");
        Objects.requireNonNull(attemptId, "attemptId cannot be null");
        Objects.requireNonNull(payload, "payload cannot be null");
        Objects.requireNonNull(timestamp, "timestamp cannot be null");
        payload = payload.clone();
        stateKeys = stateKeys == null ? List.of() : List.copyOf(stateKeys);
        artifactIds = artifactIds == null ? List.of() : List.copyOf(artifactIds);
        externalResourceUris = externalResourceUris == null ? List.of() : List.copyOf(externalResourceUris);
        metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
    }

    @Override
    public byte[] payload() {
        return payload.clone();
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
    }
}
