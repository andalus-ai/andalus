package tech.kayys.andalus.agent.registry.jdbc;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
import java.util.concurrent.atomic.AtomicInteger;

import javax.sql.DataSource;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import tech.kayys.andalus.agent.capability.AgentRuntimeRegistrationRequest;

/** Verifies that the store respects host transaction ownership and connection lifecycle failures. */
class JdbcAgentRuntimeRegistrationConnectionLifecycleTest {

    private JdbcDataSource delegate;

    @BeforeEach
    void setUp() throws Exception {
        delegate = new JdbcDataSource();
        delegate.setURL("jdbc:h2:mem:agent-registry-connection;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000");
        try (Connection connection = delegate.getConnection();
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
                        PRIMARY KEY (tenant_id, agent_id, instance_id),
                        CHECK (generation > 0),
                        CHECK (status IN ('STARTING', 'AVAILABLE', 'UNAVAILABLE', 'REVOKED'))
                    )
                    """);
            statement.execute("DELETE FROM andalus_agent_runtime_registration");
        }
    }

    @Test
    void refusesConnectionAlreadyParticipatingInHostTransaction() {
        AtomicInteger commits = new AtomicInteger();
        AtomicInteger rollbacks = new AtomicInteger();
        AtomicInteger autoCommitChanges = new AtomicInteger();
        JdbcAgentRuntimeRegistrationStore store = new JdbcAgentRuntimeRegistrationStore(
                wrappedDataSource(false, false, false, commits, rollbacks, autoCommitChanges));

        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> store.acquire(request()));

        assertTrue(failure.getMessage().contains("refusing to commit a host-managed transaction"));
        assertEquals(0, commits.get());
        assertEquals(0, rollbacks.get());
        assertEquals(0, autoCommitChanges.get());
    }

    @Test
    void connectionCloseFailureIsSuppressedOnPrimaryDatabaseFailure() {
        AtomicInteger commits = new AtomicInteger();
        AtomicInteger rollbacks = new AtomicInteger();
        AtomicInteger autoCommitChanges = new AtomicInteger();
        JdbcAgentRuntimeRegistrationStore store = new JdbcAgentRuntimeRegistrationStore(
                wrappedDataSource(true, true, false, commits, rollbacks, autoCommitChanges));

        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> store.acquire(request()));

        assertEquals("agent runtime registration JDBC operation failed", failure.getMessage());
        assertEquals("simulated work failure", failure.getCause().getMessage());
        assertEquals(1, failure.getSuppressed().length);
        assertEquals("simulated connection close failure", failure.getSuppressed()[0].getMessage());
        assertEquals(1, rollbacks.get());
    }

    @Test
    void connectionCloseFailureAfterSuccessfulWorkIsReported() {
        AtomicInteger commits = new AtomicInteger();
        AtomicInteger rollbacks = new AtomicInteger();
        AtomicInteger autoCommitChanges = new AtomicInteger();
        JdbcAgentRuntimeRegistrationStore store = new JdbcAgentRuntimeRegistrationStore(
                wrappedDataSource(false, true, false, commits, rollbacks, autoCommitChanges));

        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> store.acquire(request()));

        assertEquals("agent runtime registration JDBC operation failed", failure.getMessage());
        assertEquals("simulated connection close failure", failure.getCause().getMessage());
        assertEquals(1, commits.get());
        assertEquals(0, rollbacks.get());
    }

    private DataSource wrappedDataSource(boolean failWork, boolean failClose, boolean hostTransaction,
                                         AtomicInteger commits, AtomicInteger rollbacks,
                                         AtomicInteger autoCommitChanges) {
        return (DataSource) Proxy.newProxyInstance(DataSource.class.getClassLoader(),
                new Class<?>[]{DataSource.class}, (proxy, method, args) -> {
                    Object result = invoke(method, delegate, args);
                    if (!method.getName().equals("getConnection")) {
                        return result;
                    }
                    Connection connection = (Connection) result;
                    return Proxy.newProxyInstance(Connection.class.getClassLoader(),
                            new Class<?>[]{Connection.class}, (connectionProxy, connectionMethod, connectionArgs) -> {
                                switch (connectionMethod.getName()) {
                                    case "getAutoCommit":
                                        return !hostTransaction;
                                    case "setAutoCommit":
                                        autoCommitChanges.incrementAndGet();
                                        break;
                                    case "commit":
                                        commits.incrementAndGet();
                                        break;
                                    case "rollback":
                                        rollbacks.incrementAndGet();
                                        break;
                                    case "close":
                                        invoke(connectionMethod, connection, connectionArgs);
                                        if (failClose) {
                                            throw new SQLException("simulated connection close failure");
                                        }
                                        return null;
                                    case "prepareStatement":
                                        if (failWork && connectionArgs[0] instanceof String sql
                                                && sql.contains("SELECT CURRENT_TIMESTAMP")) {
                                            PreparedStatement statement = (PreparedStatement)
                                                    invoke(connectionMethod, connection, connectionArgs);
                                            return Proxy.newProxyInstance(PreparedStatement.class.getClassLoader(),
                                                    new Class<?>[]{PreparedStatement.class},
                                                    (statementProxy, statementMethod, statementArgs) -> {
                                                        if (statementMethod.getName().equals("executeQuery")) {
                                                            throw new SQLException("simulated work failure");
                                                        }
                                                        return invoke(statementMethod, statement, statementArgs);
                                                    });
                                        }
                                        break;
                                    default:
                                        break;
                                }
                                return invoke(connectionMethod, connection, connectionArgs);
                            });
                });
    }

    private static AgentRuntimeRegistrationRequest request() {
        return new AgentRuntimeRegistrationRequest(
                "tenant-connection", "agent-connection", "instance-connection",
                "owner-connection", Duration.ofSeconds(30));
    }

    private static Object invoke(Method method, Object target, Object[] args) throws Throwable {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException failure) {
            throw failure.getCause();
        }
    }
}
