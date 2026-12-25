package tech.kayys.andalus.harness.inference;

import org.junit.jupiter.api.Test;
import tech.kayys.andalus.harness.inference.health.*;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class ProviderHealthRuntimeTest {

    @Test
    void freshHealthyObservationAllowsPinnedDispatch() {
        var runtime = runtime(ProviderHealthState.HEALTHY, Instant.now().minusSeconds(1),
                Instant.now().plusSeconds(30), ProviderHealthPolicy.REQUIRE_HEALTHY, new AtomicInteger());

        var result = runtime.execute(request()).toCompletableFuture().join();

        assertThat(result.status()).isEqualTo(InferenceStatus.COMPLETED);
    }

    @Test
    void unavailableProviderIsRejectedBeforeInvocation() {
        var invocations = new AtomicInteger();
        var runtime = runtime(ProviderHealthState.UNAVAILABLE, Instant.now().minusSeconds(1),
                Instant.now().plusSeconds(30), ProviderHealthPolicy.REQUIRE_KNOWN, invocations);

        var result = runtime.execute(request()).toCompletableFuture().join();

        assertThat(result.status()).isEqualTo(InferenceStatus.PROVIDER_UNAVAILABLE);
        assertThat(invocations).hasValue(0);
    }

    @Test
    void expiredObservationBecomesUnknownAndFailsClosed() {
        var invocations = new AtomicInteger();
        var runtime = runtime(ProviderHealthState.HEALTHY, Instant.now().minusSeconds(30),
                Instant.now().minusSeconds(1), ProviderHealthPolicy.REQUIRE_HEALTHY, invocations);

        var result = runtime.execute(request()).toCompletableFuture().join();

        assertThat(result.status()).isEqualTo(InferenceStatus.PROVIDER_UNAVAILABLE);
        assertThat(result.metadata().get("error").toString()).contains("UNKNOWN");
        assertThat(invocations).hasValue(0);
    }

    @Test
    void degradedProviderIsAllowedOnlyByRequireKnownPolicy() {
        var knownPolicy = runtime(ProviderHealthState.DEGRADED, Instant.now().minusSeconds(1),
                Instant.now().plusSeconds(30), ProviderHealthPolicy.REQUIRE_KNOWN, new AtomicInteger());
        var strictPolicy = runtime(ProviderHealthState.DEGRADED, Instant.now().minusSeconds(1),
                Instant.now().plusSeconds(30), ProviderHealthPolicy.REQUIRE_HEALTHY, new AtomicInteger());

        assertThat(knownPolicy.execute(request()).toCompletableFuture().join().status())
                .isEqualTo(InferenceStatus.COMPLETED);
        assertThat(strictPolicy.execute(request()).toCompletableFuture().join().status())
                .isEqualTo(InferenceStatus.PROVIDER_UNAVAILABLE);
    }

    @Test
    void missingObservationIsUnknownUnderEnforcingPolicy() {
        var runtime = new DefaultInferenceRuntime(
                List.of(provider(new AtomicInteger())),
                ProviderHealthSnapshot::empty,
                ProviderHealthPolicy.REQUIRE_KNOWN);

        assertThat(runtime.execute(request()).toCompletableFuture().join().status())
                .isEqualTo(InferenceStatus.PROVIDER_UNAVAILABLE);
    }

    private static DefaultInferenceRuntime runtime(
            ProviderHealthState state, Instant observedAt, Instant validUntil,
            ProviderHealthPolicy policy, AtomicInteger invocations) {
        var observation = new ProviderHealthObservation(
                "provider-a", state, observedAt, validUntil, Optional.empty());
        var snapshot = new ProviderHealthSnapshot(Map.of("provider-a", observation));
        return new DefaultInferenceRuntime(List.of(provider(invocations)), () -> snapshot, policy);
    }

    private static InferenceRequest request() {
        return InferenceRequest.of(
                InferencePlan.direct("model-a", "provider-a", Set.of()), "hello");
    }

    private static InferenceProviderAdapter provider(AtomicInteger invocations) {
        return new InferenceProviderAdapter() {
            @Override public String providerId() { return "provider-a"; }
            @Override public boolean supports(String modelId) { return "model-a".equals(modelId); }
            @Override public CompletableFuture<InferenceResult> execute(InferenceRequest request) {
                invocations.incrementAndGet();
                return CompletableFuture.completedFuture(
                        InferenceResult.completed("model-a", "provider-a", "ok", InferenceUsage.empty()));
            }
        };
    }
}
