package tech.kayys.andalus.model.catalog;

import org.junit.jupiter.api.Test;
import tech.kayys.andalus.harness.inference.planning.DefaultInferencePlanner;
import tech.kayys.andalus.harness.inference.planning.InferenceCandidate;
import tech.kayys.andalus.inference.catalog.ModelDescriptor;
import tech.kayys.andalus.inference.catalog.ModelDescriptorBatch;
import tech.kayys.andalus.inference.catalog.ModelDescriptorSource;
import tech.kayys.andalus.inference.catalog.ModelMetadataProvenance;
import tech.kayys.andalus.inference.catalog.ModelMetadataSource;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class ModelCatalogPlanningBridgeTest {

    private static final Instant NOW = Instant.parse("2026-11-29T00:00:00Z");

    @Test
    void refreshesAndAtomicallyReplacesPlannerPopulation() {
        AtomicReference<ModelDescriptorBatch> response = new AtomicReference<>(
                batch(descriptor("provider-a", "model-a")));
        ModelDescriptorSource source = new ModelDescriptorSource() {
            @Override
            public String sourceId() { return "test-source"; }

            @Override
            public CompletableFuture<ModelDescriptorBatch> describeModels() {
                return CompletableFuture.completedFuture(response.get());
            }
        };
        ModelCatalogManager manager = new ModelCatalogManager(
                List.of(source), Duration.ofSeconds(1), Clock.fixed(NOW, java.time.ZoneOffset.UTC));
        ModelCatalogPlanningBridge bridge = new ModelCatalogPlanningBridge(manager);
        DefaultInferencePlanner planner = new DefaultInferencePlanner();

        bridge.refreshAndSynchronize(planner).toCompletableFuture().join();
        assertEquals(List.of(InferenceCandidate.candidateIdFor("provider-a", "model-a")),
                planner.candidates().stream().map(candidate -> candidate.candidateId()).toList());

        response.set(batch(descriptor("provider-b", "model-b")));
        bridge.refreshAndSynchronize(planner).toCompletableFuture().join();

        assertEquals(List.of(InferenceCandidate.candidateIdFor("provider-b", "model-b")),
                planner.candidates().stream().map(candidate -> candidate.candidateId()).toList());
    }

    @Test
    void synchronizesExistingLastKnownGoodSnapshotWhenRefreshFails() {
        AtomicReference<Boolean> fail = new AtomicReference<>(false);
        ModelDescriptorSource source = new ModelDescriptorSource() {
            @Override
            public String sourceId() { return "test-source"; }

            @Override
            public CompletableFuture<ModelDescriptorBatch> describeModels() {
                if (fail.get()) {
                    return CompletableFuture.failedFuture(new IllegalStateException("discovery unavailable"));
                }
                return CompletableFuture.completedFuture(batch(descriptor("provider-a", "model-a")));
            }
        };
        ModelCatalogManager manager = new ModelCatalogManager(
                List.of(source), Duration.ofSeconds(1), Clock.fixed(NOW, java.time.ZoneOffset.UTC));
        ModelCatalogPlanningBridge bridge = new ModelCatalogPlanningBridge(manager);
        DefaultInferencePlanner planner = new DefaultInferencePlanner();

        bridge.refreshAndSynchronize(planner).toCompletableFuture().join();
        fail.set(true);
        var report = bridge.refreshAndSynchronize(planner).toCompletableFuture().join();

        assertFalse(report.published());
        assertEquals(List.of(InferenceCandidate.candidateIdFor("provider-a", "model-a")),
                planner.candidates().stream().map(candidate -> candidate.candidateId()).toList());
        assertTrue(report.sources().get("test-source").hasLastKnownGood());
    }

    @Test
    void initialSynchronizationPublishesEmptyCatalogAsEmptyCandidates() {
        ModelCatalogManager manager = new ModelCatalogManager(
                List.of(), Duration.ofSeconds(1), Clock.fixed(NOW, java.time.ZoneOffset.UTC));
        ModelCatalogPlanningBridge bridge = new ModelCatalogPlanningBridge(manager);
        DefaultInferencePlanner planner = new DefaultInferencePlanner();
        planner.registerCandidate(tech.kayys.andalus.harness.inference.planning.InferenceCandidate
                .local("stale-model", "old-provider", Set.of("text")));

        bridge.synchronize(planner);

        assertTrue(planner.candidates().isEmpty());
    }

    private static ModelDescriptorBatch batch(ModelDescriptor descriptor) {
        return new ModelDescriptorBatch("test-source", NOW, List.of(descriptor));
    }

    private static ModelDescriptor descriptor(String providerId, String modelId) {
        return new ModelDescriptor(providerId, modelId, Optional.empty(), Optional.empty(),
                Set.of("text-generation"), Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty(),
                new ModelMetadataProvenance(ModelMetadataSource.OPERATOR, NOW,
                        Optional.empty(), Optional.of("test")));
    }
}
