package tech.kayys.andalus.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Exercises the tenant-scope migration against a populated pre-migration schema.
 *
 * <p>This intentionally does not create the post-migration schema directly:
 * the test protects the data-preserving upgrade path from the original
 * single-tenant checkpoint table.</p>
 */
@Testcontainers(disabledWithoutDocker = true)
class PostgresExecutionCheckpointTenantMigrationTest {
    private static final String MIGRATION =
            "/db/migration/V20261230_01__tenant_scope_execution_checkpoints.sql";
    private static final String LEGACY_TENANT =
            ExecutionCheckpointStore.LEGACY_TENANT_ID;

    @Container
    static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>("postgres:16-alpine");

    @Test
    void migratesExistingRowsIntoReservedNamespaceWithoutTrustingPayloadTenant() throws Exception {
        PGSimpleDataSource dataSource = new PGSimpleDataSource();
        dataSource.setURL(POSTGRES.getJdbcUrl());
        dataSource.setUser(POSTGRES.getUsername());
        dataSource.setPassword(POSTGRES.getPassword());

        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            createLegacySchema(statement);
            statement.executeUpdate("""
                    INSERT INTO andalus_execution_checkpoints
                        (execution_id, checkpoint_id, schema_version, created_at, checkpoint_json)
                    VALUES
                        ('exec-existing', 'cp-existing', 1, TIMESTAMPTZ '2026-12-30 10:00:00+00',
                         '{"tenantId":"tenant-forged-in-legacy-payload","status":"PAUSED"}'::jsonb)
                    """);
        }

        applyMigration(dataSource);

        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("""
                     SELECT tenant_id, execution_id, checkpoint_id, checkpoint_json->>'tenantId'
                     FROM andalus_execution_checkpoints
                     WHERE execution_id = 'exec-existing' AND checkpoint_id = 'cp-existing'
                     """)) {
            assertEquals(true, result.next());
            assertEquals(LEGACY_TENANT, result.getString(1));
            assertEquals("exec-existing", result.getString(2));
            assertEquals("cp-existing", result.getString(3));
            // Migration must preserve the payload as data, not promote it to ownership.
            assertEquals("tenant-forged-in-legacy-payload", result.getString(4));
            assertEquals(false, result.next());
        }

        // The new uniqueness boundary is tenant-scoped, so identical logical
        // execution/checkpoint IDs can safely exist in two real tenants.
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            statement.executeUpdate("""
                    INSERT INTO andalus_execution_checkpoints
                        (tenant_id, execution_id, checkpoint_id, schema_version, created_at, checkpoint_json)
                    VALUES
                        ('tenant-a', 'exec-shared', 'cp-shared', 1, now(), '{}'::jsonb),
                        ('tenant-b', 'exec-shared', 'cp-shared', 1, now(), '{}'::jsonb)
                    """);
        }

        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("""
                     SELECT count(DISTINCT tenant_id)
                     FROM andalus_execution_checkpoints
                     WHERE execution_id = 'exec-shared' AND checkpoint_id = 'cp-shared'
                     """)) {
            assertEquals(true, result.next());
            assertEquals(2, result.getInt(1));
        }
    }

    private static void createLegacySchema(Statement statement) throws Exception {
        statement.execute("""
                CREATE TABLE andalus_execution_checkpoints (
                    checkpoint_order BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
                    execution_id VARCHAR(512) NOT NULL,
                    checkpoint_id VARCHAR(512) NOT NULL,
                    schema_version INTEGER NOT NULL CHECK (schema_version > 0),
                    created_at TIMESTAMPTZ NOT NULL,
                    checkpoint_json JSONB NOT NULL,
                    CONSTRAINT uq_andalus_execution_checkpoint UNIQUE (execution_id, checkpoint_id)
                )
                """);
        statement.execute("""
                CREATE INDEX idx_andalus_execution_checkpoints_history
                ON andalus_execution_checkpoints (execution_id, checkpoint_order ASC)
                """);
        statement.execute("""
                CREATE INDEX idx_andalus_execution_checkpoints_latest
                ON andalus_execution_checkpoints (execution_id, checkpoint_order DESC)
                """);
    }

    private static void applyMigration(javax.sql.DataSource dataSource) throws Exception {
        String sql;
        try (InputStream input = PostgresExecutionCheckpointTenantMigrationTest.class
                .getResourceAsStream(MIGRATION)) {
            assertNotNull(input, "Tenant checkpoint migration must be on the test classpath");
            sql = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }

        List<String> statements = java.util.Arrays.stream(sql.split(";"))
                .map(String::trim)
                .filter(value -> !value.isEmpty())
                .toList();
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            for (String migrationStatement : statements) {
                statement.execute(migrationStatement);
            }
        }
    }
}
