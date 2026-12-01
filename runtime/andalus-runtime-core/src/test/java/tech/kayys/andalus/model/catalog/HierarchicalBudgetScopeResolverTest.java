package tech.kayys.andalus.model.catalog;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class HierarchicalBudgetScopeResolverTest {

    private final HierarchicalBudgetScopeResolver resolver = new HierarchicalBudgetScopeResolver();

    @Test
    void derivesOnlyScopesPresentInTrustedContext() {
        var context = new TrustedBudgetScopeContext(
                "tenant-1", "agent-1", "execution-1",
                Optional.empty(), Optional.empty(), Optional.empty());

        var scopes = resolver.resolve(context);

        assertEquals(3, scopes.size());
        assertEquals(UsageAccountingStore.BudgetScope.Level.TENANT, scopes.get(0).level());
        assertEquals("tenant-1", scopes.get(0).scopeId());
        assertEquals(UsageAccountingStore.BudgetScope.Level.AGENT, scopes.get(1).level());
        assertEquals(UsageAccountingStore.BudgetScope.Level.TASK, scopes.get(2).level());
    }

    @Test
    void includesExplicitHostVerifiedHierarchy() {
        var context = new TrustedBudgetScopeContext(
                "tenant-1", "agent-1", "execution-1",
                Optional.of("org-1"), Optional.of("project-1"), Optional.of("app-1"));

        var scopes = resolver.resolve(context);

        assertEquals(6, scopes.size());
        assertEquals(UsageAccountingStore.BudgetScope.Level.ORGANIZATION, scopes.get(0).level());
        assertEquals(UsageAccountingStore.BudgetScope.Level.TENANT, scopes.get(1).level());
        assertEquals(UsageAccountingStore.BudgetScope.Level.PROJECT, scopes.get(2).level());
        assertEquals(UsageAccountingStore.BudgetScope.Level.APPLICATION, scopes.get(3).level());
        assertEquals(UsageAccountingStore.BudgetScope.Level.AGENT, scopes.get(4).level());
        assertEquals(UsageAccountingStore.BudgetScope.Level.TASK, scopes.get(5).level());
    }

    @Test
    void compositeScopeIdsCannotCollideOnDelimiterBoundaries() {
        var left = resolver.resolve(new TrustedBudgetScopeContext(
                "a:b", "c", "task", Optional.empty(), Optional.empty(), Optional.empty()));
        var right = resolver.resolve(new TrustedBudgetScopeContext(
                "a", "b:c", "task", Optional.empty(), Optional.empty(), Optional.empty()));

        assertNotEquals(left.get(1).scopeId(), right.get(1).scopeId());
    }

    @Test
    void rejectsMissingTenantOrExecutionIdentity() {
        assertThrows(IllegalArgumentException.class, () -> new TrustedBudgetScopeContext(
                " ", "agent", "execution", Optional.empty(), Optional.empty(), Optional.empty()));
        assertThrows(IllegalArgumentException.class, () -> new TrustedBudgetScopeContext(
                "tenant", "agent", null, Optional.empty(), Optional.empty(), Optional.empty()));
    }

    @Test
    void rejectsNullOptionalInsteadOfSilentlyDroppingIt() {
        assertThrows(NullPointerException.class, () -> new TrustedBudgetScopeContext(
                "tenant", "agent", "execution", null, Optional.empty(), Optional.empty()));
    }
}
