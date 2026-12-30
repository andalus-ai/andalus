package tech.kayys.andalus.jakarta.agentic.deployment;

import jakarta.ai.agent.Agent;
import jakarta.ai.agent.Trigger;
import jakarta.enterprise.context.ApplicationScoped;

/**
 * Included in the Quarkus extension test archive to exercise build-time
 * Jakarta Agentic AI discovery during real ArC augmentation.
 */
@Agent
@ApplicationScoped
public class DiscoveredAgentTestBean {

    @Trigger
    public void onEvent(String event) {
    }
}
