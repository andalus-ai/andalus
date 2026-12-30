package tech.kayys.andalus.model.catalog;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.postgresql.ds.PGSimpleDataSource;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.Statement;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies the ledger's cross-instance locking/idempotency behavior on PostgreSQL.
 * Docker-less environments skip this class; CI should run it with a Docker service.
 */
@Testcontainers(disabledWithoutDocker = true)
class JdbcUsageAccountingStorePostgresTest {
    @Container
    static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>("postgres:16-alpine");

    private JdbcUsageAccountingStore first;
    private JdbcUsageAccountingStore second;
    private UsageAccountingStore.BudgetScope organization;
    private UsageAccountingStore.BudgetScope tenant;

    @BeforeEach
    void setUp() throws Exception {
        DataSource schemaDataSource = dataSource();
        first = new JdbcUsageAccountingStore(dataSource());
        second = new JdbcUsageAccountingStore(dataSource());
        first.initializeSchema();

        try (Connection connection = schemaDataSource.getConnection();
             Statement statement = connection.createStatement()) {
            statement.executeUpdate("DELETE FROM andalus_model_usage_event");
            statement.executeUpdate("DELETE FROM andalus_model_reservation_scope");
            statement.executeUpdate("DELETE FROM andalus_model_reservation");
            statement.executeUpdate("DELETE FROM andalus_model_budget");
        }

        organization = new UsageAccountingStore.BudgetScope(
                UsageAccountingStore.BudgetScope.Level.ORGANIZATION, "org-postgres");
        tenant = new UsageAccountingStore.BudgetScope(
                UsageAccountingStore.BudgetScope.Level.TENANT, "tenant-postgres");
        first.configureBudget(organization, "USD", new BigDecimal("10.00"));
        first.configureBudget(tenant, "USD", new BigDecimal("10.00"));
    }

    @Test
    void independentInstancesCannotOverspendSharedHierarchicalBudgets() throws Exception {
        var requestA = request("pg-reservation-a", "pg-invocation-a", new BigDecimal("7.00"));
        var requestB = request("pg-reservation-b", "pg-invocation-b", new BigDecimal("7.00"));

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch start = new CountDownLatch(1);
            Future<UsageAccountingStore.ReservationResult> a = executor.submit(() -> {
                ready.countDown();
                assertTrue(start.await(10, TimeUnit.SECONDS));
                return first.reserve(requestA);
            });
            Future<UsageAccountingStore.ReservationResult> b = executor.submit(() -> {
                ready.countDown();
                assertTrue(start.await(10, TimeUnit.SECONDS));
                return second.reserve(requestB);
            });

            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            var resultA = a.get(30, TimeUnit.SECONDS);
            var resultB = b.get(30, TimeUnit.SECONDS);

            long reserved = List.of(resultA, resultB).stream()
                    .filter(result -> result.status() == UsageAccountingStore.ReservationStatus.RESERVED)
                    .count();
            long rejected = List.of(resultA, resultB).stream()
                    .filter(result -> result.status() == UsageAccountingStore.ReservationStatus.REJECTED_BUDGET)
                    .count();

            assertEquals(1, reserved, "exactly one concurrent reservation must win");
            assertEquals(1, rejected, "the other reservation must fail the shared budget check");
            assertEquals(UsageAccountingStore.ReservationState.HELD,
                    first.findReservation(resultA.status() == UsageAccountingStore.ReservationStatus.RESERVED
                            ? requestA.reservationId() : requestB.reservationId()).orElseThrow().state());
        }
    }

    @Test
    void concurrentDuplicateReservationAcrossInstancesIsIdempotent() throws Exception {
        var request = request("pg-idempotent-reservation", "pg-idempotent-invocation",
                new BigDecimal("3.00"));

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch start = new CountDownLatch(1);
            Future<UsageAccountingStore.ReservationResult> a = executor.submit(() -> {
                ready.countDown();
                assertTrue(start.await(10, TimeUnit.SECONDS));
                return first.reserve(request);
            });
            Future<UsageAccountingStore.ReservationResult> b = executor.submit(() -> {
                ready.countDown();
                assertTrue(start.await(10, TimeUnit.SECONDS));
                return second.reserve(request);
            });

            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            var resultA = a.get(30, TimeUnit.SECONDS);
            var resultB = b.get(30, TimeUnit.SECONDS);

            assertEquals(1, List.of(resultA, resultB).stream()
                    .filter(result -> result.status() == UsageAccountingStore.ReservationStatus.RESERVED)
                    .count());
            assertEquals(1, List.of(resultA, resultB).stream()
                    .filter(result -> result.status() == UsageAccountingStore.ReservationStatus.REPLAYED)
                    .count());
            var snapshot = first.findReservation(request.reservationId()).orElseThrow();
            assertEquals(0, new BigDecimal("3.00").compareTo(snapshot.remainingReserved()));
            assertEquals(UsageAccountingStore.ReservationState.HELD, snapshot.state());
        }
    }

    @Test
    void reservationCanBeRecoveredAndReconciledByAnotherRuntimeInstance() {
        var request = request("pg-recovery-reservation", "pg-recovery-invocation",
                new BigDecimal("2.00"));
        assertEquals(UsageAccountingStore.ReservationStatus.RESERVED, first.reserve(request).status());

        var recovered = second.findReservation(request.reservationId()).orElseThrow();
        assertEquals(UsageAccountingStore.ReservationState.HELD, recovered.state());
        assertEquals(0, new BigDecimal("2.00").compareTo(recovered.remainingReserved()));

        ModelUsage usage = new ModelUsage("provider", "model", Optional.empty(),
                12, 4, 0, 0, ModelUsage.Source.PROVIDER_REPORTED, Instant.now());
        var reconciliation = new UsageAccountingStore.ReconciliationRequest(
                request.reservationId(), "pg-recovery-event", request.invocationId(),
                usage, "USD", new BigDecimal("1.25"), Instant.now());

        assertEquals(UsageAccountingStore.ReconciliationStatus.RECONCILED,
                second.reconcile(reconciliation).status());
        assertEquals(UsageAccountingStore.ReservationState.RECONCILED,
                first.findReservation(request.reservationId()).orElseThrow().state());
        assertEquals(0, BigDecimal.ZERO.compareTo(
                first.findReservation(request.reservationId()).orElseThrow().remainingReserved()));
    }

    private UsageAccountingStore.ReservationRequest request(
            String reservationId, String invocationId, BigDecimal amount) {
        return new UsageAccountingStore.ReservationRequest(
                reservationId, invocationId, "USD", amount,
                List.of(organization, tenant), Instant.now());
    }

    private static DataSource dataSource() {
        PGSimpleDataSource dataSource = new PGSimpleDataSource();
        dataSource.setURL(POSTGRES.getJdbcUrl());
        dataSource.setUser(POSTGRES.getUsername());
        dataSource.setPassword(POSTGRES.getPassword());
        return dataSource;
    }
}
