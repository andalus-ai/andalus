package tech.kayys.andalus.execution.event;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers(disabledWithoutDocker = true)
class PostgresEventLedgerTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static DataSource dataSource;
    private static PostgresEventLedger firstNode;
    private static PostgresEventLedger secondNode;

    @BeforeAll
    static void initializeDatabase() throws Exception {
        PGSimpleDataSource postgres = new PGSimpleDataSource();
        postgres.setURL(POSTGRES.getJdbcUrl());
        postgres.setUser(POSTGRES.getUsername());
        postgres.setPassword(POSTGRES.getPassword());
        dataSource = postgres;

        String migration;
        try (InputStream input = PostgresEventLedgerTest.class.getResourceAsStream(
                "/db/migration/V20270101_01__tenant_scoped_execution_event_ledger.sql")) {
            if (input == null) throw new IllegalStateException("Event-ledger migration resource is missing");
            migration = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
        try (var connection = dataSource.getConnection();
             var statement = connection.createStatement()) {
            for (String sql : migration.split(";")) {
                if (!sql.isBlank()) statement.execute(sql);
            }
        }

        ObjectMapper mapper = new ObjectMapper();
        firstNode = new PostgresEventLedger(dataSource, mapper);
        secondNode = new PostgresEventLedger(dataSource, mapper);
    }

    @BeforeEach
    void clearEvents() throws Exception {
        try (var connection = dataSource.getConnection();
             var statement = connection.createStatement()) {
            statement.execute("DELETE FROM andalus_execution_events");
        }
    }

    @Test
    void persistsAcrossInstancesAndUsesDatabaseAppendOrderNotCallerSequence() {
        ExecutionEvent first = event("tenant-a", "exec-1", 20, ExecutionEventType.EXECUTION_STARTED,
                "first", Map.of());
        ExecutionEvent second = event("tenant-a", "exec-1", 10, ExecutionEventType.EXECUTION_PAUSED,
                "second", Map.of());

        firstNode.record("tenant-a", first);
        secondNode.record("tenant-a", second);

        assertEquals(List.of(first, second), firstNode.events("tenant-a", "exec-1"));
        assertEquals(List.of(second), secondNode.events("tenant-a", "exec-1", ExecutionEventType.EXECUTION_PAUSED));
    }

    @Test
    void isolatesSameExecutionIdAcrossTenantsAndLegacyNamespace() {
        firstNode.record("tenant-a", event("shared", 1, ExecutionEventType.EXECUTION_STARTED));
        secondNode.record("tenant-b", event("shared", 1, ExecutionEventType.EXECUTION_FAILED));
        firstNode.record(event("shared", 1, ExecutionEventType.TOOL_EXECUTED));

        assertEquals(ExecutionEventType.EXECUTION_STARTED,
                firstNode.events("tenant-a", "shared").getFirst().type());
        assertEquals(ExecutionEventType.EXECUTION_FAILED,
                firstNode.events("tenant-b", "shared").getFirst().type());
        assertEquals(ExecutionEventType.TOOL_EXECUTED, firstNode.events("shared").getFirst().type());
        assertEquals(3, firstNode.totalEventCount());
    }

    @Test
    void pagesPersistedHistoryByDatabaseAppendOrderWithBoundedReads() {
        ExecutionEvent first = event("tenant-a", "page-1", 50, ExecutionEventType.EXECUTION_STARTED,
                "first", Map.of());
        ExecutionEvent second = event("tenant-a", "page-1", 10, ExecutionEventType.TOOL_EXECUTED,
                "second", Map.of());
        ExecutionEvent third = event("tenant-a", "page-1", 30, ExecutionEventType.EXECUTION_COMPLETED,
                "third", Map.of());
        firstNode.record("tenant-a", first);
        firstNode.record("tenant-a", second);
        firstNode.record("tenant-a", third);
        secondNode.record("tenant-b", event("tenant-b", "page-1", 1,
                ExecutionEventType.EXECUTION_FAILED, "other-tenant", Map.of()));

        ExecutionEventPage pageOne = firstNode.page("tenant-a", "page-1", null, 2);
        assertEquals(List.of(first, second), pageOne.events());
        assertTrue(pageOne.hasMore());

        ExecutionEventPage pageTwo = secondNode.page("tenant-a", "page-1", pageOne.nextCursor(), 2);
        assertEquals(List.of(third), pageTwo.events());
        assertTrue(!pageTwo.hasMore());
        assertTrue(firstNode.durable());
        assertThrows(IllegalArgumentException.class,
                () -> firstNode.page("tenant-a", "page-1", "invalid", 2));
    }

    @Test
    void acceptsExactReplayAndRejectsConflictingEventIdentity() {
        ExecutionEvent event = event("tenant-a", "exec-1", 1,
                ExecutionEventType.EXECUTION_STARTED, "runtime", Map.of("attempt", 1));
        firstNode.record("tenant-a", event);
        secondNode.record("tenant-a", event);

        assertEquals(1, firstNode.events("tenant-a", "exec-1").size());
        ExecutionEvent conflict = new ExecutionEvent(event.eventId(), event.executionId(), event.sequence(),
                event.timestamp(), event.type(), "different-actor", event.payload(), event.correlationId());
        assertThrows(IllegalStateException.class, () -> secondNode.record("tenant-a", conflict));
        assertEquals(List.of(event), firstNode.events("tenant-a", "exec-1"));
    }

    @Test
    void reconstructsMetricsFromPersistedEventsAndPurgesOnlySelectedTenant() {
        firstNode.record("tenant-a", ExecutionEvent.of("shared", 1, ExecutionEventType.MODEL_RESPONSE_RECEIVED,
                "model", Map.of("inputTokens", 12, "outputTokens", 8)));
        secondNode.record("tenant-b", event("shared", 1, ExecutionEventType.TOOL_EXECUTED));

        ExecutionMetrics metrics = firstNode.metrics("tenant-a", "shared").orElseThrow();
        assertEquals(12L, metrics.inputTokens());
        assertEquals(8L, metrics.outputTokens());
        assertEquals(0L, metrics.toolCalls());

        firstNode.purge("tenant-a", "shared");
        assertTrue(firstNode.events("tenant-a", "shared").isEmpty());
        assertEquals(1, secondNode.events("tenant-b", "shared").size());
    }

    private static ExecutionEvent event(
            String tenantId, String executionId, long sequence, ExecutionEventType type,
            String actor, Map<String, Object> payload) {
        return ExecutionEvent.of(executionId, sequence, type, actor, payload);
    }

    private static ExecutionEvent event(String executionId, long sequence, ExecutionEventType type) {
        return ExecutionEvent.of(executionId, sequence, type, "test", Map.of());
    }

    private static ExecutionEvent event(String tenantId, String executionId, long sequence,
                                        ExecutionEventType type) {
        return ExecutionEvent.of(executionId, sequence, type, "test", Map.of());
    }
}
