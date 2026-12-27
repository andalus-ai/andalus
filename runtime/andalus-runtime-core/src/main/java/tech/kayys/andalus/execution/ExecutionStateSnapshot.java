package tech.kayys.andalus.execution;

import java.math.BigInteger;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import tech.kayys.andalus.execution.lifecycle.ExecutionSemantics;

/**
 * Versioned snapshot of lifecycle projection fields not represented by the
 * stable top-level ExecutionCheckpoint contract.
 *
 * <p>The value is stored under a reserved metadata key so schema-v1/v2
 * envelope readers remain compatible. The nested version is independently
 * validated and all values use the existing allow-listed checkpoint value
 * algebra.</p>
 */
public record ExecutionStateSnapshot(
        int schemaVersion,
        String lastEventId,
        String modelId,
        long inputTokens,
        long outputTokens,
        Instant startedAt,
        Instant updatedAt,
        Instant deadline,
        Instant lastHeartbeatAt,
        String idempotencyKey,
        ExecutionSemantics executionSemantics) {

    public static final int SCHEMA_VERSION = 1;
    public static final String METADATA_KEY = "andalus.runtime.execution-state-snapshot";

    public ExecutionStateSnapshot {
        if (schemaVersion != SCHEMA_VERSION) {
            throw new IllegalArgumentException("Unsupported execution state snapshot schema: " + schemaVersion);
        }
        if (inputTokens < 0 || outputTokens < 0) {
            throw new IllegalArgumentException("Token counters must not be negative");
        }
        Objects.requireNonNull(startedAt, "startedAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
        Objects.requireNonNull(executionSemantics, "executionSemantics");
    }

    public static ExecutionStateSnapshot from(AgentExecutionState state) {
        Objects.requireNonNull(state, "state");
        return new ExecutionStateSnapshot(
                SCHEMA_VERSION,
                state.lastEventId(),
                state.modelId(),
                state.inputTokens(),
                state.outputTokens(),
                state.startedAt(),
                state.updatedAt(),
                state.deadline(),
                state.lastHeartbeatAt(),
                state.idempotencyKey(),
                state.executionSemantics());
    }

    public Map<String, Object> toMetadataValue() {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("schemaVersion", schemaVersion);
        value.put("lastEventId", lastEventId);
        value.put("modelId", modelId);
        value.put("inputTokens", inputTokens);
        value.put("outputTokens", outputTokens);
        value.put("startedAt", startedAt);
        value.put("updatedAt", updatedAt);
        value.put("deadline", deadline);
        value.put("lastHeartbeatAt", lastHeartbeatAt);
        value.put("idempotencyKey", idempotencyKey);
        value.put("executionSemantics", executionSemantics.name());
        return Collections.unmodifiableMap(value);
    }

    public static Optional<ExecutionStateSnapshot> fromMetadata(Map<String, Object> metadata) {
        if (metadata == null || !metadata.containsKey(METADATA_KEY)) {
            return Optional.empty();
        }
        Object raw = metadata.get(METADATA_KEY);
        if (!(raw instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("Execution state snapshot metadata must be an object");
        }
        int version = Math.toIntExact(number(map, "schemaVersion"));
        return Optional.of(new ExecutionStateSnapshot(
                version,
                string(map, "lastEventId"),
                string(map, "modelId"),
                number(map, "inputTokens"),
                number(map, "outputTokens"),
                instant(map, "startedAt"),
                instant(map, "updatedAt"),
                nullableInstant(map, "deadline"),
                nullableInstant(map, "lastHeartbeatAt"),
                string(map, "idempotencyKey"),
                ExecutionSemantics.valueOf(Objects.requireNonNull(string(map, "executionSemantics"),
                        "executionSemantics"))));
    }

    private static long number(Map<?, ?> map, String key) {
        Object value = map.get(key);
        if (value instanceof BigInteger integer) {
            return integer.longValueExact();
        }
        if (value instanceof Byte || value instanceof Short || value instanceof Integer || value instanceof Long) {
            return ((Number) value).longValue();
        }
        throw new IllegalArgumentException(
                "Execution state snapshot field '" + key + "' must be an integer");
    }

    private static String string(Map<?, ?> map, String key) {
        Object value = map.get(key);
        if (value == null) return null;
        if (!(value instanceof String text)) {
            throw new IllegalArgumentException("Execution state snapshot field '" + key + "' must be a string");
        }
        return text;
    }

    private static Instant instant(Map<?, ?> map, String key) {
        Instant value = nullableInstant(map, key);
        return Objects.requireNonNull(value, key);
    }

    private static Instant nullableInstant(Map<?, ?> map, String key) {
        Object value = map.get(key);
        if (value == null) return null;
        if (value instanceof Instant instant) return instant;
        if (value instanceof String text) return Instant.parse(text);
        throw new IllegalArgumentException("Execution state snapshot field '" + key + "' must be an instant");
    }
}
