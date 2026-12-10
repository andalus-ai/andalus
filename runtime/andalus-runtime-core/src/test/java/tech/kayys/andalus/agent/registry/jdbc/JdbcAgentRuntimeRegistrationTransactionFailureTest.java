package tech.kayys.andalus.agent.registry.jdbc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.sql.DataSource;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import tech.kayys.andalus.agent.capability.AgentRuntimeLease;
import tech.kayys.andalus.agent.capability.AgentRuntimeRegistrationRequest;
import tech.kayys.andalus.agent.capability.AgentRuntimeStatus;

/**
 * Transaction-boundary failure injection against PostgreSQL. The proxy injects
 * faults at the JDBC boundary without adding test hooks to production code.
 */
@Testcontainers(disabledWithoutDocker = true)
class JdbcAgentRuntimeRegistrationTransactionFailureTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>("postgres:16-alpine");

    private PGSimpleDataSource admin;
    private JdbcAgentRuntimeRegistrationStore store;

    @BeforeEach
    void setUp() throws Exception {
        admin = dataSource();
        try (Connection connection = admin.getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS andalus_agent_runtime_registration (
                        tenant_id VARCHAR(200) NOT NULL,
                        agent_id VARCHAR(200) NOT NULL,
                        instance_id VARCHAR(200) NOT NULL,
                        owner_id VARCHAR(200) NOT NULL,
                        generation BIGINT NOT NULL,
                        status VARCHAR(32) NOT NULL,
                        expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
                        CONSTRAINT pk_andalus_agent_runtime_registration
                            PRIMARY KEY (tenant_id, agent_id, instance_id),
                        CONSTRAINT ck_andalus_agent_runtime_generation CHECK (generation > 0),
                        CONSTRAINT ck_andalus_agent_runtime_status
                            CHECK (status IN ('STARTING', 'AVAILABLE', 'UNAVAILABLE', 'REVOKED'))
                    )
                    """);
            statement.execute("DELETE FROM andalus_agent_runtime_registration");
        }
        store = new JdbcAgentRuntimeRegistrationStore(dataSource());
    }

    @Test
    void failedInitialInsertLeavesNoPartialRegistration() throws Exception {
        JdbcAgentRuntimeRegistrationStore failing = new JdbcAgentRuntimeRegistrationStore(
                failingDataSource("INSERT INTO", false, false));

        assertThrows(IllegalStateException.class,
                () -> failing.acquire(request("owner-new")));

        assertTrue(store.findActive("tenant-a", "agent-a").isEmpty());
        assertEquals(0, rowCount());
    }

    @Test
    void failedTakeoverUpdateRollsBackAndPreservesExpiredOwnerGeneration() throws Exception {
        AgentRuntimeLease previous = store.acquire(request("owner-old")).orElseThrow();
        expire(previous);

        JdbcAgentRuntimeRegistrationStore failing = new JdbcAgentRuntimeRegistrationStore(
                failingDataSource("SET owner_id", false, false));

        assertThrows(IllegalStateException.class,
                () -> failing.acquire(request("owner-new")));

        try (Connection connection = admin.getConnection();
             PreparedStatement query = connection.prepareStatement("""
                     SELECT owner_id, generation, status
                       FROM andalus_agent_runtime_registration
                      WHERE tenant_id = ? AND agent_id = ? AND instance_id = ?
                     """)) {
            query.setString(1, "tenant-a");
            query.setString(2, "agent-a");
            query.setString(3, "instance-a");
            try (var rows = query.executeQuery()) {
                assertTrue(rows.next());
                assertEquals("owner-old", rows.getString("owner_id"));
                assertEquals(1L, rows.getLong("generation"));
                assertEquals(AgentRuntimeStatus.STARTING.name(), rows.getString("status"));
                assertFalse(rows.next());
            }
        }
        assertTrue(store.findActive("tenant-a", "agent-a").isEmpty(),
                "the preserved previous row remains expired and is not discoverable");
    }

    @Test
    void commitFailureBeforeDatabaseCommitLeavesPreviousGenerationAuthoritative() throws Exception {
        AgentRuntimeLease previous = store.acquire(request("owner-old")).orElseThrow();
        expire(previous);

        JdbcAgentRuntimeRegistrationStore commitFailure =
                new JdbcAgentRuntimeRegistrationStore(failingDataSource(null, true, false));

        assertThrows(IllegalStateException.class,
                () -> commitFailure.acquire(request("owner-new")));

        try (Connection connection = admin.getConnection();
             PreparedStatement query = connection.prepareStatement("""
                     SELECT owner_id, generation, status
                       FROM andalus_agent_runtime_registration
                      WHERE tenant_id = ? AND agent_id = ? AND instance_id = ?
                     """)) {
            query.setString(1, "tenant-a");
            query.setString(2, "agent-a");
            query.setString(3, "instance-a");
            try (var rows = query.executeQuery()) {
                assertTrue(rows.next());
                assertEquals("owner-old", rows.getString("owner_id"));
                assertEquals(previous.token().generation(), rows.getLong("generation"));
                assertEquals(AgentRuntimeStatus.STARTING.name(), rows.getString("status"));
                assertFalse(rows.next());
            }
        }
        assertTrue(store.findActive("tenant-a", "agent-a").isEmpty(),
                "the previous row remains expired and no successor was committed");
    }

    @Test
    void lostCommitAcknowledgementIsResolvedByReadingAuthoritativeDatabaseState() throws Exception {
        AgentRuntimeLease previous = store.acquire(request("owner-old")).orElseThrow();
        expire(previous);

        JdbcAgentRuntimeRegistrationStore commitAcknowledgementLost =
                new JdbcAgentRuntimeRegistrationStore(failingDataSource(null, true, true));

        assertThrows(IllegalStateException.class,
                () -> commitAcknowledgementLost.acquire(request("owner-new")));

        // The proxy delegates commit before throwing: the client saw an exception,
        // but PostgreSQL durably committed the successor. A read, not the exception,
        // determines the outcome.
        AgentRuntimeLease successor = store.findActive("tenant-a", "agent-a").getFirst();
        assertEquals("owner-new", successor.token().ownerId());
        assertEquals(previous.token().generation() + 1, successor.token().generation());
        assertEquals(AgentRuntimeStatus.STARTING, successor.status());
        assertFalse(store.revoke(previous.token()), "the old fenced token must remain rejected");
    }

    private void expire(AgentRuntimeLease lease) throws Exception {
        try (Connection connection = admin.getConnection();
             PreparedStatement update = connection.prepareStatement("""
                     UPDATE andalus_agent_runtime_registration
                        SET expires_at = CURRENT_TIMESTAMP - INTERVAL '1 second'
                      WHERE tenant_id = ? AND agent_id = ? AND instance_id = ?
                     """)) {
            update.setString(1, lease.token().tenantId());
            update.setString(2, lease.token().agentId());
            update.setString(3, lease.token().instanceId());
            assertEquals(1, update.executeUpdate());
        }
    }

    private int rowCount() throws Exception {
        try (Connection connection = admin.getConnection();
             Statement statement = connection.createStatement();
             var rows = statement.executeQuery("SELECT COUNT(*) FROM andalus_agent_runtime_registration")) {
            rows.next();
            return rows.getInt(1);
        }
    }

    private static AgentRuntimeRegistrationRequest request(String owner) {
        return new AgentRuntimeRegistrationRequest(
                "tenant-a", "agent-a", "instance-a", owner, Duration.ofMinutes(2));
    }

    private PGSimpleDataSource dataSource() {
        PGSimpleDataSource source = new PGSimpleDataSource();
        source.setURL(POSTGRES.getJdbcUrl());
        source.setUser(POSTGRES.getUsername());
        source.setPassword(POSTGRES.getPassword());
        return source;
    }

    private DataSource failingDataSource(
            String statementFragment, boolean failCommit, boolean commitBeforeFailure) {
        AtomicBoolean injected = new AtomicBoolean();
        return (DataSource) Proxy.newProxyInstance(
                DataSource.class.getClassLoader(), new Class<?>[]{DataSource.class},
                (proxy, method, args) -> {
                    Object result = invoke(method, admin, args);
                    if (!method.getName().equals("getConnection")) {
                        return result;
                    }
                    Connection connection = (Connection) result;
                    return Proxy.newProxyInstance(Connection.class.getClassLoader(),
                            new Class<?>[]{Connection.class}, (connectionProxy, connectionMethod, connectionArgs) -> {
                                if (connectionMethod.getName().equals("commit")
                                        && failCommit && injected.compareAndSet(false, true)) {
                                    if (commitBeforeFailure) {
                                        invoke(connectionMethod, connection, connectionArgs);
                                    }
                                    throw new SQLException("simulated commit failure/acknowledgement loss");
                                }
                                if (connectionMethod.getName().equals("prepareStatement")
                                        && connectionArgs != null && connectionArgs.length > 0
                                        && connectionArgs[0] instanceof String sql) {
                                    PreparedStatement statement = (PreparedStatement)
                                            invoke(connectionMethod, connection, connectionArgs);
                                    if (statementFragment != null && sql.contains(statementFragment)) {
                                        return Proxy.newProxyInstance(PreparedStatement.class.getClassLoader(),
                                                new Class<?>[]{PreparedStatement.class},
                                                (statementProxy, statementMethod, statementArgs) -> {
                                                    if (statementMethod.getName().equals("executeUpdate")
                                                            && injected.compareAndSet(false, true)) {
                                                        throw new SQLException("simulated statement execution failure");
                                                    }
                                                    return invoke(statementMethod, statement, statementArgs);
                                                });
                                    }
                                    return statement;
                                }
                                return invoke(connectionMethod, connection, connectionArgs);
                            });
                });
    }

    private static Object invoke(Method method, Object target, Object[] args) throws Throwable {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException failure) {
            throw failure.getCause();
        }
    }
}
