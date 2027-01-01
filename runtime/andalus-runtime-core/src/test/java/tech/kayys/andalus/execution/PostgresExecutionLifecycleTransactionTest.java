package tech.kayys.andalus.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tech.kayys.andalus.execution.event.ExecutionEvent;
import tech.kayys.andalus.execution.event.ExecutionEventType;
import tech.kayys.andalus.execution.lifecycle.ExecutionSemantics;

@Testcontainers(disabledWithoutDocker = true)
class PostgresExecutionLifecycleTransactionTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static DataSource dataSource;
    private static PostgresExecutionLifecycleTransaction firstNode;
    private static PostgresExecutionLifecycleTransaction secondNode;

    @BeforeAll
    static void initializeDatabase() throws Exception {
        PGSimpleDataSource postgres = new PGSimpleDataSource();
        postgres.setURL(POSTGRES.getJdbcUrl());
        postgres.setUser(POSTGRES.getUsername());
        postgres.setPassword(POSTGRES.getPassword());
        dataSource = postgres;

        executeMigration("/db/migration/V20270101_01__tenant_scoped_execution_event_ledger.sql");
        executeMigration("/db/migration/V20270101_02__transactional_execution_lifecycle_state.sql");

        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        firstNode = new PostgresExecutionLifecycleTransaction(dataSource, mapper);
        secondNode = new PostgresExecutionLifecycleTransaction(dataSource, mapper);
    }

    private static void executeMigration(String resource) throws Exception {
        String migration;
        try (InputStream input = PostgresExecutionLifecycleTransactionTest.class.getResourceAsStream(resource)) {
            if (input == null) throw new IllegalStateException("Migration resource is missing: " + resource);
            migration = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
        try (var connection = dataSource.getConnection();
             var statement = connection.createStatement()) {
            for (String sql : migration.split(";")) {
                if (!sql.isBlank()) statement.execute(sql);
            }
        }
    }

    @BeforeEach
    void clearRows() throws Exception {
        try (var connection = dataSource.getConnection();
             var statement = connection.createStatement()) {
            statement.execute("DELETE FROM andalus_execution_events");
            statement.execute("DELETE FROM andalus_execution_lifecycle_state");
        }
    }

    @Test
    void commitsStateAndEventTogetherAndLoadsAcrossInstances() {
        AgentExecutionState running = state("exec-1", ExecutionStatus.RUNNING);
        ExecutionEvent started = event("exec-1", ExecutionEventType.EXECUTION_STARTED);

        ExecutionLifecycleRecord committed = firstNode.commit("tenant-a", 0, running, started);

        assertEquals(1L, committed.version());
        assertEquals(committed, secondNode.load("tenant-a", "exec-1").orElseThrow());
        assertEquals(1, eventCount("tenant-a", "exec-1"));
    }

    @Test
    void usesOptimisticVersionFenceAcrossRuntimeInstances() {
        firstNode.commit("tenant-a", 0, state("exec-1", ExecutionStatus.RUNNING),
                event("exec-1", ExecutionEventType.EXECUTION_STARTED));

        ExecutionEvent pausedEvent = event("exec-1", ExecutionEventType.EXECUTION_PAUSED);
        ExecutionLifecycleRecord paused = secondNode.commit(
                "tenant-a", 1, state("exec-1", ExecutionStatus.PAUSED), pausedEvent);

        assertEquals(2L, paused.version());
        assertThrows(java.util.ConcurrentModificationException.class,
                () -> firstNode.commit("tenant-a", 1, state("exec-1", ExecutionStatus.FAILED),
                        event("exec-1", ExecutionEventType.EXECUTION_FAILED)));
        assertEquals(2L, firstNode.load("tenant-a", "exec-1").orElseThrow().version());
        assertEquals(2, eventCount("tenant-a", "exec-1"));
    }

    @Test
    void isolatesIdenticalExecutionIdsAcrossTenants() {
        firstNode.commit("tenant-a", 0, state("shared", ExecutionStatus.RUNNING),
                event("shared", ExecutionEventType.EXECUTION_STARTED));
        secondNode.commit("tenant-b", 0, state("shared", ExecutionStatus.FAILED),
                event("shared", ExecutionEventType.EXECUTION_FAILED));

        assertEquals(ExecutionStatus.RUNNING,
                firstNode.load("tenant-a", "shared").orElseThrow().state().status());
        assertEquals(ExecutionStatus.FAILED,
                firstNode.load("tenant-b", "shared").orElseThrow().state().status());
        assertTrue(firstNode.load("tenant-c", "shared").isEmpty());
    }

    @Test
    void rollsBackStateWhenEventIdentityConflicts() {
        ExecutionEvent existing = event("exec-1", ExecutionEventType.EXECUTION_STARTED);
        firstNode.commit("tenant-a", 0, state("exec-1", ExecutionStatus.RUNNING), existing);

        ExecutionEvent conflicting = new ExecutionEvent(
                existing.eventId(), existing.executionId(), existing.sequence(), existing.timestamp(),
                ExecutionEventType.EXECUTION_FAILED, existing.actor(), existing.payload(), existing.correlationId());

        assertThrows(IllegalStateException.class,
                () -> secondNode.commit("tenant-a", 1, state("exec-1", ExecutionStatus.FAILED), conflicting));
        assertEquals(1L, firstNode.load("tenant-a", "exec-1").orElseThrow().version());
        assertEquals(1, eventCount("tenant-a", "exec-1"));
    }

    private static AgentExecutionState state(String executionId, ExecutionStatus status) {
        Instant now = Instant.parse("2027-01-01T00:00:00Z");
        return new AgentExecutionState(
                executionId, status, status == ExecutionStatus.FAILED
                        ? ExecutionPhase.COMPLETE : ExecutionPhase.INPUT,
                0, 0, null, null, null, 0, 0, now, now, null, now, null,
                ExecutionSemantics.AT_LEAST_ONCE);
    }

    private static ExecutionEvent event(String executionId, ExecutionEventType type) {
        return ExecutionEvent.of(executionId, 1, type, "runtime", Map.of());
    }

    private static int eventCount(String tenantId, String executionId) {
        try (var connection = dataSource.getConnection();
             var statement = connection.prepareStatement(
                     "SELECT COUNT(*) FROM andalus_execution_events WHERE tenant_id = ? AND execution_id = ?")) {
            statement.setString(1, tenantId);
            statement.setString(2, executionId);
            try (var result = statement.executeQuery()) {
                result.next();
                return result.getInt(1);
            }
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }
}
