package tech.kayys.andalus.jakarta.agentic.deployment;

import jakarta.ai.agent.WorkflowScoped;
import io.quarkus.arc.Unremovable;

import java.util.UUID;

/**
 * Application bean used to verify that the extension registers the Jakarta
 * Agentic AI normal scope with Quarkus ArC.
 */
@WorkflowScoped
@Unremovable
public class WorkflowScopedTestBean {

    private final UUID instanceId = UUID.randomUUID();

    public UUID instanceId() {
        return instanceId;
    }
}
