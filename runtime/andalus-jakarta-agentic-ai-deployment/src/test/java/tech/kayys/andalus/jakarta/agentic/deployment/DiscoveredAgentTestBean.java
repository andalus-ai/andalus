package tech.kayys.andalus.jakarta.agentic.deployment;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import jakarta.ai.agent.Agent;
import jakarta.ai.agent.Trigger;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/**
 * Included in the Quarkus extension test archive to exercise build-time
 * Jakarta Agentic AI discovery and synthetic trigger observer dispatch.
 */
@Agent
@ApplicationScoped
public class DiscoveredAgentTestBean {

    private static final AtomicReference<String> LAST_EVENT = new AtomicReference<>();
    private static final AtomicReference<UUID> LAST_WORKFLOW_INSTANCE = new AtomicReference<>();

    @Inject
    WorkflowScopedTestBean workflowScopedBean;

    @Trigger
    public void onEvent(String event) {
        LAST_EVENT.set(event);
        LAST_WORKFLOW_INSTANCE.set(workflowScopedBean.instanceId());
    }

    static void reset() {
        LAST_EVENT.set(null);
        LAST_WORKFLOW_INSTANCE.set(null);
    }

    static String lastEvent() {
        return LAST_EVENT.get();
    }

    static UUID lastWorkflowInstance() {
        return LAST_WORKFLOW_INSTANCE.get();
    }
}
