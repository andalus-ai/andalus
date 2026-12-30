package tech.kayys.andalus.jakarta.agentic.deployment;

import io.quarkus.builder.item.MultiBuildItem;

/**
 * Build-time description of one discovered Jakarta Agentic AI agent.
 *
 * <p>The trigger event type is stored as a name so downstream deployment
 * steps can resolve it from the combined Jandex index without loading
 * application classes during augmentation.</p>
 */
public final class AgentDefinitionBuildItem extends MultiBuildItem {

    private final String agentClassName;
    private final String triggerMethodName;
    private final String triggerEventTypeName;

    public AgentDefinitionBuildItem(
            String agentClassName,
            String triggerMethodName,
            String triggerEventTypeName) {
        this.agentClassName = agentClassName;
        this.triggerMethodName = triggerMethodName;
        this.triggerEventTypeName = triggerEventTypeName;
    }

    public String getAgentClassName() {
        return agentClassName;
    }

    public String getTriggerMethodName() {
        return triggerMethodName;
    }

    public String getTriggerEventTypeName() {
        return triggerEventTypeName;
    }
}
