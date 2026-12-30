package tech.kayys.andalus.agent.integration.workflow;

import io.quarkus.security.identity.SecurityIdentity;
import jakarta.enterprise.inject.Instance;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class SecurityIdentityWorkflowTenantContextTest {

    @Test
    void resolvesTenantFromAuthenticatedIdentityAttribute() {
        @SuppressWarnings("unchecked")
        Instance<SecurityIdentity> instance = mock(Instance.class);
        SecurityIdentity identity = mock(SecurityIdentity.class);
        when(instance.isResolvable()).thenReturn(true);
        when(instance.get()).thenReturn(identity);
        when(identity.isAnonymous()).thenReturn(false);
        when(identity.getAttribute("tenantId")).thenReturn("tenant-a");

        assertThat(new SecurityIdentityWorkflowTenantContext(instance).requireTenantId())
                .isEqualTo("tenant-a");
    }

    @Test
    void rejectsMissingIdentity() {
        @SuppressWarnings("unchecked")
        Instance<SecurityIdentity> instance = mock(Instance.class);
        when(instance.isResolvable()).thenReturn(false);

        assertThatThrownBy(() -> new SecurityIdentityWorkflowTenantContext(instance).requireTenantId())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("security identity");
    }

    @Test
    void rejectsAnonymousIdentity() {
        @SuppressWarnings("unchecked")
        Instance<SecurityIdentity> instance = mock(Instance.class);
        SecurityIdentity identity = mock(SecurityIdentity.class);
        when(instance.isResolvable()).thenReturn(true);
        when(instance.get()).thenReturn(identity);
        when(identity.isAnonymous()).thenReturn(true);

        assertThatThrownBy(() -> new SecurityIdentityWorkflowTenantContext(instance).requireTenantId())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("authenticated identity");
    }

    @Test
    void rejectsIdentityWithoutTenantAttribute() {
        @SuppressWarnings("unchecked")
        Instance<SecurityIdentity> instance = mock(Instance.class);
        SecurityIdentity identity = mock(SecurityIdentity.class);
        when(instance.isResolvable()).thenReturn(true);
        when(instance.get()).thenReturn(identity);
        when(identity.isAnonymous()).thenReturn(false);
        when(identity.getAttribute("tenantId")).thenReturn(null);

        assertThatThrownBy(() -> new SecurityIdentityWorkflowTenantContext(instance).requireTenantId())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("tenantId");
    }
}
