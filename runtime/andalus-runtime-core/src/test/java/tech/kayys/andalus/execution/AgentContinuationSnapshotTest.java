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
        assertThat(restored.schemaVersion()).isEqualTo(2);
        assertThat(restored.logicalAgentId()).isNull();
        assertThat(restored.definitionResourceId()).isNull();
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
        assertThat(restored.logicalAgentId()).isNull();
        assertThat(restored.definitionResourceId()).isNull();
    }

    @Test
    void rejectsCredentialLikeFieldsAtEveryInvocationDepth() {
        assertThatThrownBy(() -> new AgentContinuationSnapshot(
                AgentContinuationSnapshot.SCHEMA_VERSION, "exec-1", "tenant-1", "subject-1", "USER",
                "workspace-agent-1", "logical-agent-1", "resource-agent-1", "revision-2", "a".repeat(64), "invocation-1",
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
    void schemaThreeRequiresBothExplicitAgentIdentityValues() {
        assertThatThrownBy(() -> new AgentContinuationSnapshot(
                AgentContinuationSnapshot.SCHEMA_VERSION, "exec-1", "tenant-1", "subject-1", "USER",
                "workspace-agent-1", "revision-2", "a".repeat(64), "invocation-1", Map.of(),
                new AgentContinuationSnapshot.ExecutionBudgetSnapshot(10, 1000, 1000, null),
                new AgentContinuationSnapshot.ReactCursor(0, 0,
                        AgentContinuationSnapshot.SafePoint.BETWEEN_MODEL_AND_TOOL, null),
                new AgentContinuationSnapshot.ProviderModelReference(
                        "provider", "model", "config-3", "c".repeat(64)), List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("logicalAgentId");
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

 
    @Test
    void validatesTenantPrincipalAgentAndTypedCursorAgainstLifecycleCheckpoint() {
        AgentContinuationSnapshot original = snapshot();
        ExecutionCheckpoint checkpoint = lifecycleCheckpoint(original,
                original.cursor().toMetadataValue());

        original.validateAgainst(checkpoint);
    }

    @Test
    void schemaThreeRoundTripsDistinctAgentIdentityValues() {
        AgentContinuationSnapshot original = snapshot();
        assertThat(original.schemaVersion()).isEqualTo(3);

        AgentContinuationSnapshot restored = AgentContinuationSnapshot.fromMetadata(
                Map.of(AgentContinuationSnapshot.METADATA_KEY, original.toMetadataValue())).orElseThrow();

        assertThat(restored.logicalAgentId()).isEqualTo("logical-agent-1");
        assertThat(restored.definitionResourceId()).isEqualTo("resource-agent-1");
        assertThat(restored.agentId()).isEqualTo("workspace-agent-1");
    }

    @Test
    void schemaThreeHostRevisionUsesLogicalAgentIdentity() {
        AgentContinuationSnapshot original = new AgentContinuationSnapshot(
                AgentContinuationSnapshot.SCHEMA_VERSION,
                "exec-1", "tenant-1", "subject-1", "USER",
                "workspace-agent-1", "logical-agent-1", "resource-agent-1",
                "revision-7", "a".repeat(64), "invocation-1", Map.of(),
                new AgentContinuationSnapshot.ExecutionBudgetSnapshot(10, 1000, 1000, null),
                new AgentContinuationSnapshot.ReactCursor(0, 0,
                        AgentContinuationSnapshot.SafePoint.BETWEEN_MODEL_AND_TOOL, null),
                new AgentContinuationSnapshot.ProviderModelReference(
                        "provider", "model", "config-3", "c".repeat(64)),
                List.of(),
                new AgentContinuationSnapshot.HostDefinitionRevision(
                        "wayang", "tenant-1", "AGENT", "logical-agent-1", 7, "a".repeat(64), 1));

        assertThat(original.hostDefinitionRevision().definitionId()).isEqualTo(original.logicalAgentId());
    }

    @Test
    void hostDocumentDigestIsIndependentFromMappedAgentDefinitionDigest() {
        AgentContinuationSnapshot original = new AgentContinuationSnapshot(
                AgentContinuationSnapshot.SCHEMA_VERSION,
                "exec-1", "tenant-1", "subject-1", "USER",
                "workspace-agent-1", "logical-agent-1", "resource-agent-1",
                "runtime-revision-2", "a".repeat(64), "invocation-1", Map.of(),
                new AgentContinuationSnapshot.ExecutionBudgetSnapshot(10, 1000, 1000, null),
                new AgentContinuationSnapshot.ReactCursor(0, 0,
                        AgentContinuationSnapshot.SafePoint.BETWEEN_MODEL_AND_TOOL, null),
                new AgentContinuationSnapshot.ProviderModelReference(
                        "provider", "model", "config-3", "c".repeat(64)),
                List.of(),
                new AgentContinuationSnapshot.HostDefinitionRevision(
                        "wayang", "tenant-1", "AGENT", "logical-agent-1", 7, "d".repeat(64), 1));

        assertThat(original.agentDefinitionSha256()).isEqualTo("a".repeat(64));
        assertThat(original.hostDefinitionRevision().documentSha256()).isEqualTo("d".repeat(64));
    }

    @Test
    void validatesExactHostRevisionAgainstLifecycleCheckpointMetadata() {
        AgentContinuationSnapshot original = snapshotWithWayangRevision();
        Map<String, Object> metadata = lifecycleMetadata(original);
        metadata.put(AgentContinuationSnapshot.HOST_DEFINITION_REVISION_METADATA_KEY,
                original.hostDefinitionRevision().toMetadataValue());

        original.validateAgainst(lifecycleCheckpoint(metadata));

        metadata.put(AgentContinuationSnapshot.HOST_DEFINITION_REVISION_METADATA_KEY,
                new AgentContinuationSnapshot.HostDefinitionRevision(
                        "wayang", "tenant-1", "AGENT", "agent-1", 8, "d".repeat(64), 1)
                        .toMetadataValue());
        assertThatThrownBy(() -> original.validateAgainst(lifecycleCheckpoint(metadata)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("host definition revision does not match");

        Map<String, Object> missingMetadata = lifecycleMetadata(original);
        missingMetadata.remove(AgentContinuationSnapshot.HOST_DEFINITION_REVISION_METADATA_KEY);
        assertThatThrownBy(() -> original.validateAgainst(lifecycleCheckpoint(missingMetadata)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("missing its host definition revision");
    }

    @Test
    void rejectsSchemaThreeCheckpointMissingLogicalIdentityEvidence() {
        AgentContinuationSnapshot original = snapshot();
        Map<String, Object> metadata = lifecycleMetadata(original);
        metadata.remove(AgentContinuationSnapshot.LOGICAL_AGENT_ID_METADATA_KEY);
        ExecutionCheckpoint checkpoint = lifecycleCheckpoint(metadata);

        assertThatThrownBy(() -> original.validateAgainst(checkpoint))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("missing required identity metadata")
                .hasMessageContaining(AgentContinuationSnapshot.LOGICAL_AGENT_ID_METADATA_KEY);
    }

    @Test
    void rejectsCheckpointWithDifferentLogicalOrResourceAgentIdentity() {
        AgentContinuationSnapshot original = snapshot();
        Map<String, Object> metadata = lifecycleMetadata(original);
        metadata.put(AgentContinuationSnapshot.LOGICAL_AGENT_ID_METADATA_KEY, "another-logical-agent");
        ExecutionCheckpoint logicalMismatch = lifecycleCheckpoint(metadata);

        assertThatThrownBy(() -> original.validateAgainst(logicalMismatch))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("logical-agent-id does not match");

        metadata = lifecycleMetadata(original);
        metadata.put(AgentContinuationSnapshot.DEFINITION_RESOURCE_ID_METADATA_KEY, "another-resource-id");
        ExecutionCheckpoint resourceMismatch = lifecycleCheckpoint(metadata);
        assertThatThrownBy(() -> original.validateAgainst(resourceMismatch))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("agent-definition-resource-id does not match");
    }

    @Test
    void rejectsLifecycleCheckpointBoundToAnotherPrincipal() {
        AgentContinuationSnapshot original = snapshot();
        Map<String, Object> metadata = lifecycleMetadata(original);
        metadata.put("principalId", "different-subject");
        ExecutionCheckpoint checkpoint = lifecycleCheckpoint(metadata);

        assertThatThrownBy(() -> original.validateAgainst(checkpoint))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("principalId does not match");
    }

    @Test
    void rejectsLifecycleCheckpointWithDifferentReactCursor() {
        AgentContinuationSnapshot original = snapshot();
        AgentContinuationSnapshot.ReactCursor otherCursor =
                new AgentContinuationSnapshot.ReactCursor(
                        4, 2, AgentContinuationSnapshot.SafePoint.BETWEEN_TOOL_AND_MODEL, "tool-call-9");
        ExecutionCheckpoint checkpoint = lifecycleCheckpoint(original, otherCursor.toMetadataValue());

        assertThatThrownBy(() -> original.validateAgainst(checkpoint))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("cursor does not match");
    }

    @Test
    void rejectsLifecycleCheckpointMissingIdentityOrCursorEvidence() {
        AgentContinuationSnapshot original = snapshot();
        ExecutionCheckpoint checkpoint = lifecycleCheckpoint(Map.of("tenantId", "tenant-1"));

        assertThatThrownBy(() -> original.validateAgainst(checkpoint))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("missing required identity metadata");
    }

    private static ExecutionCheckpoint lifecycleCheckpoint(
            AgentContinuationSnapshot snapshot, Map<String, Object> cursorValue) {
        Map<String, Object> metadata = lifecycleMetadata(snapshot);
        metadata.put(AgentContinuationSnapshot.REACT_CURSOR_METADATA_KEY, cursorValue);
        return lifecycleCheckpoint(metadata);
    }

    private static Map<String, Object> lifecycleMetadata(AgentContinuationSnapshot snapshot) {
        Map<String, Object> metadata = new java.util.LinkedHashMap<>();
        metadata.put("tenantId", snapshot.tenantId());
        metadata.put("agentId", snapshot.agentId());
        if (snapshot.schemaVersion() >= 3) {
            metadata.put(AgentContinuationSnapshot.LOGICAL_AGENT_ID_METADATA_KEY, snapshot.logicalAgentId());
            metadata.put(AgentContinuationSnapshot.DEFINITION_RESOURCE_ID_METADATA_KEY,
                    snapshot.definitionResourceId());
        }
        metadata.put("principalType", snapshot.principalType());
        metadata.put("principalId", snapshot.ownerSubject());
        metadata.put(AgentContinuationSnapshot.REACT_CURSOR_METADATA_KEY,
                snapshot.cursor().toMetadataValue());
        if (snapshot.hostDefinitionRevision() != null) {
            metadata.put(AgentContinuationSnapshot.HOST_DEFINITION_REVISION_METADATA_KEY,
                    snapshot.hostDefinitionRevision().toMetadataValue());
        }
        return metadata;
    }

    private static ExecutionCheckpoint lifecycleCheckpoint(Map<String, Object> metadata) {
        return new ExecutionCheckpoint(
                ExecutionCheckpointId.create(), "exec-1", ExecutionStatus.PAUSED,
                ExecutionPhase.INFERENCE, 0, ExecutionAttemptId.of("attempt-1"), 2,
                tech.kayys.andalus.agent.AgentContext.builder().sessionId("session-1").build(),
                Instant.parse("2026-12-27T00:00:00Z"), metadata);
    }

    private AgentContinuationSnapshot snapshotWithWayangRevision() {
        return new AgentContinuationSnapshot(
                2,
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
                "workspace-agent-1", "logical-agent-1", "resource-agent-1", "revision-2", "a".repeat(64), "invocation-1",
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
