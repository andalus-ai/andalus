package tech.kayys.andalus.jakarta.agentic.deployment;

import jakarta.ai.agent.WorkflowScoped;
import jakarta.enterprise.inject.Default;
import jakarta.enterprise.inject.spi.EventContext;
import jakarta.enterprise.invoke.Invoker;

import io.quarkus.arc.deployment.BeanDiscoveryFinishedBuildItem;
import io.quarkus.arc.deployment.ContextRegistrationPhaseBuildItem;
import io.quarkus.arc.deployment.ContextRegistrationPhaseBuildItem.ContextConfiguratorBuildItem;
import io.quarkus.arc.deployment.CustomScopeBuildItem;
import io.quarkus.arc.deployment.InvokerFactoryBuildItem;
import io.quarkus.arc.deployment.ObserverRegistrationPhaseBuildItem;
import io.quarkus.arc.deployment.ObserverRegistrationPhaseBuildItem.ObserverConfiguratorBuildItem;
import io.quarkus.arc.processor.BeanInfo;
import io.quarkus.arc.processor.InvokerInfo;
import io.quarkus.deployment.annotations.BuildProducer;
import io.quarkus.deployment.annotations.BuildStep;
import io.quarkus.deployment.builditem.CombinedIndexBuildItem;
import io.quarkus.deployment.builditem.FeatureBuildItem;
import io.quarkus.deployment.builditem.IndexDependencyBuildItem;
import io.quarkus.gizmo2.creator.BlockCreator;
import io.quarkus.gizmo2.desc.ConstructorDesc;
import io.quarkus.gizmo2.desc.MethodDesc;

import org.jboss.jandex.DotName;

import tech.kayys.andalus.jakarta.agentic.context.AgentTriggerDispatcher;
import tech.kayys.andalus.jakarta.agentic.context.WorkflowContext;

/**
 * Registers the Jakarta Agentic AI normal scope and trigger-event observers
 * with Quarkus ArC.
 */
public class JakartaAgenticAiProcessor {

    private static final String FEATURE = "andalus-jakarta-agentic-ai";

    @BuildStep
    FeatureBuildItem feature() {
        return new FeatureBuildItem(FEATURE);
    }

    @BuildStep
    IndexDependencyBuildItem indexJakartaAgenticAiApi() {
        return new IndexDependencyBuildItem("jakarta.agentic-ai", "jakarta.agentic-ai-api");
    }

    @BuildStep
    CustomScopeBuildItem workflowScope() {
        return new CustomScopeBuildItem(DotName.createSimple(WorkflowScoped.class.getName()));
    }

    @BuildStep
    ContextConfiguratorBuildItem registerWorkflowContext(ContextRegistrationPhaseBuildItem phase) {
        return new ContextConfiguratorBuildItem(
                phase.getContext()
                        .configure(WorkflowScoped.class)
                        .normal()
                        .contextClass(WorkflowContext.class));
    }

    /**
     * Discovers application agents and validates their annotated lifecycle
     * structure before Quarkus creates the application.
     */
    @BuildStep
    void discoverAndValidateAgents(
            CombinedIndexBuildItem combinedIndex,
            BuildProducer<AgentDefinitionBuildItem> discoveredAgents) {
        for (AgentDefinitionValidator.AgentDescriptor agent :
                AgentDefinitionValidator.discover(combinedIndex.getIndex())) {
            discoveredAgents.produce(new AgentDefinitionBuildItem(
                    agent.className(),
                    agent.triggerMethodName(),
                    agent.triggerEventType(),
                    agent.triggerMethod(),
                    agent.orderedExecutionMethods()));
        }
    }

    /**
     * Registers one synthetic CDI observer for each validated @Trigger method.
     *
     * <p>Quarkus ArC generates the observer bytecode. The generated observer
     * instantiates an ArC method invoker, which performs CDI bean lookup and
     * invokes the trigger through the normal interception chain. The runtime
     * dispatcher activates @WorkflowScoped for the duration of that call.</p>
     */
    @BuildStep
    void registerTriggerObservers(
            ObserverRegistrationPhaseBuildItem observerRegistrationPhase,
            BeanDiscoveryFinishedBuildItem beanDiscovery,
            InvokerFactoryBuildItem invokerFactory,
            java.util.List<AgentDefinitionBuildItem> agents,
            BuildProducer<ObserverConfiguratorBuildItem> observerConfigurations) {

        for (AgentDefinitionBuildItem agent : agents) {
            if (agent.getTriggerMethod() == null) {
                throw new IllegalStateException("Missing Jandex trigger method for " + agent.getAgentClassName());
            }

            BeanInfo agentBean = beanDiscovery.getBeans().stream()
                    .filter(BeanInfo::isClassBean)
                    .filter(bean -> bean.getBeanClass().equals(DotName.createSimple(agent.getAgentClassName())))
                    .findFirst()
                    .orElseThrow(() -> new IllegalStateException(
                            "No CDI bean found for Jakarta @Agent " + agent.getAgentClassName()));

            InvokerInfo invoker = invokerFactory.createInvoker(agentBean, agent.getTriggerMethod())
                    .withInstanceLookup()
                    .build();

            var observer = observerRegistrationPhase.getContext().configure()
                    .id("jakarta-agent-trigger:" + agent.getAgentClassName() + "#" + agent.getTriggerMethodName())
                    .beanClass(DotName.createSimple(agent.getAgentClassName()))
                    .observedType(agent.getTriggerEventType())
                    .addQualifier(Default.class)
                    .notify(generation -> {
                        BlockCreator notifyMethod = generation.notifyMethod();
                        var invokerInstance = notifyMethod.new_(ConstructorDesc.of(invoker.getClassDesc()));
                        var event = notifyMethod.invokeInterface(
                                MethodDesc.of(EventContext.class, "getEvent", Object.class),
                                generation.eventContext());
                        notifyMethod.invokeStatic(
                                MethodDesc.of(AgentTriggerDispatcher.class, "dispatch", void.class, Invoker.class,
                                        Object.class),
                                invokerInstance,
                                event);
                        notifyMethod.return_();
                    });

            observerConfigurations.produce(new ObserverConfiguratorBuildItem(observer));
        }
    }
}
