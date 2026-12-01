package tech.kayys.andalus.model.catalog;

import java.util.List;

/**
 * Derives the complete budget hierarchy from a trusted execution snapshot.
 *
 * <p>Implementations must not accept caller-selected scope lists. The default
 * resolver maps only identity fields already established by the authenticated
 * application boundary. Hosts may provide a stricter resolver to add
 * organization/project/application ownership checks.</p>
 */
@FunctionalInterface
public interface TrustedBudgetScopeResolver {
    List<UsageAccountingStore.BudgetScope> resolve(TrustedBudgetScopeContext context);
}
