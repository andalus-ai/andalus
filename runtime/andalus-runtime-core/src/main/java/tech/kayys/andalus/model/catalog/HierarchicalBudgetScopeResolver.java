package tech.kayys.andalus.model.catalog;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Deterministic hierarchy builder for authenticated model invocations.
 *
 * <p>Tenant is mandatory. Organization, project, and application scopes are
 * included only when supplied by the trusted host adapter. Agent and task
 * scopes are always derived from the authoritative agent and execution IDs.</p>
 */
public final class HierarchicalBudgetScopeResolver implements TrustedBudgetScopeResolver {

    @Override
    public List<UsageAccountingStore.BudgetScope> resolve(TrustedBudgetScopeContext context) {
        Objects.requireNonNull(context, "trusted context is required");
        List<UsageAccountingStore.BudgetScope> scopes = new ArrayList<>();
        context.organizationId().ifPresent(id -> add(scopes,
                UsageAccountingStore.BudgetScope.Level.ORGANIZATION, id));
        add(scopes, UsageAccountingStore.BudgetScope.Level.TENANT, context.tenantId());
        context.projectId().ifPresent(id -> add(scopes,
                UsageAccountingStore.BudgetScope.Level.PROJECT, scoped(context.tenantId(), id)));
        context.applicationId().ifPresent(id -> add(scopes,
                UsageAccountingStore.BudgetScope.Level.APPLICATION, scoped(context.tenantId(), id)));
        add(scopes, UsageAccountingStore.BudgetScope.Level.AGENT,
                scoped(context.tenantId(), context.agentId()));
        add(scopes, UsageAccountingStore.BudgetScope.Level.TASK,
                scoped(context.tenantId(), context.executionId()));
        return List.copyOf(scopes);
    }

    private static void add(List<UsageAccountingStore.BudgetScope> scopes,
            UsageAccountingStore.BudgetScope.Level level, String id) {
        scopes.add(new UsageAccountingStore.BudgetScope(level, id));
    }

    /** Length-prefix encoding avoids delimiter ambiguity in composite IDs. */
    private static String scoped(String tenantId, String childId) {
        return tenantId.length() + ":" + tenantId + childId.length() + ":" + childId;
    }
}
