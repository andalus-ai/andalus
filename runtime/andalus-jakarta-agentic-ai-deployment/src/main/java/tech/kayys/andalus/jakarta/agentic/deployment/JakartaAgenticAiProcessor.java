package tech.kayys.andalus.jakarta.agentic.deployment;

import jakarta.ai.agent.WorkflowScoped;

import io.quarkus.arc.deployment.ContextRegistrationPhaseBuildItem;
import io.quarkus.arc.deployment.ContextRegistrationPhaseBuildItem.ContextConfiguratorBuildItem;
import io.quarkus.arc.deployment.CustomScopeBuildItem;
import org.jboss.jandex.DotName;
import io.quarkus.deployment.annotations.BuildStep;
import io.quarkus.deployment.builditem.IndexDependencyBuildItem;
import io.quarkus.deployment.builditem.FeatureBuildItem;
import io.quarkus.deployment.builditem.CombinedIndexBuildItem;
import io.quarkus.deployment.annotations.BuildProducer;

import tech.kayys.andalus.jakarta.agentic.context.WorkflowContext;

/**
 * Registers the Jakarta Agentic AI normal scope with Quarkus ArC.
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
                    agent.triggerEventTypeName()));
        }
    }
}
