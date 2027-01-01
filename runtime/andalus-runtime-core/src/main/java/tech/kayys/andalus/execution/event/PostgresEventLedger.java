package tech.kayys.andalus.execution.event;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.arc.properties.IfBuildProperty;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * PostgreSQL-backed, tenant-isolated execution event ledger.
 *
 * <p>Writes are serialized per tenant/execution using a transaction-scoped
 * advisory lock. A database-generated order then provides a stable append
 * order across runtime instances. Event IDs are idempotency keys: an exact
 * replay is accepted, while reuse with different content is rejected.</p>
 *
 * <p>Select explicitly with {@code andalus.execution.event-ledger=postgres}
 * and apply the matching SQL migration before starting the application.</p>
 */
@ApplicationScoped
@IfBuildProperty(name = "andalus.execution.event-ledger", stringValue = "postgres")
public class PostgresEventLedger implements EventLedger {

    private static final TypeReference<Map<String, Object>> PAYLOAD_TYPE = new TypeReference<>() { };

    private static final String LOCK_EXECUTION = """
            SELECT pg_advisory_xact_lock(hashtextextended(?, 0))
            """;
    private static final String INSERT = """
            INSERT INTO andalus_execution_events
                (tenant_id, execution_id, event_id, event_sequence, occurred_at_epoch_second, occurred_at_nano,
                 event_type, actor, payload, correlation_id)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?)
            ON CONFLICT (tenant_id, execution_id, event_id) DO NOTHING
            """;
    private static final String SELECT_ONE = """
            SELECT event_sequence = ?
                   AND occurred_at_epoch_second = ?
                   AND occurred_at_nano = ?
                   AND event_type = ?
                   AND actor IS NOT DISTINCT FROM ?
                   AND payload = ?::jsonb
                   AND correlation_id IS NOT DISTINCT FROM ?
            FROM andalus_execution_events
            WHERE tenant_id = ? AND execution_id = ? AND event_id = ?
            """;
    private static final String SELECT_EVENTS = """
            SELECT event_id, execution_id, event_sequence, occurred_at_epoch_second, occurred_at_nano,
                   event_type, actor, payload::text, correlation_id
            FROM andalus_execution_events
            WHERE tenant_id = ? AND execution_id = ?
            ORDER BY event_order ASC
            """;
    private static final String SELECT_TYPED_EVENTS = """
            SELECT event_id, execution_id, event_sequence, occurred_at_epoch_second, occurred_at_nano,
                   event_type, actor, payload::text, correlation_id
            FROM andalus_execution_events
            WHERE tenant_id = ? AND execution_id = ? AND event_type = ?
            ORDER BY event_order ASC
            """;
    private static final String SELECT_PAGE = """
            SELECT event_id, execution_id, event_sequence, occurred_at_epoch_second, occurred_at_nano,
                   event_type, actor, payload::text, correlation_id, event_order
            FROM andalus_execution_events
            WHERE tenant_id = ? AND execution_id = ? AND event_order > ?
            ORDER BY event_order ASC
            LIMIT ?
            """;
    private static final String COUNT = "SELECT COUNT(*) FROM andalus_execution_events";
    private static final String DELETE = """
            DELETE FROM andalus_execution_events WHERE tenant_id = ? AND execution_id = ?
            """;
    private static final String VERIFY_SCHEMA = """
            SELECT event_order, tenant_id, execution_id, event_id, event_sequence,
                   occurred_at_epoch_second, occurred_at_nano, event_type, actor, payload, correlation_id
            FROM andalus_execution_events WHERE 1 = 0
            """;

    private final DataSource dataSource;
    private final ObjectMapper objectMapper;

    @Inject
    public PostgresEventLedger(DataSource dataSource, ObjectMapper objectMapper) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
    }

    /** Performs a read-only schema check; it never creates or repairs tables. */
    public void verifySchema() {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(VERIFY_SCHEMA)) {
            statement.executeQuery().close();
        } catch (SQLException exception) {
            throw new IllegalStateException("Execution event-ledger schema is unavailable", exception);
        }
    }

    @Override
    public void record(ExecutionEvent event) {
        record(LEGACY_TENANT_ID, event);
    }

    @Override
    public void record(String tenantId, ExecutionEvent event) {
        requireTenantId(tenantId);
        if (event == null) return;
        validate(event);
        String payload = encodePayload(event.payload());

        try (Connection connection = dataSource.getConnection()) {
            boolean previousAutoCommit = beginOwnedTransaction(connection);
            try {
                try (PreparedStatement lock = connection.prepareStatement(LOCK_EXECUTION)) {
                    lock.setString(1, tenantLockKey(tenantId, event.executionId()));
                    lock.execute();
                }
                int inserted;
                try (PreparedStatement statement = connection.prepareStatement(INSERT)) {
                    statement.setString(1, tenantId);
                    statement.setString(2, event.executionId());
                    statement.setString(3, event.eventId());
                    statement.setLong(4, event.sequence());
                    statement.setLong(5, event.timestamp().getEpochSecond());
                    statement.setInt(6, event.timestamp().getNano());
                    statement.setString(7, event.type().name());
                    statement.setString(8, event.actor());
                    statement.setString(9, payload);
                    statement.setString(10, event.correlationId());
                    inserted = statement.executeUpdate();
                }
                if (inserted == 0 && !isIdenticalReplay(connection, tenantId, event)) {
                    throw new IllegalStateException("Conflicting execution event identity: "
                            + tenantId + "/" + event.executionId() + "/" + event.eventId());
                }
                connection.commit();
            } catch (RuntimeException | SQLException exception) {
                rollbackQuietly(connection, exception);
                throw exception;
            } finally {
                connection.setAutoCommit(previousAutoCommit);
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Unable to append execution event", exception);
        }
    }

    @Override
    public List<ExecutionEvent> events(String executionId) {
        return events(LEGACY_TENANT_ID, executionId);
    }

    @Override
    public List<ExecutionEvent> events(String tenantId, String executionId) {
        return queryEvents(SELECT_EVENTS, tenantId, executionId, null);
    }

    @Override
    public ExecutionEventPage page(String tenantId, String executionId, String cursor, int limit) {
        requireTenantId(tenantId);
        requireExecutionId(executionId);
        EventLedger.requirePageSize(limit);
        long afterOrder = cursor == null ? 0L : ExecutionEventCursor.decode(cursor);
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(SELECT_PAGE)) {
            statement.setString(1, tenantId);
            statement.setString(2, executionId);
            statement.setLong(3, afterOrder);
            statement.setInt(4, limit + 1);
            try (ResultSet result = statement.executeQuery()) {
                List<ExecutionEvent> events = new ArrayList<>(limit);
                long lastOrder = afterOrder;
                boolean hasMore = false;
                while (result.next()) {
                    if (events.size() == limit) {
                        hasMore = true;
                        break;
                    }
                    events.add(readEvent(result));
                    lastOrder = result.getLong(10);
                }
                return new ExecutionEventPage(events,
                        hasMore ? ExecutionEventCursor.encode(lastOrder) : null);
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Unable to read execution event page", exception);
        }
    }

    @Override
    public boolean durable() {
        return true;
    }

    @Override
    public List<ExecutionEvent> events(String executionId, ExecutionEventType type) {
        return events(LEGACY_TENANT_ID, executionId, type);
    }

    @Override
    public List<ExecutionEvent> events(String tenantId, String executionId, ExecutionEventType type) {
        Objects.requireNonNull(type, "type");
        return queryEvents(SELECT_TYPED_EVENTS, tenantId, executionId, type);
    }

    @Override
    public Optional<ExecutionMetrics> metrics(String executionId) {
        return metrics(LEGACY_TENANT_ID, executionId);
    }

    @Override
    public Optional<ExecutionMetrics> metrics(String tenantId, String executionId) {
        List<ExecutionEvent> events = events(tenantId, executionId);
        if (events.isEmpty()) return Optional.empty();
        ExecutionMetrics metrics = new ExecutionMetrics(executionId);
        for (ExecutionEvent event : events) updateMetrics(metrics, event);
        return Optional.of(metrics);
    }

    @Override
    public void purge(String executionId) {
        purge(LEGACY_TENANT_ID, executionId);
    }

    @Override
    public void purge(String tenantId, String executionId) {
        requireTenantId(tenantId);
        requireExecutionId(executionId);
        try (Connection connection = dataSource.getConnection()) {
            boolean previousAutoCommit = beginOwnedTransaction(connection);
            try {
                try (PreparedStatement lock = connection.prepareStatement(LOCK_EXECUTION)) {
                    lock.setString(1, tenantLockKey(tenantId, executionId));
                    lock.execute();
                }
                try (PreparedStatement statement = connection.prepareStatement(DELETE)) {
                    statement.setString(1, tenantId);
                    statement.setString(2, executionId);
                    statement.executeUpdate();
                }
                connection.commit();
            } catch (RuntimeException | SQLException exception) {
                rollbackQuietly(connection, exception);
                throw exception;
            } finally {
                connection.setAutoCommit(previousAutoCommit);
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Unable to purge execution events", exception);
        }
    }

    @Override
    public long totalEventCount() {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(COUNT);
             ResultSet result = statement.executeQuery()) {
            return result.next() ? result.getLong(1) : 0L;
        } catch (SQLException exception) {
            throw new IllegalStateException("Unable to count execution events", exception);
        }
    }

    private List<ExecutionEvent> queryEvents(
            String sql, String tenantId, String executionId, ExecutionEventType type) {
        requireTenantId(tenantId);
        requireExecutionId(executionId);
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, tenantId);
            statement.setString(2, executionId);
            if (type != null) statement.setString(3, type.name());
            try (ResultSet result = statement.executeQuery()) {
                List<ExecutionEvent> events = new ArrayList<>();
                while (result.next()) events.add(readEvent(result));
                return List.copyOf(events);
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Unable to read execution events", exception);
        }
    }

    private ExecutionEvent readEvent(ResultSet result) throws SQLException {
        try {
            Map<String, Object> payload = objectMapper.readValue(result.getString(8), PAYLOAD_TYPE);
            return new ExecutionEvent(
                    result.getString(1), result.getString(2), result.getLong(3),
                    java.time.Instant.ofEpochSecond(result.getLong(4), result.getInt(5)),
                    ExecutionEventType.valueOf(result.getString(6)), result.getString(7),
                    payload != null ? Map.copyOf(payload) : Map.of(), result.getString(9));
        } catch (Exception exception) {
            throw new IllegalStateException("Unable to decode persisted execution event", exception);
        }
    }

    private boolean isIdenticalReplay(Connection connection, String tenantId, ExecutionEvent event)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(SELECT_ONE)) {
            statement.setLong(1, event.sequence());
            statement.setLong(2, event.timestamp().getEpochSecond());
            statement.setInt(3, event.timestamp().getNano());
            statement.setString(4, event.type().name());
            statement.setString(5, event.actor());
            statement.setString(6, encodePayload(event.payload()));
            statement.setString(7, event.correlationId());
            statement.setString(8, tenantId);
            statement.setString(9, event.executionId());
            statement.setString(10, event.eventId());
            try (ResultSet result = statement.executeQuery()) {
                return result.next() && result.getBoolean(1);
            }
        }
    }

    private String encodePayload(Map<String, Object> payload) {
        try {
            return objectMapper.writeValueAsString(payload != null ? payload : Map.of());
        } catch (Exception exception) {
            throw new IllegalArgumentException("Execution event payload is not JSON serializable", exception);
        }
    }

    private static void updateMetrics(ExecutionMetrics metrics, ExecutionEvent event) {
        switch (event.type()) {
            case EXECUTION_STARTED -> metrics.markStarted();
            case EXECUTION_COMPLETED, EXECUTION_CANCELLED -> metrics.markCompleted();
            case EXECUTION_FAILED -> { metrics.markCompleted(); metrics.recordError(); }
            case MODEL_REQUESTED -> metrics.recordModelCall();
            case MODEL_RESPONSE_RECEIVED -> metrics.recordTokens(
                    number(event.payload().get("inputTokens")), number(event.payload().get("outputTokens")));
            case TOOL_EXECUTED -> metrics.recordToolCall();
            case TOOL_CACHE_HIT, CACHE_HIT -> metrics.recordCacheHit();
            case CACHE_MISS -> metrics.recordCacheMiss();
            case TOOL_RETRY -> metrics.recordRetry();
            case TOOL_FAILED -> metrics.recordError();
            case MEMORY_RETRIEVED -> metrics.recordMemoryRetrieval();
            case CHECKPOINT_CREATED -> metrics.recordCheckpoint();
            case A2A_REQUESTED -> metrics.recordA2ARequest();
            default -> { }
        }
    }

    private static long number(Object value) {
        return value instanceof Number number ? number.longValue() : 0L;
    }

    private static void validate(ExecutionEvent event) {
        Objects.requireNonNull(event.eventId(), "eventId");
        if (event.eventId().isBlank()) throw new IllegalArgumentException("eventId cannot be blank");
        requireExecutionId(event.executionId());
        Objects.requireNonNull(event.timestamp(), "timestamp");
        Objects.requireNonNull(event.type(), "type");
    }

    private static boolean beginOwnedTransaction(Connection connection) throws SQLException {
        boolean previousAutoCommit = connection.getAutoCommit();
        if (!previousAutoCommit) {
            throw new IllegalStateException("PostgreSQL event ledger requires an auto-commit connection; "
                    + "refusing to commit a host-managed transaction");
        }
        connection.setAutoCommit(false);
        return previousAutoCommit;
    }

    private static String tenantLockKey(String tenantId, String executionId) {
        return tenantId.length() + ":" + tenantId + executionId;
    }

    private static void requireTenantId(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) throw new IllegalArgumentException("tenantId cannot be blank");
    }

    private static void requireExecutionId(String executionId) {
        if (executionId == null || executionId.isBlank()) {
            throw new IllegalArgumentException("executionId cannot be blank");
        }
    }

    private static void rollbackQuietly(Connection connection, Exception original) {
        try {
            connection.rollback();
        } catch (SQLException rollbackFailure) {
            original.addSuppressed(rollbackFailure);
        }
    }
}
