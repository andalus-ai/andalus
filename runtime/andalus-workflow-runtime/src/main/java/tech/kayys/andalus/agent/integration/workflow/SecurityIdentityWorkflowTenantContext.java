package tech.kayys.andalus.agent.integration.workflow;

import io.quarkus.arc.DefaultBean;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import io.quarkus.security.identity.SecurityIdentity;

/**
 * Default tenant resolver backed by the authenticated Quarkus security identity.
 *
 * <p>Authentication mechanisms must populate the trusted {@code tenantId}
 * identity attribute. Applications with another tenant-context mechanism can
 * provide their own {@link WorkflowTenantContext} bean.</p>
 */
@DefaultBean
@ApplicationScoped
public class SecurityIdentityWorkflowTenantContext implements WorkflowTenantContext {

    private final Instance<SecurityIdentity> securityIdentity;

    @Inject
    public SecurityIdentityWorkflowTenantContext(Instance<SecurityIdentity> securityIdentity) {
        this.securityIdentity = securityIdentity;
    }

    @Override
    public String requireTenantId() {
        if (securityIdentity == null || !securityIdentity.isResolvable()) {
            throw new IllegalStateException("No authenticated security identity is available for workflow tenant resolution");
        }

        SecurityIdentity identity = securityIdentity.get();
        if (identity == null || identity.isAnonymous()) {
            throw new IllegalStateException("An authenticated identity is required for tenant-scoped workflow operations");
        }

        Object tenantAttribute = identity.getAttribute("tenantId");
        if (!(tenantAttribute instanceof String tenantId) || tenantId.isBlank()) {
            throw new IllegalStateException("Authenticated identity does not contain a valid tenantId attribute");
        }
        return tenantId;
    }
}
