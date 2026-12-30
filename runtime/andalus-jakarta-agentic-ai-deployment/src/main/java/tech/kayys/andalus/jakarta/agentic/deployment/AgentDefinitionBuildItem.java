package tech.kayys.andalus.jakarta.agentic.deployment;

import org.jboss.jandex.Type;

import io.quarkus.builder.item.MultiBuildItem;

/**
 * Build-time description of one discovered Jakarta Agentic AI agent.
 *
 * <p>The Jandex event type is retained intact so later deployment steps can
 * preserve parameterized event types without loading application classes
 * during augmentation.</p>
 */
public final class AgentDefinitionBuildItem extends MultiBuildItem {

    private final String agentClassName;
    private final String triggerMethodName;
    private final Type triggerEventType;

    public AgentDefinitionBuildItem(
            String agentClassName,
            String triggerMethodName,
            Type triggerEventType) {
        this.agentClassName = agentClassName;
        this.triggerMethodName = triggerMethodName;
        this.triggerEventType = triggerEventType;
    }

    public String getAgentClassName() {
        return agentClassName;
    }

    public String getTriggerMethodName() {
        return triggerMethodName;
    }

    public Type getTriggerEventType() {
        return triggerEventType;
    }

    /**
     * Retained as a convenience for consumers that only need the raw type.
     */
    public String getTriggerEventTypeName() {
        return triggerEventType.name().toString();
    }
}
