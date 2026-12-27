package tech.kayys.andalus.model.catalog;

import static org.junit.jupiter.api.Assertions.*;

import io.quarkus.test.component.QuarkusComponentTest;
import jakarta.inject.Inject;
import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import tech.kayys.andalus.agent.AgentContext;
import tech.kayys.andalus.agent.AgentRequest;
import tech.kayys.andalus.core.AgentDefinition;
import tech.kayys.andalus.extension.Id;
import tech.kayys.andalus.extension.Metadata;
import tech.kayys.andalus.extension.Reference;
import tech.kayys.andalus.harness.inference.InferenceRequirement;
import tech.kayys.andalus.harness.inference.planning.DefaultInferencePlanner;
import tech.kayys.andalus.harness.inference.planning.InferencePlanningStatus;
import tech.kayys.andalus.provider.ChatMessage;
import tech.kayys.andalus.provider.DefaultModelRouter;
import tech.kayys.andalus.provider.Provider;
import tech.kayys.andalus.provider.routing.RoutingStrategy;
import tech.kayys.andalus.provider.StreamEvent;
import tech.kayys.andalus.provider.ToolSpec;
import tech.kayys.andalus.resource.Modality;
import tech.kayys.andalus.resource.ResourceType;
import tech.kayys.andalus.execution.DefaultAgentExecution;
import tech.kayys.andalus.execution.ExecutionBudget;

@QuarkusComponentTest(
        value = {
                ModelCatalogManager.class,
                ModelCatalogPlanningBridge.class,
                InferencePlannerProducer.class,
                ProviderHealthManager.class,
                CatalogIntegrationDescriptorSource.class,
                CatalogIntegrationObservationSink.class,
                tech.kayys.andalus.execution.event.observability.ObservabilityPublisherProducer.class
        },
        addNestedClassesAsComponents = false)
class ModelCatalogPlanningRuntimeIntegrationTest {
    @Inject ModelCatalogManager catalogManager;
    @Inject ModelCatalogPlanningBridge planningBridge;
    @Inject DefaultInferencePlanner planner;
    @Inject CatalogIntegrationDescriptorSource source;

    @Test
    void cdiRefreshesPlansRemovesStaleCandidatesRetainsLastGoodAndEmitsObservations() throws Exception {
        CatalogIntegrationObservationSink.reset();
        source.publish(
                CatalogIntegrationDescriptorSource.descriptor("provider-a", "model-a"),
                CatalogIntegrationDescriptorSource.descriptor("provider-b", "model-b"));

        var first = planningBridge.refreshAndSynchronize().toCompletableFuture().join();
        assertTrue(first.published());
        assertEquals(2, catalogManager.snapshot().modelCount());
        assertEquals(2, planner.candidates().size());

        var selected = planner.plan(InferenceRequirement.forGeneration("model-b"))
                .toCompletableFuture().join();
        assertTrue(selected.isSuccess());
        assertEquals("model-b", selected.plan().orElseThrow().modelId());
        assertEquals(java.util.Optional.of("provider-b"), selected.plan().orElseThrow().providerId());

        source.publish(CatalogIntegrationDescriptorSource.descriptor("provider-a", "model-a"));
        var providerDisappeared = planningBridge.refreshAndSynchronize().toCompletableFuture().join();
        assertTrue(providerDisappeared.published());
        assertEquals(1, planner.candidates().size());
        assertEquals(InferencePlanningStatus.MODEL_UNAVAILABLE,
                planner.plan(InferenceRequirement.forGeneration("model-b")).toCompletableFuture().join().status());

        source.fail();
        var failedRefresh = planningBridge.refreshAndSynchronize().toCompletableFuture().join();
        assertFalse(failedRefresh.published());
        assertTrue(failedRefresh.sources().get("runtime-integration-source").hasLastKnownGood());
        assertEquals(List.of("model-a"),
                planner.candidates().stream().map(candidate -> candidate.modelId()).toList());

        source.publish();
        var emptied = planningBridge.refreshAndSynchronize().toCompletableFuture().join();
        assertTrue(emptied.published());
        assertEquals(0, catalogManager.snapshot().modelCount());
        assertTrue(planner.candidates().isEmpty());

        assertTrue(CatalogIntegrationObservationSink.await(5, TimeUnit.SECONDS));
        var observations = CatalogIntegrationObservationSink.events();
        assertEquals(4, observations.size());
        var failedObservation = observations.stream()
                .filter(event -> Boolean.FALSE.equals(event.attributes().get("published")))
                .findFirst().orElseThrow();
        assertEquals("MODEL_CATALOG_REFRESH", failedObservation.type());
        assertEquals(1L, failedObservation.attributes().get("failedSourceCount"));
        assertEquals(1L, failedObservation.attributes().get("lastKnownGoodSourceCount"));
        assertFalse(failedObservation.attributes().containsKey("exceptionMessage"));

        var observation = observations.stream()
                .filter(event -> Long.valueOf(3L).equals(event.attributes().get("generation")))
                .findFirst().orElseThrow();
        assertEquals("MODEL_CATALOG_REFRESH", observation.type());
        assertEquals(1, observation.attributes().get("sourceCount"));
        assertTrue(observation.attributes().containsKey("durationMillis"));

        // Explicitly pinned execution remains available with an empty catalog and does not
        // trigger a descriptor-source refresh.
        int callsBeforePinnedExecution = source.calls();
        assertEquals(0, catalogManager.snapshot().modelCount());
        AgentRequest request = AgentRequest.builder().content("Hello from a pinned model").build();
        AgentContext context = AgentContext.builder().request(request).build();
        AgentDefinition definition = AgentDefinition.builder()
                .metadata(Metadata.builder().name("PinnedAgent").build())
                .model(Reference.of(Id.random(), ResourceType.fromString("model"), "anthropic"))
                .build();
        Provider pinnedProvider = new PinnedProvider("anthropic");
        DefaultAgentExecution execution = new DefaultAgentExecution(
                "pinned-without-discovery",
                definition,
                context,
                ExecutionBudget.balanced(),
                null,
                null,
                List.of(pinnedProvider),
                new DefaultModelRouter(RoutingStrategy.DIRECT),
                null,
                null,
                null,
                null,
                null);
        var response = execution.execute().toCompletableFuture().join();
        assertTrue(response.success());
        assertEquals(callsBeforePinnedExecution, source.calls());
        assertEquals(0, catalogManager.snapshot().modelCount());
    }

    private static final class PinnedProvider implements Provider {
        private final String id;

        private PinnedProvider(String id) {
            this.id = id;
        }

        @Override public String id() { return id; }

        @Override
        public void streamChat(
                List<ChatMessage> messages,
                String systemPrompt,
                List<ToolSpec> tools,
                double temperature,
                int maxTokens,
                Consumer<StreamEvent> onEvent) throws IOException, InterruptedException {
            onEvent.accept(new StreamEvent.TextDelta("Pinned execution completed"));
            onEvent.accept(new StreamEvent.MessageStop("end_turn"));
        }

        @Override public Set<Modality> supportedModalities() { return Set.of(Modality.TEXT); }
    }
}
