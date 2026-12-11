package tech.kayys.andalus.execution.snapshot;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import tech.kayys.andalus.execution.ExecutionAttemptId;
import tech.kayys.andalus.execution.ExecutionCheckpoint;
import tech.kayys.andalus.execution.ExecutionCheckpointId;
import tech.kayys.andalus.execution.ExecutionPhase;
import tech.kayys.andalus.execution.ExecutionStatus;
import tech.kayys.andalus.execution.snapshot.CheckpointValueCodec.CheckpointValue;

/**
 * Versioned codec for the complete lifecycle checkpoint envelope.
 *
 * <p>The aggregate context is encoded by AgentContextCheckpointCodec. Caller
 * ownership and security metadata remain in this envelope and are never
 * reconstructed from AgentContext.</p>
 *
 * <p>Schema v2 persists the stable identity of the execution attempt. Schema v1
 * remains readable, but cannot restore an attempt identity that was never stored;
 * decoding a v1 value allocates a new identity which is persisted by the next
 * checkpoint write.</p>
 */
public final class ExecutionCheckpointEnvelopeCodec {
    public static final int LEGACY_SCHEMA_VERSION = 1;
    public static final int SCHEMA_VERSION = 2;

    private final AgentContextCheckpointCodec contexts;
    private final CheckpointValueCodec values;

    public ExecutionCheckpointEnvelopeCodec(
            AgentContextCheckpointCodec contexts,
            CheckpointValueCodec values) {
        this.contexts = Objects.requireNonNull(contexts, "contexts");
        this.values = Objects.requireNonNull(values, "values");
    }

    public ExecutionCheckpointValue encode(ExecutionCheckpoint checkpoint) {
        Objects.requireNonNull(checkpoint, "checkpoint");
        Map<String, CheckpointValue> metadata = new LinkedHashMap<>();
        checkpoint.metadata().forEach((key, value) -> metadata.put(key, values.encode(value)));
        return new ExecutionCheckpointValue(
                SCHEMA_VERSION,
                checkpoint.checkpointId().value(),
                checkpoint.executionId(),
                checkpoint.status().name(),
                checkpoint.phase().name(),
                checkpoint.attempt(),
                checkpoint.attemptId().value(),
                checkpoint.iteration(),
                contexts.encode(checkpoint.context()),
                checkpoint.createdAt().toString(),
                metadata);
    }

    public ExecutionCheckpoint decode(ExecutionCheckpointValue value) {
        Objects.requireNonNull(value, "value");
        ExecutionAttemptId attemptId = switch (value.schemaVersion()) {
            case LEGACY_SCHEMA_VERSION -> ExecutionAttemptId.create();
            case SCHEMA_VERSION -> {
                if (value.attemptId() == null || value.attemptId().isBlank()) {
                    throw new IllegalArgumentException("Schema v2 execution checkpoint requires attemptId");
                }
                yield ExecutionAttemptId.of(value.attemptId());
            }
            default -> throw new IllegalArgumentException(
                    "Unsupported execution checkpoint envelope schema version: " + value.schemaVersion());
        };
        Map<String, Object> metadata = new LinkedHashMap<>();
        value.metadata().forEach((key, encoded) -> metadata.put(key, values.decode(encoded)));
        return new ExecutionCheckpoint(
                new ExecutionCheckpointId(value.checkpointId()),
                value.executionId(),
                ExecutionStatus.valueOf(value.status()),
                ExecutionPhase.valueOf(value.phase()),
                value.attempt(),
                attemptId,
                value.iteration(),
                Objects.requireNonNull(contexts.decode(value.context()), "checkpoint context"),
                Instant.parse(value.createdAt()),
                Collections.unmodifiableMap(metadata));
    }

    public record ExecutionCheckpointValue(
            int schemaVersion,
            String checkpointId,
            String executionId,
            String status,
            String phase,
            int attempt,
            String attemptId,
            int iteration,
            AgentContextCheckpointCodec.AgentContextValue context,
            String createdAt,
            Map<String, CheckpointValue> metadata) {
        /**
         * Source-compatible constructor for schema-v1 values that predate
         * persisted attempt identity.
         */
        public ExecutionCheckpointValue(
                int schemaVersion,
                String checkpointId,
                String executionId,
                String status,
                String phase,
                int attempt,
                int iteration,
                AgentContextCheckpointCodec.AgentContextValue context,
                String createdAt,
                Map<String, CheckpointValue> metadata) {
            this(schemaVersion, checkpointId, executionId, status, phase, attempt,
                    null, iteration, context, createdAt, metadata);
        }

        public ExecutionCheckpointValue {
            Objects.requireNonNull(checkpointId, "checkpointId");
            Objects.requireNonNull(executionId, "executionId");
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(phase, "phase");
            Objects.requireNonNull(context, "context");
            Objects.requireNonNull(createdAt, "createdAt");
            if (schemaVersion == SCHEMA_VERSION && (attemptId == null || attemptId.isBlank())) {
                throw new IllegalArgumentException("Schema v2 execution checkpoint requires attemptId");
            }
            metadata = metadata == null ? Map.of()
                    : Collections.unmodifiableMap(new LinkedHashMap<>(metadata));
        }
    }
}
