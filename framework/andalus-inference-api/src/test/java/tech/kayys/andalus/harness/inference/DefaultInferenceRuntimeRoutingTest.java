package tech.kayys.andalus.harness.inference;

import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

class DefaultInferenceRuntimeRoutingTest {

    @Test
    void requiresExplicitProviderWhenSeveralProvidersSupportTheSameModel() {
        var runtime = new DefaultInferenceRuntime(Set.of(
                provider("openai", "shared-model"),
                provider("ollama", "shared-model")));

        var result = runtime.execute(InferenceRequest.of(
                InferencePlan.direct("shared-model", Set.of()), "hello"))
                .toCompletableFuture().join();

        assertEquals(InferenceStatus.PROVIDER_UNAVAILABLE, result.status());
        assertTrue(result.metadata().get("error").toString().contains("specify an explicit provider ID"));
    }

    @Test
    void routesToExplicitProviderWhenSeveralProvidersSupportTheSameModel() {
        var runtime = new DefaultInferenceRuntime(Set.of(
                provider("openai", "shared-model"),
                provider("ollama", "shared-model")));

        var result = runtime.execute(InferenceRequest.of(
                InferencePlan.direct("shared-model", "ollama", Set.of()), "hello"))
                .toCompletableFuture().join();

        assertEquals(InferenceStatus.COMPLETED, result.status());
        assertEquals("ollama", result.providerId().orElseThrow());
    }

    @Test
    void explicitProviderMustAdvertiseTheRequestedModel() {
        var runtime = new DefaultInferenceRuntime(Set.of(provider("openai", "gpt-model")));

        var result = runtime.execute(InferenceRequest.of(
                InferencePlan.direct("other-model", "openai", Set.of()), "hello"))
                .toCompletableFuture().join();

        assertEquals(InferenceStatus.PROVIDER_UNAVAILABLE, result.status());
        assertTrue(result.metadata().get("error").toString().contains("does not support model"));
    }

    @Test
    void removedPinnedProviderDoesNotFallBackToAnotherProvider() {
        var fallbackInvocations = new java.util.concurrent.atomic.AtomicInteger();
        var providerA = provider("provider-a", "shared-model");
        InferenceProviderAdapter providerB = new InferenceProviderAdapter() {
            @Override public String providerId() { return "provider-b"; }
            @Override public boolean supports(String modelId) { return "shared-model".equals(modelId); }
            @Override public CompletableFuture<InferenceResult> execute(InferenceRequest request) {
                fallbackInvocations.incrementAndGet();
                return CompletableFuture.completedFuture(InferenceResult.completed(
                        "shared-model", "provider-b", "fallback", InferenceUsage.empty()));
            }
        };
        var runtime = new DefaultInferenceRuntime(java.util.List.of(providerA, providerB));
        var planned = InferencePlan.direct("shared-model", "provider-a", Set.of());
        assertTrue(runtime.unregisterProvider("provider-a").isPresent());
        var result = runtime.execute(InferenceRequest.of(planned, "hello"))
                .toCompletableFuture().join();
        assertEquals(InferenceStatus.PROVIDER_UNAVAILABLE, result.status());
        assertEquals(0, fallbackInvocations.get());
    }

    @Test
    void conditionalUnregisterDoesNotRemoveAReplacementAdapter() {
        var runtime = new DefaultInferenceRuntime();
        var original = provider("replaceable", "model-a");
        var replacement = provider("replaceable", "model-b");
        runtime.registerProvider(original);
        assertTrue(runtime.unregisterProvider("replaceable", replacement).isEmpty());
        assertSame(original, runtime.findProvider("replaceable").orElseThrow());

        assertSame(original, runtime.unregisterProvider("replaceable", original).orElseThrow());
        assertTrue(runtime.findProvider("replaceable").isEmpty());
    }

    @Test
    void pinnedExecutionDoesNotDependOnCatalogDiscovery() {
        var runtime = new DefaultInferenceRuntime(Set.of(provider("provider-a", "exact-model")));
        var result = runtime.execute(InferenceRequest.of(
                InferencePlan.direct("exact-model", "provider-a", Set.of()), "hello"))
                .toCompletableFuture().join();
        assertEquals(InferenceStatus.COMPLETED, result.status());
        assertEquals("provider-a", result.providerId().orElseThrow());
    }

    @Test
    void rejectsDuplicateProviderRegistration() {
        var runtime = new DefaultInferenceRuntime();
        runtime.registerProvider(provider("openai", "gpt-model"));

        assertThrows(IllegalArgumentException.class,
                () -> runtime.registerProvider(provider("openai", "other-model")));
    }


    @Test
    void normalizesSynchronousProviderInvocationFailures() {
        InferenceProviderAdapter broken = new InferenceProviderAdapter() {
            @Override
            public String providerId() {
                return "broken";
            }

            @Override
            public boolean supports(String modelId) {
                return true;
            }

            @Override
            public java.util.concurrent.CompletionStage<InferenceResult> execute(InferenceRequest request) {
                throw new IllegalStateException("transport initialization failed");
            }
        };
        var runtime = new DefaultInferenceRuntime(Set.of(broken));

        var result = runtime.execute(InferenceRequest.of(
                InferencePlan.direct("model-x", "broken", Set.of()), "hello"))
                .toCompletableFuture().join();

        assertEquals(InferenceStatus.FAILED, result.status());
        assertTrue(result.metadata().get("error").toString().contains("could not be started"));
    }

    private static InferenceProviderAdapter provider(String id, String model) {
        return new InferenceProviderAdapter() {
            @Override
            public String providerId() {
                return id;
            }

            @Override
            public boolean supports(String modelId) {
                return model.equals(modelId);
            }

            @Override
            public CompletableFuture<InferenceResult> execute(InferenceRequest request) {
                return CompletableFuture.completedFuture(InferenceResult.completed(
                        model, id, "ok", InferenceUsage.empty()));
            }
        };
    }
}
