package tech.kayys.andalus.harness.inference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

import static org.assertj.core.api.Assertions.assertThat;

class InferenceIntegrationTest {

    private DefaultInferenceRuntime runtime;

    @BeforeEach
    void setUp() {
        runtime = new DefaultInferenceRuntime();
    }

    @Test
    void successfulExecution_returnsCompletedResult() {
        InferenceProviderAdapter mockProvider = new InferenceProviderAdapter() {
            @Override public String providerId() { return "mock-aqli"; }
            @Override public boolean supports(String modelId) { return "llama-3-8b".equals(modelId); }
            @Override public CompletionStage<InferenceResult> execute(InferenceRequest req) {
                InferenceUsage usage = InferenceUsage.of(120, 45, 150);
                return CompletableFuture.completedFuture(
                        InferenceResult.completed("llama-3-8b", "mock-aqli", "Generated response text", usage)
                );
            }
        };
        runtime.registerProvider(mockProvider);

        InferencePlan plan = InferencePlan.direct("llama-3-8b", Set.of("text-generation"));
        InferenceRequest request = InferenceRequest.of(plan, "Hello agent world");

        InferenceResult result = runtime.execute(request).toCompletableFuture().join();

        assertThat(result.isSuccess()).isTrue();
        assertThat(result.status()).isEqualTo(InferenceStatus.COMPLETED);
        assertThat(result.output()).isEqualTo("Generated response text");
        assertThat(result.modelId()).contains("llama-3-8b");
        assertThat(result.providerId()).contains("mock-aqli");
        assertThat(result.usage().totalTokens()).isEqualTo(165);
    }

    @Test
    void unknownModel_returnsProviderUnavailable() {
        InferencePlan plan = InferencePlan.direct("unknown-model", Set.of("text-generation"));
        InferenceRequest request = InferenceRequest.of(plan, "Prompt");

        InferenceResult result = runtime.execute(request).toCompletableFuture().join();

        assertThat(result.isSuccess()).isFalse();
        assertThat(result.status()).isEqualTo(InferenceStatus.PROVIDER_UNAVAILABLE);
    }

    @Test
    void explicitProviderSelection_routesToSpecifiedProvider() {
        InferenceProviderAdapter providerA = new InferenceProviderAdapter() {
            @Override public String providerId() { return "provider-a"; }
            @Override public boolean supports(String modelId) { return true; }
            @Override public CompletionStage<InferenceResult> execute(InferenceRequest req) {
                return CompletableFuture.completedFuture(
                        InferenceResult.completed("gpt-4o", "provider-a", "From A", InferenceUsage.empty())
                );
            }
        };

        InferenceProviderAdapter providerB = new InferenceProviderAdapter() {
            @Override public String providerId() { return "provider-b"; }
            @Override public boolean supports(String modelId) { return true; }
            @Override public CompletionStage<InferenceResult> execute(InferenceRequest req) {
                return CompletableFuture.completedFuture(
                        InferenceResult.completed("gpt-4o", "provider-b", "From B", InferenceUsage.empty())
                );
            }
        };

        runtime.registerProvider(providerA);
        runtime.registerProvider(providerB);

        InferencePlan plan = InferencePlan.direct("gpt-4o", "provider-b", Set.of("text-generation"));
        InferenceRequest request = InferenceRequest.of(plan, "Prompt");

        InferenceResult result = runtime.execute(request).toCompletableFuture().join();

        assertThat(result.isSuccess()).isTrue();
        assertThat(result.providerId()).contains("provider-b");
        assertThat(result.output()).isEqualTo("From B");
    }

    @Test
    void explicitProviderPin_doesNotFallBackToAnotherProvider() {
        InferenceProviderAdapter availableProvider = new InferenceProviderAdapter() {
            @Override public String providerId() { return "provider-a"; }
            @Override public boolean supports(String modelId) { return "shared-model".equals(modelId); }
            @Override public CompletionStage<InferenceResult> execute(InferenceRequest req) {
                return CompletableFuture.completedFuture(
                        InferenceResult.completed("shared-model", "provider-a", "From A", InferenceUsage.empty())
                );
            }
        };
        runtime.registerProvider(availableProvider);

        InferencePlan plan = InferencePlan.direct("shared-model", "provider-b", Set.of());
        InferenceResult result = runtime.execute(InferenceRequest.of(plan, "Prompt"))
                .toCompletableFuture().join();

        assertThat(result.status()).isEqualTo(InferenceStatus.PROVIDER_UNAVAILABLE);
        assertThat(result.metadata().get("error").toString()).contains("provider-b");
    }

    @Test
    void unpinnedModelWithMultipleProviders_requiresExplicitProvider() {
        InferenceProviderAdapter providerA = provider("provider-a", "shared-model");
        InferenceProviderAdapter providerB = provider("provider-b", "shared-model");
        runtime.registerProvider(providerA);
        runtime.registerProvider(providerB);

        InferenceResult result = runtime.execute(InferenceRequest.of(
                InferencePlan.direct("shared-model", Set.of()), "Prompt"))
                .toCompletableFuture().join();

        assertThat(result.status()).isEqualTo(InferenceStatus.PROVIDER_UNAVAILABLE);
        assertThat(result.metadata().get("error").toString()).contains("specify an explicit provider ID");
    }

    @Test
    void removedPinnedProviderDoesNotFallBackToAnotherProvider() {
        java.util.concurrent.atomic.AtomicInteger fallbackInvocations =
                new java.util.concurrent.atomic.AtomicInteger();
        runtime.registerProvider(provider("provider-a", "shared-model"));
        runtime.registerProvider(new InferenceProviderAdapter() {
            @Override public String providerId() { return "provider-b"; }
            @Override public boolean supports(String modelId) { return "shared-model".equals(modelId); }
            @Override public CompletionStage<InferenceResult> execute(InferenceRequest req) {
                fallbackInvocations.incrementAndGet();
                return CompletableFuture.completedFuture(InferenceResult.completed(
                        "shared-model", "provider-b", "fallback", InferenceUsage.empty()));
            }
        });

        InferencePlan planned = InferencePlan.direct("shared-model", "provider-a", Set.of());
        assertThat(runtime.unregisterProvider("provider-a")).isPresent();
        InferenceResult result = runtime.execute(InferenceRequest.of(planned, "Prompt"))
                .toCompletableFuture().join();

        assertThat(result.status()).isEqualTo(InferenceStatus.PROVIDER_UNAVAILABLE);
        assertThat(fallbackInvocations).hasValue(0);
    }

    @Test
    void pinnedExecutionWorksWithoutCatalogDiscovery() {
        runtime.registerProvider(provider("provider-a", "exact-model"));
        InferenceResult result = runtime.execute(InferenceRequest.of(
                InferencePlan.direct("exact-model", "provider-a", Set.of()), "Prompt"))
                .toCompletableFuture().join();
        assertThat(result.status()).isEqualTo(InferenceStatus.COMPLETED);
        assertThat(result.providerId()).contains("provider-a");
    }

    @Test
    void duplicateProviderRegistration_isRejected() {
        runtime.registerProvider(provider("provider-a", "model-a"));

        org.assertj.core.api.Assertions.assertThatThrownBy(
                () -> runtime.registerProvider(provider("provider-a", "model-b")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("already registered");
    }

    private static InferenceProviderAdapter provider(String providerId, String modelId) {
        return new InferenceProviderAdapter() {
            @Override public String providerId() { return providerId; }
            @Override public boolean supports(String requestedModel) { return modelId.equals(requestedModel); }
            @Override public CompletionStage<InferenceResult> execute(InferenceRequest req) {
                return CompletableFuture.completedFuture(
                        InferenceResult.completed(modelId, providerId, "ok", InferenceUsage.empty()));
            }
        };
    }

    @Test
    void latencyExceeded_timesOut() {
        InferenceProviderAdapter hangingProvider = new InferenceProviderAdapter() {
            @Override public String providerId() { return "hanging"; }
            @Override public boolean supports(String modelId) { return true; }
            @Override public CompletionStage<InferenceResult> execute(InferenceRequest req) {
                // Returns an uncompleted future that will time out
                return new CompletableFuture<>();
            }
        };
        runtime.registerProvider(hangingProvider);

        InferenceConstraints tightConstraints = new InferenceConstraints(
                1000, 1000, 2000, 50, Optional.empty(), Map.of()
        );
        InferencePlan plan = new InferencePlan(
                "plan-timeout",
                "req-1",
                "slow-model",
                Optional.of("hanging"),
                Set.of(),
                tightConstraints,
                "DIRECT",
                Map.of()
        );
        InferenceRequest request = InferenceRequest.of(plan, "Prompt");

        InferenceResult result = runtime.execute(request).toCompletableFuture().join();

        assertThat(result.isSuccess()).isFalse();
        assertThat(result.status()).isEqualTo(InferenceStatus.TIMEOUT);
    }

    @Test
    void providerException_returnsFailedStatus() {
        InferenceProviderAdapter failingProvider = new InferenceProviderAdapter() {
            @Override public String providerId() { return "failing"; }
            @Override public boolean supports(String modelId) { return true; }
            @Override public CompletionStage<InferenceResult> execute(InferenceRequest req) {
                CompletableFuture<InferenceResult> f = new CompletableFuture<>();
                f.completeExceptionally(new RuntimeException("Inference backend connection refused"));
                return f;
            }
        };
        runtime.registerProvider(failingProvider);

        InferencePlan plan = InferencePlan.direct("crash-model", Set.of());
        InferenceRequest request = InferenceRequest.of(plan, "Prompt");

        InferenceResult result = runtime.execute(request).toCompletableFuture().join();

        assertThat(result.isSuccess()).isFalse();
        assertThat(result.status()).isEqualTo(InferenceStatus.FAILED);
        assertThat(result.metadata().get("error").toString()).contains("Inference backend connection refused");
    }

    @Test
    void invalidRequest_returnsRequestInvalid() {
        InferenceResult result = runtime.execute(null).toCompletableFuture().join();
        assertThat(result.status()).isEqualTo(InferenceStatus.REQUEST_INVALID);
    }
}
