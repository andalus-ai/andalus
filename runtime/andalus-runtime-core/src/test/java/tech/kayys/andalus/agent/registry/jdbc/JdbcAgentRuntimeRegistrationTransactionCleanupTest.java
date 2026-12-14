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
import java.util.ArrayList;
import java.util.List;

import javax.sql.DataSource;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import tech.kayys.andalus.agent.capability.AgentRuntimeRegistrationRequest;

/** Verifies transaction cleanup failures do not hide the primary JDBC failure. */
class JdbcAgentRuntimeRegistrationTransactionCleanupTest {

    private JdbcDataSource delegate;

    @BeforeEach
    void setUp() throws Exception {
        delegate = new JdbcDataSource();
        delegate.setURL("jdbc:h2:mem:agent-registry-cleanup;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000");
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
    void rollbackAndAutoCommitRestoreFailuresAreSuppressedOnPrimaryFailure() {
        Faults faults = new Faults(true, true, true, false);
        JdbcAgentRuntimeRegistrationStore store =
                new JdbcAgentRuntimeRegistrationStore(faultingDataSource(faults));

        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> store.acquire(request()));

        assertTrue(failure.getCause() instanceof SQLException);
        assertEquals("simulated work failure", failure.getCause().getMessage());
        assertEquals(2, failure.getCause().getSuppressed().length);
        assertEquals("simulated rollback failure",
                failure.getCause().getSuppressed()[0].getMessage());
        assertEquals("simulated auto-commit restore failure",
                failure.getCause().getSuppressed()[1].getMessage());
        assertEquals(List.of(false, true), faults.autoCommitChanges);
    }

    @Test
    void successfulTransactionRestoresOriginalAutoCommitState() {
        Faults faults = new Faults(false, false, false, false);
        JdbcAgentRuntimeRegistrationStore store =
                new JdbcAgentRuntimeRegistrationStore(faultingDataSource(faults));

        assertTrue(store.acquire(request()).isPresent());
        assertEquals(List.of(false, true), faults.autoCommitChanges);
    }

    @Test
    void failedTransitionIntoManualCommitStillAttemptsOriginalStateRestore() {
        Faults faults = new Faults(false, false, false, true);
        JdbcAgentRuntimeRegistrationStore store =
                new JdbcAgentRuntimeRegistrationStore(faultingDataSource(faults));

        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> store.acquire(request()));

        assertEquals("agent runtime registration JDBC operation failed", failure.getMessage());
        assertEquals("simulated transaction begin failure", failure.getCause().getMessage());
        assertEquals(List.of(false, true), faults.autoCommitChanges);
    }

    @Test
    void autoCommitRestoreFailureAfterSuccessfulCommitIsReported() {
        Faults faults = new Faults(false, false, true, false);
        JdbcAgentRuntimeRegistrationStore store =
                new JdbcAgentRuntimeRegistrationStore(faultingDataSource(faults));

        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> store.acquire(request()));

        assertEquals("failed to restore JDBC connection auto-commit state", failure.getMessage());
        assertTrue(failure.getCause() instanceof SQLException);
        assertEquals("simulated auto-commit restore failure", failure.getCause().getMessage());
        assertEquals(List.of(false, true), faults.autoCommitChanges);
    }

    private DataSource faultingDataSource(Faults faults) {
        return (DataSource) Proxy.newProxyInstance(
                DataSource.class.getClassLoader(), new Class<?>[]{DataSource.class},
                (proxy, method, args) -> {
                    Object result = invoke(method, delegate, args);
                    if (!method.getName().equals("getConnection")) {
                        return result;
                    }
                    Connection connection = (Connection) result;
                    return Proxy.newProxyInstance(Connection.class.getClassLoader(),
                            new Class<?>[]{Connection.class}, (connectionProxy, connectionMethod, connectionArgs) -> {
                                if (connectionMethod.getName().equals("setAutoCommit")) {
                                    boolean requested = (boolean) connectionArgs[0];
                                    faults.autoCommitChanges.add(requested);
                                    if (!requested && faults.failBegin) {
                                        throw new SQLException("simulated transaction begin failure");
                                    }
                                    if (requested && faults.failRestore) {
                                        throw new SQLException("simulated auto-commit restore failure");
                                    }
                                }
                                if (connectionMethod.getName().equals("rollback") && faults.failRollback) {
                                    throw new SQLException("simulated rollback failure");
                                }
                                if (connectionMethod.getName().equals("prepareStatement")
                                        && connectionArgs != null && connectionArgs.length > 0
                                        && connectionArgs[0] instanceof String sql) {
                                    PreparedStatement statement = (PreparedStatement)
                                            invoke(connectionMethod, connection, connectionArgs);
                                    if (faults.failWork && sql.contains("SELECT CURRENT_TIMESTAMP")) {
                                        return Proxy.newProxyInstance(PreparedStatement.class.getClassLoader(),
                                                new Class<?>[]{PreparedStatement.class},
                                                (statementProxy, statementMethod, statementArgs) -> {
                                                    if (statementMethod.getName().equals("executeQuery")) {
                                                        throw new SQLException("simulated work failure");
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

    private static AgentRuntimeRegistrationRequest request() {
        return new AgentRuntimeRegistrationRequest(
                "tenant-cleanup", "agent-cleanup", "instance-cleanup",
                "owner-cleanup", Duration.ofSeconds(30));
    }

    private static Object invoke(Method method, Object target, Object[] args) throws Throwable {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException failure) {
            throw failure.getCause();
        }
    }

    private static final class Faults {
        private final boolean failWork;
        private final boolean failRollback;
        private final boolean failRestore;
        private final boolean failBegin;
        private final List<Boolean> autoCommitChanges = new ArrayList<>();

        private Faults(boolean failWork, boolean failRollback, boolean failRestore, boolean failBegin) {
            this.failWork = failWork;
            this.failRollback = failRollback;
            this.failRestore = failRestore;
            this.failBegin = failBegin;
        }
    }
}
