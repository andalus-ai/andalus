package tech.kayys.andalus.model.catalog;

import java.util.Objects;
import java.util.Optional;

/**
 * Immutable execution identity snapshot for budget-scope derivation.
 *
 * <p>Only an authenticated transport/runtime adapter may create this value.
 * Values must come from verified principal claims and authoritative
 * application/agent/execution registries, never request parameters, model
 * output, prompts, tool arguments, or arbitrary context attributes.</p>
 */
public record TrustedBudgetScopeContext(
        String tenantId,
        String agentId,
        String executionId,
        Optional<String> organizationId,
        Optional<String> projectId,
        Optional<String> applicationId) {

    public TrustedBudgetScopeContext {
        tenantId = required(tenantId, "tenantId");
        agentId = required(agentId, "agentId");
        executionId = required(executionId, "executionId");
        organizationId = normalize(organizationId, "organizationId");
        projectId = normalize(projectId, "projectId");
        applicationId = normalize(applicationId, "applicationId");
    }

    private static Optional<String> normalize(Optional<String> value, String field) {
        Objects.requireNonNull(value, field + " is required");
        return value.map(v -> required(v, field));
    }

    private static String required(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value.trim();
    }
}
