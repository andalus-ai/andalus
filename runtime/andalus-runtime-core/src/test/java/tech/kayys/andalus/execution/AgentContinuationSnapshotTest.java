package tech.kayys.andalus.execution;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tech.kayys.andalus.execution.snapshot.CheckpointValueCodec;

class AgentContinuationSnapshotTest {

    @Test
    void roundTripsThroughTheExistingAllowListedCheckpointValueAlgebra() {
        AgentContinuationSnapshot original = snapshot();
        CheckpointValueCodec codec = new CheckpointValueCodec();

        Object persistedValue = codec.decode(codec.encode(original.toMetadataValue()));
        AgentContinuationSnapshot restored = AgentContinuationSnapshot.fromMetadata(
                Map.of(AgentContinuationSnapshot.METADATA_KEY, persistedValue)).orElseThrow();

        assertThat(restored).isEqualTo(original);
        assertThat(restored.normalizedInvocation()).containsEntry("request", "summarize")
                .containsEntry("temperature", new java.math.BigDecimal("0.2"));
        assertThat(restored.cursor().safePoint())
                .isEqualTo(AgentContinuationSnapshot.SafePoint.BETWEEN_TOOL_AND_MODEL);
        assertThat(restored.tools()).containsExactly(new AgentContinuationSnapshot.ToolReference(
                "search", "revision-4", "b".repeat(64)));
    }

    @Test
    void schemaTwoPersistsExactHostOwnedDefinitionRevision() {
        AgentContinuationSnapshot original = snapshotWithWayangRevision();
        CheckpointValueCodec codec = new CheckpointValueCodec();

        Object persistedValue = codec.decode(codec.encode(original.toMetadataValue()));
        AgentContinuationSnapshot restored = AgentContinuationSnapshot.fromMetadata(
                Map.of(AgentContinuationSnapshot.METADATA_KEY, persistedValue)).orElseThrow();

        assertThat(restored).isEqualTo(original);
        assertThat(restored.hostDefinitionRevision()).isEqualTo(
                new AgentContinuationSnapshot.HostDefinitionRevision(
                        "wayang", "tenant-1", "AGENT", "agent-1", 7, "a".repeat(64), 1));
    }

    @Test
    void schemaOneCheckpointRemainsReadableWithoutInventingHostRevision() {
        AgentContinuationSnapshot legacy = new AgentContinuationSnapshot(
                1, "exec-1", "tenant-1", "subject-1", "USER",
                "agent-1", "revision-2", "a".repeat(64), "invocation-1", Map.of(),
                new AgentContinuationSnapshot.ExecutionBudgetSnapshot(10, 1000, 1000, null),
                new AgentContinuationSnapshot.ReactCursor(0, 0,
                        AgentContinuationSnapshot.SafePoint.BETWEEN_MODEL_AND_TOOL, null),
                new AgentContinuationSnapshot.ProviderModelReference(
                        "provider", "model", "config-3", "c".repeat(64)), List.of());

        AgentContinuationSnapshot restored = AgentContinuationSnapshot.fromMetadata(
                Map.of(AgentContinuationSnapshot.METADATA_KEY, legacy.toMetadataValue())).orElseThrow();

        assertThat(restored.schemaVersion()).isEqualTo(1);
        assertThat(restored.hostDefinitionRevision()).isNull();
    }

    @Test
    void rejectsCredentialLikeFieldsAtEveryInvocationDepth() {
        assertThatThrownBy(() -> new AgentContinuationSnapshot(
                AgentContinuationSnapshot.SCHEMA_VERSION, "exec-1", "tenant-1", "subject-1", "USER",
                "agent-1", "revision-2", "a".repeat(64), "invocation-1",
                Map.of("options", Map.of("apiKey", "must-not-persist")),
                new AgentContinuationSnapshot.ExecutionBudgetSnapshot(10, 1000, 1000, null),
                new AgentContinuationSnapshot.ReactCursor(0, 0,
                        AgentContinuationSnapshot.SafePoint.BETWEEN_MODEL_AND_TOOL, null),
                new AgentContinuationSnapshot.ProviderModelReference(
                        "provider", "model", "config-3", "c".repeat(64)), List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Credential-like invocation field");
    }

    @Test
    void rejectsInvalidDigestsAndNegativeCursorIndexes() {
        assertThatThrownBy(() -> new AgentContinuationSnapshot.ProviderModelReference(
                "provider", "model", "config-1", "not-a-digest"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("SHA-256");

        assertThatThrownBy(() -> new AgentContinuationSnapshot.ReactCursor(
                -1, 0, AgentContinuationSnapshot.SafePoint.AFTER_TOOL_RESULT, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("must not be negative");
    }

    @Test
    void rejectsUnsupportedSnapshotVersionsAndMissingMetadata() {
        assertThat(AgentContinuationSnapshot.fromMetadata(Map.of())).isEmpty();
        assertThatThrownBy(() -> new AgentContinuationSnapshot(
                99, "exec-1", "tenant-1", "subject-1", "USER",
                "agent-1", "revision-2", "a".repeat(64), "invocation-1", Map.of(),
                new AgentContinuationSnapshot.ExecutionBudgetSnapshot(10, 1000, 1000, null),
                new AgentContinuationSnapshot.ReactCursor(0, 0,
                        AgentContinuationSnapshot.SafePoint.BETWEEN_MODEL_AND_TOOL, null),
                new AgentContinuationSnapshot.ProviderModelReference(
                        "provider", "model", "config-3", "c".repeat(64)), List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unsupported agent continuation schema");
    }

    private AgentContinuationSnapshot snapshotWithWayangRevision() {
        return new AgentContinuationSnapshot(
                AgentContinuationSnapshot.SCHEMA_VERSION,
                "exec-1", "tenant-1", "subject-1", "USER",
                "agent-1", "revision-7", "a".repeat(64), "invocation-1",
                Map.of("request", "summarize"),
                new AgentContinuationSnapshot.ExecutionBudgetSnapshot(12, 8000, 2000, null),
                new AgentContinuationSnapshot.ReactCursor(
                        3, 2, AgentContinuationSnapshot.SafePoint.BETWEEN_TOOL_AND_MODEL, "tool-call-9"),
                new AgentContinuationSnapshot.ProviderModelReference(
                        "provider-local", "model-7b", "config-revision-3", "c".repeat(64)),
                List.of(),
                new AgentContinuationSnapshot.HostDefinitionRevision(
                        "wayang", "tenant-1", "AGENT", "agent-1", 7, "a".repeat(64), 1));
    }

    private AgentContinuationSnapshot snapshot() {
        return new AgentContinuationSnapshot(
                AgentContinuationSnapshot.SCHEMA_VERSION,
                "exec-1", "tenant-1", "subject-1", "USER",
                "agent-1", "revision-2", "a".repeat(64), "invocation-1",
                Map.of("request", "summarize", "temperature", 0.2,
                        "filters", List.of("docs", "notes")),
                new AgentContinuationSnapshot.ExecutionBudgetSnapshot(
                        12, 8000, 2000, Instant.parse("2026-12-20T00:00:00Z")),
                new AgentContinuationSnapshot.ReactCursor(
                        3, 2, AgentContinuationSnapshot.SafePoint.BETWEEN_TOOL_AND_MODEL, "tool-call-9"),
                new AgentContinuationSnapshot.ProviderModelReference(
                        "provider-local", "model-7b", "config-revision-3", "c".repeat(64)),
                List.of(new AgentContinuationSnapshot.ToolReference(
                        "search", "revision-4", "b".repeat(64))));
    }
}
