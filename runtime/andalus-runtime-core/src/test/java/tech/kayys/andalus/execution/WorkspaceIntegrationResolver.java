package tech.kayys.andalus.execution;

import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Alternative;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

/** Test-only application resolver that grants one exact tenant/principal/agent tuple. */
@Alternative
@Priority(1)
@ApplicationScoped
public class WorkspaceIntegrationResolver implements WorkspaceResolver {
    static final AtomicReference<Path> ROOT = new AtomicReference<>();

    @Override
    public Optional<Path> resolve(WorkspaceRequest request) {
        if (!"tenant-a".equals(request.tenantId())
                || !"user-a".equals(request.principalId())
                || !"agent-a".equals(request.agentId())) {
            return Optional.empty();
        }
        return Optional.ofNullable(ROOT.get());
    }
}
