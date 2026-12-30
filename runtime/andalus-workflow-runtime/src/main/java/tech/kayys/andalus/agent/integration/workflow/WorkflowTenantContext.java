package tech.kayys.andalus.agent.integration.workflow;

/**
 * Resolves the authenticated tenant for application-facing workflow operations.
 *
 * <p>Implementations must derive the tenant from trusted request/security context,
 * never from workflow backend configuration or caller-supplied workflow inputs.</p>
 */
public interface WorkflowTenantContext {

    /**
     * Returns the current authenticated tenant identifier.
     *
     * @throws IllegalStateException when no trusted tenant is available
     */
    String requireTenantId();
}
