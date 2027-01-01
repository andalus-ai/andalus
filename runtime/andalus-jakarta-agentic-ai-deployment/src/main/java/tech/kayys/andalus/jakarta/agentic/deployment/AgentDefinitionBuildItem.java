package tech.kayys.andalus.jakarta.agentic.deployment;

import java.util.List;

import org.jboss.jandex.MethodInfo;
import org.jboss.jandex.Type;

import io.quarkus.builder.item.MultiBuildItem;

/**
 * Build-time description of one discovered Jakarta Agentic AI agent.
 *
 * <p>The Jandex event type and trigger method are retained intact so later
 * deployment steps can register observers without loading application classes
 * during augmentation.</p>
 */
public final class AgentDefinitionBuildItem extends MultiBuildItem {

    private final String agentClassName;
    private final String triggerMethodName;
    private final Type triggerEventType;
    private final MethodInfo triggerMethod;
    private final List<MethodInfo> orderedExecutionMethods;

    public AgentDefinitionBuildItem(
            String agentClassName,
            String triggerMethodName,
            Type triggerEventType) {
        this(agentClassName, triggerMethodName, triggerEventType, null, List.of());
    }

    public AgentDefinitionBuildItem(
            String agentClassName,
            String triggerMethodName,
            Type triggerEventType,
            MethodInfo triggerMethod) {
        this(agentClassName, triggerMethodName, triggerEventType, triggerMethod, List.of());
    }

    public AgentDefinitionBuildItem(String agentClassName, String triggerMethodName, Type triggerEventType,
            MethodInfo triggerMethod, List<MethodInfo> orderedExecutionMethods) {
        this.agentClassName = agentClassName;
        this.triggerMethodName = triggerMethodName;
        this.triggerEventType = triggerEventType;
        this.triggerMethod = triggerMethod;
        this.orderedExecutionMethods = List.copyOf(orderedExecutionMethods);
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
     * Returns the exact effective trigger method selected by the Jandex
     * inheritance/override validator. May be {@code null} for callers using
     * the legacy three-argument constructor.
     */
    public MethodInfo getTriggerMethod() {
        return triggerMethod;
    }

    /** Returns the effective Decision/Action methods in specification order. */
    public List<MethodInfo> getOrderedExecutionMethods() {
        return orderedExecutionMethods;
    }

    /**
     * Retained as a convenience for consumers that only need the raw type.
     */
    public String getTriggerEventTypeName() {
        return triggerEventType.name().toString();
    }
}
