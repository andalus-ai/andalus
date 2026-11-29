package tech.kayys.andalus.model.catalog;

import jakarta.enterprise.context.ApplicationScoped;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import tech.kayys.andalus.inference.catalog.ModelDescriptor;
import tech.kayys.andalus.inference.catalog.ModelDescriptorBatch;
import tech.kayys.andalus.inference.catalog.ModelDescriptorSource;
import tech.kayys.andalus.inference.catalog.ModelMetadataProvenance;
import tech.kayys.andalus.inference.catalog.ModelMetadataSource;

/** Test-only CDI source used to exercise catalog refresh and planner composition. */
@ApplicationScoped
public class CatalogIntegrationDescriptorSource implements ModelDescriptorSource {
    private final AtomicReference<List<ModelDescriptor>> descriptors = new AtomicReference<>(List.of());
    private final AtomicBoolean unavailable = new AtomicBoolean();
    private final java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();

    @Override
    public String sourceId() {
        return "runtime-integration-source";
    }

    @Override
    public CompletionStage<ModelDescriptorBatch> describeModels() {
        calls.incrementAndGet();
        if (unavailable.get()) {
            return CompletableFuture.failedFuture(new IllegalStateException("test source unavailable"));
        }
        return CompletableFuture.completedFuture(
                new ModelDescriptorBatch(sourceId(), Instant.now(), descriptors.get()));
    }

    void publish(ModelDescriptor... values) {
        descriptors.set(List.of(values));
        unavailable.set(false);
    }

    void fail() {
        unavailable.set(true);
    }

    int calls() {
        return calls.get();
    }

    static ModelDescriptor descriptor(String providerId, String modelId) {
        Instant now = Instant.now();
        return new ModelDescriptor(
                providerId, modelId, Optional.empty(), Optional.empty(),
                Set.of("text-generation"), Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty(),
                new ModelMetadataProvenance(
                        ModelMetadataSource.OPERATOR, now, Optional.empty(), Optional.of("integration-test")));
    }
}
