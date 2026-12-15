package tech.kayys.andalus.execution;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigInteger;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import tech.kayys.andalus.execution.lifecycle.ExecutionSemantics;

class ExecutionStateSnapshotTest {

    private static final Instant STARTED_AT = Instant.parse("2026-12-01T10:00:00Z");

    @Test
    void readsValidVersionedSnapshot() {
        ExecutionStateSnapshot snapshot = snapshot();

        assertThat(ExecutionStateSnapshot.fromMetadata(
                Map.of(ExecutionStateSnapshot.METADATA_KEY, metadata(snapshot))))
                .contains(snapshot);
    }

    @Test
    void rejectsUnsupportedSnapshotVersion() {
        Map<String, Object> value = metadata(snapshot());
        value.put("schemaVersion", 2);

        assertThatThrownBy(() -> ExecutionStateSnapshot.fromMetadata(
                Map.of(ExecutionStateSnapshot.METADATA_KEY, value)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unsupported execution state snapshot schema");
    }

    @Test
    void rejectsFractionalTokenCountersInsteadOfTruncating() {
        Map<String, Object> value = metadata(snapshot());
        value.put("inputTokens", 12.5d);

        assertThatThrownBy(() -> ExecutionStateSnapshot.fromMetadata(
                Map.of(ExecutionStateSnapshot.METADATA_KEY, value)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("must be an integer");
    }

    @Test
    void rejectsTokenCountersOutsideLongRange() {
        Map<String, Object> value = metadata(snapshot());
        value.put("outputTokens", BigInteger.valueOf(Long.MAX_VALUE).add(BigInteger.ONE));

        assertThatThrownBy(() -> ExecutionStateSnapshot.fromMetadata(
                Map.of(ExecutionStateSnapshot.METADATA_KEY, value)))
                .isInstanceOf(ArithmeticException.class);
    }

    @Test
    void rejectsNegativeTokenCounters() {
        Map<String, Object> value = metadata(snapshot());
        value.put("inputTokens", -1L);

        assertThatThrownBy(() -> ExecutionStateSnapshot.fromMetadata(
                Map.of(ExecutionStateSnapshot.METADATA_KEY, value)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Token counters must not be negative");
    }

    @Test
    void treatsAbsentSnapshotAsLegacyCheckpoint() {
        assertThat(ExecutionStateSnapshot.fromMetadata(Map.of())).isEmpty();
        assertThat(ExecutionStateSnapshot.fromMetadata(null)).isEmpty();
    }

    private static ExecutionStateSnapshot snapshot() {
        return new ExecutionStateSnapshot(
                ExecutionStateSnapshot.SCHEMA_VERSION,
                "event-1",
                "provider/model",
                100,
                25,
                STARTED_AT,
                STARTED_AT.plusSeconds(30),
                STARTED_AT.plusSeconds(600),
                STARTED_AT.plusSeconds(20),
                "idempotency-1",
                ExecutionSemantics.EXACTLY_ONCE);
    }

    private static Map<String, Object> metadata(ExecutionStateSnapshot snapshot) {
        return new HashMap<>(snapshot.toMetadataValue());
    }
}
