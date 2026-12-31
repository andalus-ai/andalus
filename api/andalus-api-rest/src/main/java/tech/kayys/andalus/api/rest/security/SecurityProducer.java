package tech.kayys.andalus.api.rest.security;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;
import tech.kayys.andalus.security.delegation.DefaultDelegationAttenuator;
import tech.kayys.andalus.security.delegation.DefaultDelegationService;
import tech.kayys.andalus.security.delegation.DelegationAttenuator;
import tech.kayys.andalus.security.delegation.DelegationConstraints;
import tech.kayys.andalus.security.delegation.DelegationPolicy;
import tech.kayys.andalus.security.delegation.DelegationRequest;
import tech.kayys.andalus.security.delegation.DelegationService;
import tech.kayys.andalus.security.identity.IdentityType;
import tech.kayys.andalus.security.propagation.SecurityContextSnapshot;

import java.time.Clock;
import java.util.Collection;
import java.util.Set;

/**
 * CDI producer providing security delegation services.
 */
@ApplicationScoped
public class SecurityProducer {

    public static final String DELEGATION_ROLE = "andalus.security.delegate";

    @Produces
    @ApplicationScoped
    public DelegationAttenuator produceAttenuator() {
        return new DefaultDelegationAttenuator();
    }

    @Produces
    @ApplicationScoped
    public DelegationPolicy producePolicy() {
        return SecurityProducer::mayDelegate;
    }

    static boolean mayDelegate(SecurityContextSnapshot parent, DelegationRequest request) {
        if (parent == null || request == null
                || parent.principal().type() != IdentityType.USER
                || !parent.tenant().hasTenant()
                || !parent.principal().roles().contains(DELEGATION_ROLE)) {
            return false;
        }

        DelegationConstraints constraints = request.constraints();
        if (!constraints.canDelegate()
                || constraints.allowedCapabilities().contains("*")
                || constraints.allowedActions().contains("*")) {
            return false;
        }

        Object permissionClaim = parent.attributes().get("permissions");
        if (!(permissionClaim instanceof Collection<?> claims)) {
            return false;
        }

        Set<String> permissions = claims.stream()
                .filter(String.class::isInstance)
                .map(String.class::cast)
                .filter(value -> !value.isBlank() && !"*".equals(value.trim()))
                .collect(java.util.stream.Collectors.toUnmodifiableSet());

        if (permissions.size() != claims.size()) {
            return false;
        }

        return constraints.allowedCapabilities().stream().allMatch(permissions::contains)
                && constraints.allowedActions().stream().allMatch(permissions::contains);
    }

    @Produces
    @ApplicationScoped
    public DelegationService produceDelegationService(
            DelegationAttenuator attenuator,
            DelegationPolicy policy) {
        return new DefaultDelegationService(attenuator, policy, Clock.systemUTC());
    }
}
