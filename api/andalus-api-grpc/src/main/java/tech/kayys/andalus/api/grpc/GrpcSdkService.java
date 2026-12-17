package tech.kayys.andalus.api.grpc;

import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import jakarta.inject.Inject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tech.kayys.andalus.inference.catalog.ModelCatalogSnapshot;
import tech.kayys.andalus.inference.catalog.ModelDescriptor;
import tech.kayys.andalus.inference.catalog.ModelCatalogReader;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * gRPC facade over the deployment model metadata catalog.
 *
 * <p>This API reports providers represented by the published model catalog;
 * it is not an inventory of installed provider plugins. Provider installation
 * and runtime readiness belong to their respective runtime registries.</p>
 */
public class GrpcSdkService extends SdkServiceGrpc.SdkServiceImplBase {
    private static final Logger log = LoggerFactory.getLogger(GrpcSdkService.class);

    private final ModelCatalogReader modelCatalog;

    @Inject
    public GrpcSdkService(ModelCatalogReader modelCatalog) {
        this.modelCatalog = modelCatalog;
    }

    @Override
    public void listProviders(Empty req, StreamObserver<ProviderList> resp) {
        try {
            resp.onNext(providersFrom(modelCatalog.snapshot()));
            resp.onCompleted();
        } catch (RuntimeException e) {
            log.error("listProviders failed", e);
            resp.onError(Status.INTERNAL.withDescription("Unable to read provider metadata")
                    .withCause(e).asRuntimeException());
        }
    }

    @Override
    public void listModels(ListModelsRequest req, StreamObserver<ModelList> resp) {
        try {
            resp.onNext(modelsFrom(modelCatalog.snapshot()));
            resp.onCompleted();
        } catch (RuntimeException e) {
            log.error("listModels failed", e);
            resp.onError(Status.INTERNAL.withDescription("Unable to read model metadata")
                    .withCause(e).asRuntimeException());
        }
    }

    static ProviderList providersFrom(ModelCatalogSnapshot snapshot) {
        Map<String, TreeSet<String>> capabilitiesByProvider = new LinkedHashMap<>();
        for (ModelDescriptor model : snapshot.models()) {
            capabilitiesByProvider.computeIfAbsent(model.providerId(), ignored -> new TreeSet<>())
                    .addAll(model.capabilities());
        }

        ProviderList.Builder result = ProviderList.newBuilder();
        capabilitiesByProvider.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .forEach(entry -> result.addProviders(ProviderInfo.newBuilder()
                        .setId(entry.getKey())
                        .setName(entry.getKey())
                        .setDescription("Provider represented in the deployment model catalog")
                        .addAllCapabilities(entry.getValue())
                        .build()));
        return result.build();
    }

    static ModelList modelsFrom(ModelCatalogSnapshot snapshot) {
        ModelList.Builder result = ModelList.newBuilder();
        snapshot.models().stream()
                .sorted(Comparator.comparing(ModelDescriptor::providerId)
                        .thenComparing(ModelDescriptor::modelId))
                .forEach(model -> {
                    String description = model.capabilities().stream().sorted()
                            .collect(Collectors.joining(", "));
                    if (model.revision().isPresent()) {
                        description = description.isBlank()
                                ? "revision: " + model.revision().get()
                                : description + " | revision: " + model.revision().get();
                    }
                    result.addModels(ModelInfo.newBuilder()
                            .setId(model.modelId())
                            .setName(model.displayName().orElse(model.modelId()))
                            .setProviderId(model.providerId())
                            .setDescription(description)
                            .build());
                });
        return result.build();
    }

    @Override
    public void createSdk(CreateSdkRequest req, StreamObserver<CreateSdkResponse> resp) {
        String provider = req.getProviderId();
        if (provider == null || provider.isBlank()) {
            resp.onError(Status.INVALID_ARGUMENT
                    .withDescription("provider_id is required; no provider is assumed by default")
                    .asRuntimeException());
            return;
        }

        // SDK provisioning is not implemented by this catalog facade. Keep the
        // response explicit rather than reporting a fabricated local SDK.
        resp.onNext(CreateSdkResponse.newBuilder()
                .setStatus(OperationResponse.newBuilder()
                        .setOk(false)
                        .setMessage("SDK provisioning is not available through the catalog service")
                        .build())
                .build());
        resp.onCompleted();
    }

    @Override
    public void sdkStream(SdkStreamRequest req, StreamObserver<CodeChunk> resp) {
        resp.onError(Status.UNIMPLEMENTED
                .withDescription("SDK streaming is not implemented by the catalog service")
                .asRuntimeException());
    }
}
