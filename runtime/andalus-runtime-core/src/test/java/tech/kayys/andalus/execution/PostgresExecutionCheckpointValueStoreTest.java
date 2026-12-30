package tech.kayys.andalus.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tech.kayys.andalus.agent.AgentContext;
import tech.kayys.andalus.execution.snapshot.AgentContextCheckpointCodec;
import tech.kayys.andalus.execution.snapshot.AgentMessageCheckpointCodec;
import tech.kayys.andalus.execution.snapshot.ArtifactCheckpointCodec;
import tech.kayys.andalus.execution.snapshot.CheckpointValueCodec;
import tech.kayys.andalus.execution.snapshot.ContextDataCheckpointCodec;
import tech.kayys.andalus.execution.snapshot.ExecutionCheckpointEnvelopeCodec;
import tech.kayys.andalus.execution.snapshot.ExecutionCheckpointValueJsonCodec;
import tech.kayys.andalus.execution.snapshot.OutputResultCheckpointCodec;

@Testcontainers(disabledWithoutDocker = true)
class PostgresExecutionCheckpointValueStoreTest {
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static DataSource dataSource;
    private static PostgresExecutionCheckpointValueStore firstNode;
    private static PostgresExecutionCheckpointValueStore secondNode;

    @BeforeAll
    static void initializeDatabase() throws Exception {
        PGSimpleDataSource postgres = new PGSimpleDataSource();
        postgres.setURL(POSTGRES.getJdbcUrl());
        postgres.setUser(POSTGRES.getUsername());
        postgres.setPassword(POSTGRES.getPassword());
        dataSource = postgres;

        try (var connection = dataSource.getConnection();
             var statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE andalus_execution_checkpoints (
                        checkpoint_order BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
                        tenant_id VARCHAR(512) NOT NULL,
                        execution_id VARCHAR(512) NOT NULL,
                        checkpoint_id VARCHAR(512) NOT NULL,
                        schema_version INTEGER NOT NULL CHECK (schema_version > 0),
                        created_at TIMESTAMPTZ NOT NULL,
                        checkpoint_json JSONB NOT NULL,
                        CONSTRAINT uq_andalus_execution_checkpoint UNIQUE (tenant_id, execution_id, checkpoint_id)
                    )
                    """);
            statement.execute("""
                    CREATE INDEX idx_andalus_execution_checkpoints_history
                    ON andalus_execution_checkpoints (tenant_id, execution_id, checkpoint_order ASC)
                    """);
            statement.execute("""
                    CREATE INDEX idx_andalus_execution_checkpoints_latest
                    ON andalus_execution_checkpoints (tenant_id, execution_id, checkpoint_order DESC)
                    """);
        }

        ExecutionCheckpointValueJsonCodec codec =
                new ExecutionCheckpointValueJsonCodec(new ObjectMapper());
        firstNode = new PostgresExecutionCheckpointValueStore(dataSource, codec);
        secondNode = new PostgresExecutionCheckpointValueStore(dataSource, codec);
    }

    @BeforeEach
    void clearCheckpoints() throws Exception {
        try (var connection = dataSource.getConnection();
             var statement = connection.createStatement()) {
            statement.execute("DELETE FROM andalus_execution_checkpoints");
        }
    }

    @Test
    void persistsAcrossIndependentStoreInstancesAndPreservesAppendOrder() {
        var first = checkpoint("exec-a", "cp-1", 1, "2026-12-10T09:00:00Z");
        var second = checkpoint("exec-a", "cp-2", 2, "2026-12-10T08:00:00Z");
        firstNode.save(first);
        secondNode.save(second);

        assertEquals(second, firstNode.loadLatest("exec-a").orElseThrow());
        assertEquals(first, secondNode.load("exec-a", "cp-1").orElseThrow());
        assertEquals(List.of(first, second), firstNode.history("exec-a"));
    }

    @Test
    void sameExecutionIdIsIsolatedAcrossTenantKeys() {
        var tenantA = checkpoint("exec-shared", "cp-a", 1, "2026-12-10T09:00:00Z", "tenant-a");
        var tenantB = checkpoint("exec-shared", "cp-a", 1, "2026-12-10T09:00:00Z", "tenant-b");
        firstNode.save("tenant-a", tenantA);
        secondNode.save("tenant-b", tenantB);

        assertEquals(tenantA, firstNode.loadLatest("tenant-a", "exec-shared").orElseThrow());
        assertEquals(tenantB, firstNode.loadLatest("tenant-b", "exec-shared").orElseThrow());
        assertTrue(firstNode.loadLatest("tenant-c", "exec-shared").isEmpty());
        assertEquals(List.of(tenantA), firstNode.history("tenant-a", "exec-shared"));
        assertEquals(tenantA, firstNode.load("tenant-a", "exec-shared", tenantA.checkpointId()).orElseThrow());
        firstNode.delete("tenant-a", "exec-shared");
        assertTrue(firstNode.loadLatest("tenant-a", "exec-shared").isEmpty());
        assertEquals(tenantB, secondNode.loadLatest("tenant-b", "exec-shared").orElseThrow());
    }

    @Test
    void acceptsIdenticalReplayAfterUncertainCommitWithoutAppendingHistory() {
        var original = checkpoint("exec-b", "cp-1", 1, "2026-12-10T09:00:00Z");
        firstNode.save(original);

        // A second node may retry after losing the first commit acknowledgement.
        secondNode.save(original);

        assertEquals(original, firstNode.loadLatest("exec-b").orElseThrow());
        assertEquals(List.of(original), firstNode.history("exec-b"));
    }

    @Test
    void rejectsConflictingReuseOfCheckpointIdentityWithoutReplacingOriginal() {
        var original = checkpoint("exec-b", "cp-1", 1, "2026-12-10T09:00:00Z");
        firstNode.save(original);

        assertThrows(IllegalStateException.class,
                () -> secondNode.save(checkpoint("exec-b", "cp-1", 2, "2026-12-10T10:00:00Z")));
        assertEquals(List.of(original), firstNode.history("exec-b"));
    }

    @Test
    void isolatesExecutionsAndDeletesOnlyRequestedHistory() {
        var a = checkpoint("exec-a", "cp-a", 1, "2026-12-10T09:00:00Z");
        var b = checkpoint("exec-b", "cp-b", 1, "2026-12-10T09:00:00Z");
        firstNode.save(a);
        firstNode.save(b);

        firstNode.delete("exec-a");

        assertTrue(firstNode.history("exec-a").isEmpty());
        assertFalse(firstNode.history("exec-b").isEmpty());
        assertTrue(firstNode.loadLatest("exec-a").isEmpty());
    }

    @Test
    void restoresPausedExecutionAndOwnershipAcrossIndependentRuntimeStoreInstances() {
        String executionId = "exec-restart-recovery";
        AgentContext originalContext = AgentContext.builder()
                .sessionId("session-restart")
                .build();
        Map<String, Object> ownership = Map.of(
                "tenantId", "tenant-recovery",
                "userId", "user-recovery",
                "principalType", "USER",
                "principalId", "user-recovery",
                "agentId", "agent-recovery");
        ExecutionCheckpoint paused = ExecutionCheckpoint.of(
                executionId,
                ExecutionStatus.PAUSED,
                ExecutionPhase.TOOL,
                2,
                7,
                originalContext,
                ownership);

        ExecutionCheckpointStore firstRuntime =
                new EncodedExecutionCheckpointStore(firstNode, ExecutionCheckpointStoreProducer.createEnvelopeCodec());
        ExecutionCheckpointStore restartedRuntime =
                new EncodedExecutionCheckpointStore(secondNode, ExecutionCheckpointStoreProducer.createEnvelopeCodec());

        firstRuntime.save(paused);

        // Simulate a new runtime process: a distinct adapter and codec load from PostgreSQL.
        ExecutionCheckpoint recovered = restartedRuntime.load(executionId).orElseThrow();
        assertEquals(paused.checkpointId(), recovered.checkpointId());
        assertEquals(ExecutionStatus.PAUSED, recovered.status());
        assertEquals(ExecutionPhase.TOOL, recovered.phase());
        assertEquals(2, recovered.attempt());
        assertEquals(paused.attemptId(), recovered.attemptId());
        assertEquals("session-restart", recovered.context().sessionId());

        AgentExecutionService.verifyResumeIdentity(
                recovered.metadata(),
                AgentCallerContext.user("tenant-recovery", "user-recovery", java.util.Set.of(), java.util.Set.of()));

        var resumedContext = AgentExecutionService.resolveResumeContext(
                java.util.Optional.of(recovered), null, executionId);
        assertEquals("session-restart", resumedContext.orElseThrow().sessionId());

        DefaultExecutionStateStore restoredStateStore =
                new DefaultExecutionStateStore(null, null, restartedRuntime);
        AgentExecutionState restoredState = restoredStateStore.restore(recovered);
        assertEquals(ExecutionStatus.PAUSED, restoredState.status());
        assertEquals(ExecutionPhase.TOOL, restoredState.phase());
        assertEquals(2, restoredState.attempt());
        assertEquals(7, restoredState.iteration());

        // The new runtime can perform the normal PAUSED -> RUNNING resume transition.
        assertEquals(ExecutionStatus.RUNNING, restoredStateStore.transitionStatus(
                executionId, ExecutionStatus.PAUSED, ExecutionStatus.RUNNING).status());
    }

    @Test
    void concurrentWritersKeepACompleteDeterministicHistory() {
        List<CompletableFuture<Void>> writes = IntStream.range(0, 24)
                .mapToObj(index -> CompletableFuture.runAsync(() ->
                        secondNode.save(checkpoint("exec-concurrent", "cp-" + index,
                                index, "2026-12-10T09:00:00Z"))))
                .toList();
        CompletableFuture.allOf(writes.toArray(CompletableFuture[]::new)).join();

        List<ExecutionCheckpointEnvelopeCodec.ExecutionCheckpointValue> history =
                firstNode.history("exec-concurrent");
        assertEquals(24, history.size());
        assertEquals(history.get(history.size() - 1),
                firstNode.loadLatest("exec-concurrent").orElseThrow());
        assertEquals(24, history.stream().map(
                ExecutionCheckpointEnvelopeCodec.ExecutionCheckpointValue::checkpointId).distinct().count());
    }

    @Test
    void validatesIdentifiersAndSchemaBeforeWriting() {
        assertThrows(IllegalArgumentException.class, () -> firstNode.loadLatest(" "));
        var valid = checkpoint("exec-c", "cp-c", 1, "2026-12-10T09:00:00Z");
        var unsupported = new ExecutionCheckpointEnvelopeCodec.ExecutionCheckpointValue(
                99, valid.checkpointId(), valid.executionId(), valid.status(), valid.phase(),
                valid.attempt(), valid.iteration(), valid.context(), valid.createdAt(), valid.metadata());
        assertThrows(IllegalArgumentException.class, () -> firstNode.save(unsupported));
    }

    private static ExecutionCheckpointEnvelopeCodec.ExecutionCheckpointValue checkpoint(
            String executionId, String checkpointId, int iteration, String createdAt) {
        return checkpoint(executionId, checkpointId, iteration, createdAt, null);
    }

    private static ExecutionCheckpointEnvelopeCodec.ExecutionCheckpointValue checkpoint(
            String executionId, String checkpointId, int iteration, String createdAt, String tenantId) {
        CheckpointValueCodec values = new CheckpointValueCodec();
        ArtifactCheckpointCodec artifacts = new ArtifactCheckpointCodec(values);
        AgentContextCheckpointCodec contexts = new AgentContextCheckpointCodec(
                values, artifacts,
                new AgentMessageCheckpointCodec(values, artifacts),
                new ContextDataCheckpointCodec(values),
                new OutputResultCheckpointCodec(values, artifacts));
        ExecutionCheckpointEnvelopeCodec envelope = new ExecutionCheckpointEnvelopeCodec(contexts, values);
        ExecutionCheckpoint checkpoint = new ExecutionCheckpoint(
                new ExecutionCheckpointId(checkpointId),
                executionId,
                ExecutionStatus.RUNNING,
                ExecutionPhase.INFERENCE,
                1,
                iteration,
                AgentContext.builder().sessionId("session-" + executionId).tenantId(tenantId).build(),
                Instant.parse(createdAt),
                Map.of("tenantId", tenantId != null ? tenantId : "tenant-1", "attempt", iteration));
        return envelope.encode(checkpoint);
    }
}
