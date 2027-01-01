package tech.kayys.andalus.execution;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.arc.properties.IfBuildProperty;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ConcurrentModificationException;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import javax.sql.DataSource;
import tech.kayys.andalus.execution.event.EventLedger;
import tech.kayys.andalus.execution.event.ExecutionEvent;

/**
 * PostgreSQL transaction owner for tenant-scoped execution state and lifecycle events.
 *
 * <p>Both writes use one connection and one transaction. This adapter is an
 * opt-in persistence primitive; the default runtime state store is not switched
 * to it implicitly.</p>
 */
@ApplicationScoped
@IfBuildProperty(name = "andalus.execution.lifecycle-store", stringValue = "postgres")
public class PostgresExecutionLifecycleTransaction implements ExecutionLifecycleTransaction {

    private static final String LOCK_EXECUTION =
            "SELECT pg_advisory_xact_lock(hashtextextended(?, 0))";
    private static final String SELECT_STATE = """
            SELECT version, state_json::text
            FROM andalus_execution_lifecycle_state
            WHERE tenant_id = ? AND execution_id = ?
            FOR UPDATE
            """;
    private static final String INSERT_STATE = """
            INSERT INTO andalus_execution_lifecycle_state
                (tenant_id, execution_id, version, state_json, updated_at)
            VALUES (?, ?, ?, ?::jsonb, ?)
            """;
    private static final String UPDATE_STATE = """
            UPDATE andalus_execution_lifecycle_state
            SET version = ?, state_json = ?::jsonb, updated_at = ?
            WHERE tenant_id = ? AND execution_id = ? AND version = ?
            """;
    private static final String INSERT_EVENT = """
            INSERT INTO andalus_execution_events
                (tenant_id, execution_id, event_id, event_sequence, occurred_at_epoch_second,
                 occurred_at_nano, event_type, actor, payload, correlation_id)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?)
            ON CONFLICT (tenant_id, execution_id, event_id) DO NOTHING
            """;
    private static final String SELECT_EVENT = """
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

    private final DataSource dataSource;
    private final ObjectMapper objectMapper;

    @Inject
    public PostgresExecutionLifecycleTransaction(DataSource dataSource, ObjectMapper objectMapper) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
    }

    @Override
    public Optional<ExecutionLifecycleRecord> load(String tenantId, String executionId) {
        requireScope(tenantId, executionId);
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement("""
                     SELECT version, state_json::text
                     FROM andalus_execution_lifecycle_state
                     WHERE tenant_id = ? AND execution_id = ?
                     """)) {
            statement.setString(1, tenantId);
            statement.setString(2, executionId);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) {
                    return Optional.empty();
                }
                return Optional.of(new ExecutionLifecycleRecord(
                        tenantId, executionId, result.getLong(1), decodeState(result.getString(2))));
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Unable to load execution lifecycle state", exception);
        }
    }

    @Override
    public ExecutionLifecycleRecord commit(
            String tenantId,
            long expectedVersion,
            AgentExecutionState nextState,
            ExecutionEvent event) {
        requireScope(tenantId, nextState != null ? nextState.executionId() : null);
        Objects.requireNonNull(nextState, "nextState");
        Objects.requireNonNull(event, "event");
        if (expectedVersion < 0) {
            throw new IllegalArgumentException("expectedVersion cannot be negative");
        }
        if (!nextState.executionId().equals(event.executionId())) {
            throw new IllegalArgumentException("event executionId does not match next state");
        }
        validateEvent(event);

        String stateJson = encodeState(nextState);
        String payloadJson = encodePayload(event.payload());
        long nextVersion = Math.addExact(expectedVersion, 1L);
        Instant committedAt = Instant.now();

        try (Connection connection = dataSource.getConnection()) {
            boolean previousAutoCommit = beginOwnedTransaction(connection);
            try {
                lockExecution(connection, tenantId, nextState.executionId());
                long actualVersion = currentVersion(connection, tenantId, nextState.executionId());
                if (actualVersion != expectedVersion) {
                    throw new ConcurrentModificationException(
                            "Execution lifecycle version changed: expected "
                                    + expectedVersion + " but found " + actualVersion);
                }

                if (expectedVersion == 0) {
                    try (PreparedStatement statement = connection.prepareStatement(INSERT_STATE)) {
                        statement.setString(1, tenantId);
                        statement.setString(2, nextState.executionId());
                        statement.setLong(3, nextVersion);
                        statement.setString(4, stateJson);
                        statement.setTimestamp(5, Timestamp.from(committedAt));
                        statement.executeUpdate();
                    }
                } else {
                    try (PreparedStatement statement = connection.prepareStatement(UPDATE_STATE)) {
                        statement.setLong(1, nextVersion);
                        statement.setString(2, stateJson);
                        statement.setTimestamp(3, Timestamp.from(committedAt));
                        statement.setString(4, tenantId);
                        statement.setString(5, nextState.executionId());
                        statement.setLong(6, expectedVersion);
                        if (statement.executeUpdate() != 1) {
                            throw new ConcurrentModificationException("Execution lifecycle update lost its version fence");
                        }
                    }
                }

                appendEvent(connection, tenantId, event, payloadJson);
                connection.commit();
                return new ExecutionLifecycleRecord(tenantId, nextState.executionId(), nextVersion, nextState);
            } catch (RuntimeException | SQLException exception) {
                rollbackQuietly(connection, exception);
                throw exception;
            } finally {
                connection.setAutoCommit(previousAutoCommit);
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Unable to commit execution lifecycle transition", exception);
        }
    }

    private static void requireScope(String tenantId, String executionId) {
        if (tenantId == null || tenantId.isBlank()
                || EventLedger.LEGACY_TENANT_ID.equals(tenantId)
                || ExecutionCheckpointStore.LEGACY_TENANT_ID.equals(tenantId)) {
            throw new IllegalArgumentException("A non-legacy tenantId is required");
        }
        if (executionId == null || executionId.isBlank()) {
            throw new IllegalArgumentException("executionId cannot be blank");
        }
    }

    private static void validateEvent(ExecutionEvent event) {
        if (event.eventId() == null || event.eventId().isBlank()
                || event.sequence() < 0 || event.timestamp() == null || event.type() == null) {
            throw new IllegalArgumentException("Execution event identity, sequence, timestamp and type are required");
        }
    }

    private void lockExecution(Connection connection, String tenantId, String executionId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(LOCK_EXECUTION)) {
            statement.setString(1, tenantLockKey(tenantId, executionId));
            statement.execute();
        }
    }

    private long currentVersion(Connection connection, String tenantId, String executionId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(SELECT_STATE)) {
            statement.setString(1, tenantId);
            statement.setString(2, executionId);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? result.getLong(1) : 0L;
            }
        }
    }

    private void appendEvent(Connection connection, String tenantId, ExecutionEvent event, String payload)
            throws SQLException {
        int inserted;
        try (PreparedStatement statement = connection.prepareStatement(INSERT_EVENT)) {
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
        if (inserted == 0 && !isIdenticalReplay(connection, tenantId, event, payload)) {
            throw new IllegalStateException("Conflicting execution event identity: "
                    + tenantId + "/" + event.executionId() + "/" + event.eventId());
        }
    }

    private boolean isIdenticalReplay(
            Connection connection, String tenantId, ExecutionEvent event, String payload) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(SELECT_EVENT)) {
            statement.setLong(1, event.sequence());
            statement.setLong(2, event.timestamp().getEpochSecond());
            statement.setInt(3, event.timestamp().getNano());
            statement.setString(4, event.type().name());
            statement.setString(5, event.actor());
            statement.setString(6, payload);
            statement.setString(7, event.correlationId());
            statement.setString(8, tenantId);
            statement.setString(9, event.executionId());
            statement.setString(10, event.eventId());
            try (ResultSet result = statement.executeQuery()) {
                return result.next() && result.getBoolean(1);
            }
        }
    }

    private String encodeState(AgentExecutionState state) {
        try {
            return objectMapper.writeValueAsString(state);
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("Unable to encode execution state", exception);
        }
    }

    private AgentExecutionState decodeState(String json) {
        try {
            return objectMapper.readValue(json, AgentExecutionState.class);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Unable to decode persisted execution state", exception);
        }
    }

    private String encodePayload(Map<String, Object> payload) {
        try {
            return objectMapper.writeValueAsString(payload != null ? payload : Map.of());
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("Unable to encode execution event payload", exception);
        }
    }

    private static String tenantLockKey(String tenantId, String executionId) {
        return tenantId.length() + ":" + tenantId + executionId;
    }

    private static boolean beginOwnedTransaction(Connection connection) throws SQLException {
        boolean previousAutoCommit = connection.getAutoCommit();
        if (!previousAutoCommit) {
            throw new IllegalStateException(
                    "PostgreSQL execution lifecycle store requires an auto-commit connection; "
                            + "refusing to commit a host-managed transaction");
        }
        connection.setAutoCommit(false);
        return previousAutoCommit;
    }

    private static void rollbackQuietly(Connection connection, Exception original) {
        try {
            connection.rollback();
        } catch (SQLException rollbackFailure) {
            original.addSuppressed(rollbackFailure);
        }
    }
}
