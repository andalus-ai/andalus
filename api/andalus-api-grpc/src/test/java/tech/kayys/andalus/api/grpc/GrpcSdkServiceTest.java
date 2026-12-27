package tech.kayys.andalus.api.grpc;

import org.junit.jupiter.api.Test;
import tech.kayys.andalus.inference.catalog.ModelCatalogSnapshot;
import tech.kayys.andalus.inference.catalog.ModelDescriptor;
import tech.kayys.andalus.inference.catalog.ModelMetadataProvenance;
import tech.kayys.andalus.inference.catalog.ModelMetadataSource;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import io.grpc.stub.StreamObserver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GrpcSdkServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-17T00:00:00Z");

    @Test
    void serviceReadsThroughPortableCatalogReaderContract() {
        ModelCatalogSnapshot snapshot = ModelCatalogSnapshot.of(0, NOW, List.of());
        GrpcSdkService service = new GrpcSdkService(() -> snapshot);
        AtomicReference<ModelList> response = new AtomicReference<>();

        service.listModels(ListModelsRequest.getDefaultInstance(), new StreamObserver<>() {
            @Override public void onNext(ModelList value) { response.set(value); }
            @Override public void onError(Throwable failure) { throw new AssertionError(failure); }
            @Override public void onCompleted() { }
        });

        assertTrue(response.get().getModelsList().isEmpty());
    }

    @Test
    void emptyCatalogProducesEmptyProviderAndModelListsWithoutExternalRuntime() {
        ModelCatalogSnapshot snapshot = ModelCatalogSnapshot.of(0, NOW, List.of());

        assertTrue(GrpcSdkService.providersFrom(snapshot).getProvidersList().isEmpty());
        assertTrue(GrpcSdkService.modelsFrom(snapshot).getModelsList().isEmpty());
    }

    @Test
    void providerAndModelListingsAreDerivedFromPublishedCatalog() {
        ModelDescriptor model = new ModelDescriptor(
                "provider-z",
                "model/alpha",
                Optional.of("Alpha"),
                Optional.of("revision-2"),
                Set.of("text-generation", "tool-calling"),
                Optional.empty(),
                Optional.empty(),
                Optional.of(true),
                Optional.empty(),
                new ModelMetadataProvenance(
                        ModelMetadataSource.VERIFIED_REGISTRY,
                        NOW,
                        Optional.empty(),
                        Optional.empty()));
        ModelCatalogSnapshot snapshot = ModelCatalogSnapshot.of(4, NOW, List.of(model));

        ProviderList providers = GrpcSdkService.providersFrom(snapshot);
        ModelList models = GrpcSdkService.modelsFrom(snapshot);

        assertEquals(1, providers.getProvidersCount());
        assertEquals("provider-z", providers.getProviders(0).getId());
        assertEquals(List.of("text-generation", "tool-calling"),
                providers.getProviders(0).getCapabilitiesList());
        assertEquals(1, models.getModelsCount());
        assertEquals("model/alpha", models.getModels(0).getId());
        assertEquals("Alpha", models.getModels(0).getName());
        assertEquals("provider-z", models.getModels(0).getProviderId());
        assertTrue(models.getModels(0).getDescription().contains("revision-2"));
    }
}
