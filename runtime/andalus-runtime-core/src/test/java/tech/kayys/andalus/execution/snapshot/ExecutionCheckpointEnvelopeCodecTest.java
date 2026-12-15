package tech.kayys.andalus.execution.snapshot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tech.kayys.andalus.agent.AgentContext;
import tech.kayys.andalus.execution.ExecutionAttemptId;
import tech.kayys.andalus.execution.ExecutionCheckpoint;
import tech.kayys.andalus.execution.ExecutionCheckpointId;
import tech.kayys.andalus.execution.ExecutionPhase;
import tech.kayys.andalus.execution.ExecutionStatus;
import tech.kayys.andalus.execution.ExecutionStateSnapshot;
import tech.kayys.andalus.execution.lifecycle.ExecutionSemantics;

class ExecutionCheckpointEnvelopeCodecTest {

    @Test
    void roundTripsLifecyclePositionContextOwnershipMetadataAndAttemptIdentity() {
        CheckpointValueCodec values = new CheckpointValueCodec();
        ArtifactCheckpointCodec artifacts = new ArtifactCheckpointCodec(values);
        AgentContextCheckpointCodec contexts = new AgentContextCheckpointCodec(
                values, artifacts,
                new AgentMessageCheckpointCodec(values, artifacts),
                new ContextDataCheckpointCodec(values),
                new OutputResultCheckpointCodec(values, artifacts));
        ExecutionCheckpointEnvelopeCodec codec = new ExecutionCheckpointEnvelopeCodec(contexts, values);

        AgentContext context = AgentContext.builder()
                .sessionId("session-42")
                .tenantId("tenant-7")
                .build();
        Instant createdAt = Instant.parse("2026-11-25T10:15:30Z");
        ExecutionCheckpoint checkpoint = new ExecutionCheckpoint(
                new ExecutionCheckpointId("checkpoint-123"),
                "execution-456",
                ExecutionStatus.PAUSED,
                ExecutionPhase.TOOL,
                3,
                ExecutionAttemptId.of("attempt-3-stable"),
                11,
                context,
                createdAt,
                Map.of("tenantId", "tenant-7", "userId", "user-9",
                        "principalType", "USER", "principalId", "user-9"));

        ExecutionCheckpointEnvelopeCodec.ExecutionCheckpointValue encoded = codec.encode(checkpoint);
        ExecutionCheckpoint decoded = codec.decode(encoded);

        assertThat(encoded.schemaVersion()).isEqualTo(ExecutionCheckpointEnvelopeCodec.SCHEMA_VERSION);
        assertThat(encoded.attemptId()).isEqualTo("attempt-3-stable");
        assertThat(decoded.checkpointId()).isEqualTo(checkpoint.checkpointId());
        assertThat(decoded.executionId()).isEqualTo("execution-456");
        assertThat(decoded.status()).isEqualTo(ExecutionStatus.PAUSED);
        assertThat(decoded.phase()).isEqualTo(ExecutionPhase.TOOL);
        assertThat(decoded.attempt()).isEqualTo(3);
        assertThat(decoded.attemptId()).isEqualTo(checkpoint.attemptId());
        assertThat(decoded.iteration()).isEqualTo(11);
        assertThat(decoded.createdAt()).isEqualTo(createdAt);
        assertThat(decoded.context().sessionId()).isEqualTo("session-42");
        assertThat(decoded.context().tenantId()).isEqualTo("tenant-7");
        assertThat(decoded.metadata()).containsEntry("tenantId", "tenant-7")
                .containsEntry("principalType", "USER")
                .containsEntry("principalId", "user-9");
    }

    @Test
    void roundTripsVersionedLifecycleProjectionSnapshotInMetadata() {
        CheckpointValueCodec values = new CheckpointValueCodec();
        ArtifactCheckpointCodec artifacts = new ArtifactCheckpointCodec(values);
        AgentContextCheckpointCodec contexts = new AgentContextCheckpointCodec(
                values, artifacts,
                new AgentMessageCheckpointCodec(values, artifacts),
                new ContextDataCheckpointCodec(values),
                new OutputResultCheckpointCodec(values, artifacts));
        ExecutionCheckpointEnvelopeCodec codec = new ExecutionCheckpointEnvelopeCodec(contexts, values);
        Instant started = Instant.parse("2026-12-01T10:00:00Z");
        ExecutionStateSnapshot snapshot = new ExecutionStateSnapshot(
                ExecutionStateSnapshot.SCHEMA_VERSION, "event-1", "provider/model",
                100, 25, started, started.plusSeconds(30), started.plusSeconds(600),
                started.plusSeconds(20), "idempotency-1", ExecutionSemantics.EXACTLY_ONCE);
        ExecutionCheckpoint checkpoint = ExecutionCheckpoint.of(
                "execution-snapshot", ExecutionStatus.RUNNING, ExecutionPhase.INFERENCE,
                1, 4, AgentContext.builder().build(),
                Map.of(ExecutionStateSnapshot.METADATA_KEY, snapshot.toMetadataValue()));

        ExecutionCheckpoint decoded = codec.decode(codec.encode(checkpoint));
        ExecutionStateSnapshot restored = ExecutionStateSnapshot.fromMetadata(decoded.metadata()).orElseThrow();

        assertThat(restored).isEqualTo(snapshot);
    }

    @Test
    void readsSchemaV1AndAllocatesIdentityBecauseLegacyValuesDidNotPersistOne() {
        CheckpointValueCodec values = new CheckpointValueCodec();
        ArtifactCheckpointCodec artifacts = new ArtifactCheckpointCodec(values);
        AgentContextCheckpointCodec contexts = new AgentContextCheckpointCodec(
                values, artifacts,
                new AgentMessageCheckpointCodec(values, artifacts),
                new ContextDataCheckpointCodec(values),
                new OutputResultCheckpointCodec(values, artifacts));
        ExecutionCheckpointEnvelopeCodec codec = new ExecutionCheckpointEnvelopeCodec(contexts, values);
        ExecutionCheckpoint checkpoint = ExecutionCheckpoint.of(
                "execution-legacy", ExecutionStatus.PAUSED, ExecutionPhase.TOOL, 2, 5,
                AgentContext.builder().build());
        ExecutionCheckpointEnvelopeCodec.ExecutionCheckpointValue encoded = codec.encode(checkpoint);
        ExecutionCheckpointEnvelopeCodec.ExecutionCheckpointValue legacy =
                new ExecutionCheckpointEnvelopeCodec.ExecutionCheckpointValue(
                        ExecutionCheckpointEnvelopeCodec.LEGACY_SCHEMA_VERSION,
                        encoded.checkpointId(), encoded.executionId(), encoded.status(), encoded.phase(),
                        encoded.attempt(), encoded.iteration(), encoded.context(), encoded.createdAt(),
                        encoded.metadata());

        ExecutionCheckpoint decoded = codec.decode(legacy);

        assertThat(decoded.attempt()).isEqualTo(2);
        assertThat(decoded.attemptId()).isNotNull();
        assertThat(decoded.attemptId()).isNotEqualTo(checkpoint.attemptId());
    }

    @Test
    void rejectsSchemaV2WithoutAttemptIdentity() {
        CheckpointValueCodec values = new CheckpointValueCodec();
        ArtifactCheckpointCodec artifacts = new ArtifactCheckpointCodec(values);
        AgentContextCheckpointCodec contexts = new AgentContextCheckpointCodec(
                values, artifacts,
                new AgentMessageCheckpointCodec(values, artifacts),
                new ContextDataCheckpointCodec(values),
                new OutputResultCheckpointCodec(values, artifacts));
        ExecutionCheckpointEnvelopeCodec codec = new ExecutionCheckpointEnvelopeCodec(contexts, values);
        ExecutionCheckpoint checkpoint = ExecutionCheckpoint.of(
                "execution-1", ExecutionStatus.PENDING, ExecutionPhase.INPUT, 0, 0,
                AgentContext.builder().build());
        ExecutionCheckpointEnvelopeCodec.ExecutionCheckpointValue encoded = codec.encode(checkpoint);
        ExecutionCheckpointEnvelopeCodec.ExecutionCheckpointValue missingAttempt =
                new ExecutionCheckpointEnvelopeCodec.ExecutionCheckpointValue(
                        ExecutionCheckpointEnvelopeCodec.SCHEMA_VERSION,
                        encoded.checkpointId(), encoded.executionId(), encoded.status(), encoded.phase(),
                        encoded.attempt(), null, encoded.iteration(), encoded.context(), encoded.createdAt(),
                        encoded.metadata());

        assertThatThrownBy(() -> codec.decode(missingAttempt))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("requires attemptId");
    }

    @Test
    void rejectsUnknownEnvelopeSchemaVersion() {
        CheckpointValueCodec values = new CheckpointValueCodec();
        ArtifactCheckpointCodec artifacts = new ArtifactCheckpointCodec(values);
        AgentContextCheckpointCodec contexts = new AgentContextCheckpointCodec(
                values, artifacts,
                new AgentMessageCheckpointCodec(values, artifacts),
                new ContextDataCheckpointCodec(values),
                new OutputResultCheckpointCodec(values, artifacts));
        ExecutionCheckpointEnvelopeCodec codec = new ExecutionCheckpointEnvelopeCodec(contexts, values);
        ExecutionCheckpoint checkpoint = ExecutionCheckpoint.of(
                "execution-1", ExecutionStatus.PENDING, ExecutionPhase.INPUT, 0, 0,
                AgentContext.builder().build());
        ExecutionCheckpointEnvelopeCodec.ExecutionCheckpointValue encoded = codec.encode(checkpoint);
        ExecutionCheckpointEnvelopeCodec.ExecutionCheckpointValue unsupported =
                new ExecutionCheckpointEnvelopeCodec.ExecutionCheckpointValue(
                        77, encoded.checkpointId(), encoded.executionId(), encoded.status(), encoded.phase(),
                        encoded.attempt(), encoded.iteration(), encoded.context(), encoded.createdAt(),
                        encoded.metadata());

        assertThatThrownBy(() -> codec.decode(unsupported))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unsupported execution checkpoint envelope schema version");
    }
}
