package tech.kayys.andalus.model.catalog;

import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class UsageAccountingStoreContractTest {
    @Test
    void reservationNormalizesCurrencyAndOrdersScopes() {
        var tenant = new UsageAccountingStore.BudgetScope(UsageAccountingStore.BudgetScope.Level.TENANT, "tenant-1");
        var organization = new UsageAccountingStore.BudgetScope(UsageAccountingStore.BudgetScope.Level.ORGANIZATION, "org-1");
        var request = new UsageAccountingStore.ReservationRequest("r-1", "i-1", "usd",
                new BigDecimal("1.25"), List.of(tenant, organization), Instant.EPOCH);
        assertEquals("USD", request.currency());
        assertEquals(UsageAccountingStore.BudgetScope.Level.ORGANIZATION, request.scopes().getFirst().level());
    }

    @Test
    void rejectsNonPositiveAmountsAndDuplicateHierarchyLevels() {
        var org = new UsageAccountingStore.BudgetScope(UsageAccountingStore.BudgetScope.Level.ORGANIZATION, "org-1");
        assertThrows(IllegalArgumentException.class, () -> new UsageAccountingStore.ReservationRequest(
                "r-1", "i-1", "USD", BigDecimal.ZERO, List.of(org), Instant.EPOCH));
        assertThrows(IllegalArgumentException.class, () -> new UsageAccountingStore.ReservationRequest(
                "r-2", "i-1", "USD", BigDecimal.ONE, List.of(org, org), Instant.EPOCH));
    }

    @Test
    void unpricedUsageMustKeepReservationHeld() {
        assertThrows(IllegalArgumentException.class,
                () -> new UsageAccountingStore.UnpricedUsageResult(true, false, "event-1"));
    }
}