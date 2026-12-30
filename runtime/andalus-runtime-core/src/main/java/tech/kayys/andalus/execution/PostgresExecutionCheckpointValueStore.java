package tech.kayys.andalus.execution;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import javax.sql.DataSource;
import jakarta.enterprise.context.ApplicationScoped;
import io.quarkus.arc.properties.IfBuildProperty;
import jakarta.inject.Inject;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Connection;
import java.sql.Timestamp;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import tech.kayys.andalus.execution.snapshot.ExecutionCheckpointEnvelopeCodec;
import tech.kayys.andalus.execution.snapshot.ExecutionCheckpointEnvelopeCodec.ExecutionCheckpointValue;
import tech.kayys.andalus.execution.snapshot.ExecutionCheckpointValueJsonCodec;

/**
 * PostgreSQL persistence for encoded execution checkpoint envelopes.
 *
 * <p>Rows are append-only and receive a database-generated order within the
 * table. That order, rather than the caller-provided timestamp, defines history
 * and latest-checkpoint semantics even when timestamps are equal or clocks differ
 * between runtime nodes.</p>
 */
@ApplicationScoped
@IfBuildProperty(name = "andalus.execution.checkpoint-store", stringValue = "postgres")
public class PostgresExecutionCheckpointValueStore implements ExecutionCheckpointValueStore {
    private static final String LOCK_EXECUTION = """
            SELECT pg_advisory_xact_lock(hashtextextended(?, 0))
            """;
    private static final String INSERT = """
            INSERT INTO andalus_execution_checkpoints
                (tenant_id, execution_id, checkpoint_id, schema_version, created_at, checkpoint_json)
            VALUES (?, ?, ?, ?, ?, ?::jsonb)
            ON CONFLICT (tenant_id, execution_id, checkpoint_id) DO NOTHING
            """;
    private static final String SELECT_LATEST = """
            SELECT checkpoint_json::text
            FROM andalus_execution_checkpoints
            WHERE tenant_id = ? AND execution_id = ?
            ORDER BY checkpoint_order DESC
            LIMIT 1
            """;
    private static final String SELECT_ONE = """
            SELECT checkpoint_json::text
            FROM andalus_execution_checkpoints
            WHERE tenant_id = ? AND execution_id = ? AND checkpoint_id = ?
            """;
    private static final String SELECT_IDENTICAL = """
            SELECT schema_version = ? AND checkpoint_json = ?::jsonb
            FROM andalus_execution_checkpoints
            WHERE tenant_id = ? AND execution_id = ? AND checkpoint_id = ?
            """;
    private static final String SELECT_HISTORY = """
            SELECT checkpoint_json::text
            FROM andalus_execution_checkpoints
            WHERE tenant_id = ? AND execution_id = ?
            ORDER BY checkpoint_order ASC
            """;
    private static final String DELETE = """
            DELETE FROM andalus_execution_checkpoints WHERE tenant_id = ? AND execution_id = ?
            """;
    private static final String VERIFY_SCHEMA = """
            SELECT checkpoint_order, tenant_id, execution_id, checkpoint_id, schema_version,
                   created_at, checkpoint_json
            FROM andalus_execution_checkpoints
            WHERE 1 = 0
            """;

    private final DataSource dataSource;
    private final ExecutionCheckpointValueJsonCodec codec;

    @Inject
    public PostgresExecutionCheckpointValueStore(DataSource dataSource, ObjectMapper objectMapper) {
        this(dataSource, new ExecutionCheckpointValueJsonCodec(objectMapper));
    }

    public PostgresExecutionCheckpointValueStore(
            DataSource dataSource, ExecutionCheckpointValueJsonCodec codec) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource");
        this.codec = Objects.requireNonNull(codec, "codec");
    }

    /** Verifies the checkpoint table and required columns without modifying the schema. */
    public void verifySchema() {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(VERIFY_SCHEMA)) {
            statement.executeQuery().close();
        } catch (SQLException exception) {
            throw new IllegalStateException("Execution checkpoint schema is unavailable", exception);
        }
    }

    @Override
    public void save(ExecutionCheckpointValue checkpoint) {
        save(ExecutionCheckpointStore.LEGACY_TENANT_ID, checkpoint);
    }

    @Override
    public void save(String tenantId, ExecutionCheckpointValue checkpoint) {
        requireTenantId(tenantId);
        validate(checkpoint);
        if (!ExecutionCheckpointStore.LEGACY_TENANT_ID.equals(tenantId)
                && !java.util.Objects.equals(tenantId, checkpoint.context().tenantId())) {
            throw new SecurityException("Checkpoint context tenant does not match storage tenant scope");
        }
        String json = codec.encode(checkpoint);
        try (Connection connection = dataSource.getConnection()) {
            boolean previousAutoCommit = beginOwnedTransaction(connection);
            try {
                try (PreparedStatement lock = connection.prepareStatement(LOCK_EXECUTION)) {
                    lock.setString(1, tenantLockKey(tenantId, checkpoint.executionId()));
                    lock.execute();
                }
                try (PreparedStatement statement = connection.prepareStatement(INSERT)) {
                    statement.setString(1, tenantId);
                    statement.setString(2, checkpoint.executionId());
                    statement.setString(3, checkpoint.checkpointId());
                    statement.setInt(4, checkpoint.schemaVersion());
                    statement.setTimestamp(5, Timestamp.from(Instant.parse(checkpoint.createdAt())));
                    statement.setString(6, json);
                    if (statement.executeUpdate() != 1 && !isIdenticalReplay(
                            connection, tenantId, checkpoint, json)) {
                        throw new IllegalStateException("Conflicting execution checkpoint identity: "
                                + tenantId + "/" + checkpoint.executionId() + "/" + checkpoint.checkpointId());
                    }
                }
                connection.commit();
            } catch (RuntimeException | SQLException exception) {
                rollbackQuietly(connection, exception);
                throw exception;
            } finally {
                connection.setAutoCommit(previousAutoCommit);
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Unable to persist execution checkpoint", exception);
        }
    }

    @Override
    public Optional<ExecutionCheckpointValue> loadLatest(String executionId) {
        return loadLatest(ExecutionCheckpointStore.LEGACY_TENANT_ID, executionId);
    }

    @Override
    public Optional<ExecutionCheckpointValue> loadLatest(String tenantId, String executionId) {
        requireTenantId(tenantId);
        requireExecutionId(executionId);
        return queryOne(SELECT_LATEST, tenantId, executionId);
    }

    @Override
    public Optional<ExecutionCheckpointValue> load(String executionId, String checkpointId) {
        return load(ExecutionCheckpointStore.LEGACY_TENANT_ID, executionId, checkpointId);
    }

    @Override
    public Optional<ExecutionCheckpointValue> load(String tenantId, String executionId, String checkpointId) {
        requireTenantId(tenantId);
        requireExecutionId(executionId);
        if (checkpointId == null || checkpointId.isBlank()) {
            throw new IllegalArgumentException("checkpointId cannot be blank");
        }
        return queryOne(SELECT_ONE, tenantId, executionId, checkpointId);
    }

    @Override
    public List<ExecutionCheckpointValue> history(String executionId) {
        return history(ExecutionCheckpointStore.LEGACY_TENANT_ID, executionId);
    }

    @Override
    public List<ExecutionCheckpointValue> history(String tenantId, String executionId) {
        requireTenantId(tenantId);
        requireExecutionId(executionId);
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(SELECT_HISTORY)) {
            statement.setString(1, tenantId);
            statement.setString(2, executionId);
            try (ResultSet result = statement.executeQuery()) {
                List<ExecutionCheckpointValue> history = new ArrayList<>();
                while (result.next()) {
                    history.add(codec.decode(result.getString(1)));
                }
                return List.copyOf(history);
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Unable to read execution checkpoint history", exception);
        }
    }

    @Override
    public void delete(String executionId) {
        delete(ExecutionCheckpointStore.LEGACY_TENANT_ID, executionId);
    }

    @Override
    public void delete(String tenantId, String executionId) {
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
            throw new IllegalStateException("Unable to delete execution checkpoints", exception);
        }
    }

    /**
     * Begins a transaction only when this store owns the borrowed connection's
     * transaction boundary. A non-auto-commit connection may be managed by the
     * host transaction manager or another caller; committing it here would
     * violate transaction ownership.
     */
    private static boolean beginOwnedTransaction(Connection connection) throws SQLException {
        boolean previousAutoCommit = connection.getAutoCommit();
        if (!previousAutoCommit) {
            throw new IllegalStateException(
                    "PostgreSQL execution checkpoint store requires an auto-commit connection; "
                            + "refusing to commit a host-managed transaction");
        }
        connection.setAutoCommit(false);
        return previousAutoCommit;
    }

    /**
     * Accepts a retry after an uncertain commit only when the existing row is
     * semantically identical. PostgreSQL JSONB equality ignores object-key
     * ordering and insignificant JSON whitespace.
     */
    private static boolean isIdenticalReplay(
            Connection connection, String tenantId, ExecutionCheckpointValue checkpoint, String json) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(SELECT_IDENTICAL)) {
            statement.setInt(1, checkpoint.schemaVersion());
            statement.setString(2, json);
            statement.setString(3, tenantId);
            statement.setString(4, checkpoint.executionId());
            statement.setString(5, checkpoint.checkpointId());
            try (ResultSet result = statement.executeQuery()) {
                return result.next() && result.getBoolean(1);
            }
        }
    }

    private Optional<ExecutionCheckpointValue> queryOne(String sql, String... parameters) {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < parameters.length; i++) {
                statement.setString(i + 1, parameters[i]);
            }
            try (ResultSet result = statement.executeQuery()) {
                return result.next()
                        ? Optional.of(codec.decode(result.getString(1)))
                        : Optional.empty();
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Unable to read execution checkpoint", exception);
        }
    }

    private static void validate(ExecutionCheckpointValue checkpoint) {
        Objects.requireNonNull(checkpoint, "checkpoint");
        requireExecutionId(checkpoint.executionId());
        if (checkpoint.checkpointId().isBlank()) {
            throw new IllegalArgumentException("checkpointId cannot be blank");
        }
        if (checkpoint.schemaVersion() != ExecutionCheckpointEnvelopeCodec.SCHEMA_VERSION) {
            throw new IllegalArgumentException("Unsupported execution checkpoint schema version: "
                    + checkpoint.schemaVersion());
        }
        try {
            Instant.parse(checkpoint.createdAt());
        } catch (RuntimeException exception) {
            throw new IllegalArgumentException("Invalid checkpoint createdAt timestamp", exception);
        }
    }

    private static String tenantLockKey(String tenantId, String executionId) {
        return tenantId.length() + ":" + tenantId + executionId;
    }

    private static void requireTenantId(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("tenantId cannot be blank");
        }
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
