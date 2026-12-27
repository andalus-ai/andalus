package tech.kayys.andalus.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import tech.kayys.andalus.agent.AgentContext;
import tech.kayys.andalus.execution.snapshot.ExecutionCheckpointValueJsonCodec;
import tech.kayys.andalus.execution.snapshot.ExecutionCheckpointEnvelopeCodec;

/**
 * Verifies that the PostgreSQL checkpoint adapter never commits a transaction
 * owned by the host or by another caller.
 */
class PostgresExecutionCheckpointValueStoreConnectionOwnershipTest {

    @Test
    void refusesHostManagedTransactionsBeforeSqlOrConnectionStateMutation() {
        AtomicInteger commits = new AtomicInteger();
        AtomicInteger rollbacks = new AtomicInteger();
        AtomicInteger autoCommitChanges = new AtomicInteger();
        AtomicInteger statements = new AtomicInteger();
        AtomicInteger closes = new AtomicInteger();

        DataSource dataSource = hostManagedDataSource(
                commits, rollbacks, autoCommitChanges, statements, closes);
        PostgresExecutionCheckpointValueStore store = new PostgresExecutionCheckpointValueStore(
                dataSource, new ExecutionCheckpointValueJsonCodec(new ObjectMapper()));

        IllegalStateException saveFailure = assertThrows(
                IllegalStateException.class, () -> store.save(checkpoint()));
        IllegalStateException deleteFailure = assertThrows(
                IllegalStateException.class, () -> store.delete("execution-host-owned"));

        assertTrue(saveFailure.getMessage().contains("refusing to commit a host-managed transaction"));
        assertTrue(deleteFailure.getMessage().contains("refusing to commit a host-managed transaction"));
        assertEquals(0, commits.get());
        assertEquals(0, rollbacks.get());
        assertEquals(0, autoCommitChanges.get());
        assertEquals(0, statements.get());
        assertEquals(2, closes.get());
    }

    private static DataSource hostManagedDataSource(
            AtomicInteger commits,
            AtomicInteger rollbacks,
            AtomicInteger autoCommitChanges,
            AtomicInteger statements,
            AtomicInteger closes) {
        Connection connection = (Connection) Proxy.newProxyInstance(
                Connection.class.getClassLoader(),
                new Class<?>[]{Connection.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getAutoCommit" -> false;
                    case "setAutoCommit" -> {
                        autoCommitChanges.incrementAndGet();
                        yield null;
                    }
                    case "commit" -> {
                        commits.incrementAndGet();
                        yield null;
                    }
                    case "rollback" -> {
                        rollbacks.incrementAndGet();
                        yield null;
                    }
                    case "prepareStatement" -> {
                        statements.incrementAndGet();
                        throw new AssertionError("SQL must not execute on a host-managed transaction");
                    }
                    case "close" -> {
                        closes.incrementAndGet();
                        yield null;
                    }
                    case "isClosed" -> false;
                    case "toString" -> "host-managed-test-connection";
                    default -> null;
                });

        return (DataSource) Proxy.newProxyInstance(
                DataSource.class.getClassLoader(),
                new Class<?>[]{DataSource.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getConnection" -> connection;
                    case "toString" -> "host-managed-test-data-source";
                    default -> null;
                });
    }

    private static ExecutionCheckpointEnvelopeCodec.ExecutionCheckpointValue checkpoint() {
        AgentContext context = AgentContext.builder()
                .sessionId("session-host-owned")
                .build();
        ExecutionCheckpoint checkpoint = ExecutionCheckpoint.of(
                "execution-host-owned",
                ExecutionStatus.RUNNING,
                ExecutionPhase.INFERENCE,
                0,
                0,
                context);
        return ExecutionCheckpointStoreProducer.createEnvelopeCodec().encode(checkpoint);
    }
}
