package tech.kayys.andalus.inference.bridge;

import org.junit.jupiter.api.Test;
import tech.kayys.andalus.harness.inference.InferenceInput;
import tech.kayys.andalus.harness.inference.InferencePlan;
import tech.kayys.andalus.harness.inference.InferenceProviderAdapter;
import tech.kayys.andalus.harness.inference.InferenceRequest;
import tech.kayys.andalus.harness.inference.InferenceResult;
import tech.kayys.andalus.harness.inference.InferenceStatus;

import java.time.Duration;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class DrainableInferenceProviderAdapterTest {

    @Test
    void rejectsNewCallsAfterStopAcceptingAndDrainsExistingCalls() throws Exception {
        CompletableFuture<InferenceResult> pending = new CompletableFuture<>();
        AtomicInteger calls = new AtomicInteger();
        DrainableInferenceProviderAdapter adapter = new DrainableInferenceProviderAdapter(
                provider(request -> {
                    calls.incrementAndGet();
                    return pending;
                }));

        CompletionStage<InferenceResult> admitted = adapter.execute(request());
        assertEquals(1, adapter.inFlightCount());

        adapter.stopAccepting();

        assertFalse(adapter.isAccepting());
        assertFalse(adapter.supports("model-a"));
        assertEquals(InferenceStatus.PROVIDER_UNAVAILABLE,
                adapter.execute(request()).toCompletableFuture().join().status());
        assertEquals(1, calls.get());
        assertFalse(adapter.awaitDrained(Duration.ZERO));

        pending.complete(InferenceResult.failed(InferenceStatus.FAILED, "test completion"));
        admitted.toCompletableFuture().join();

        assertTrue(adapter.awaitDrained(Duration.ofSeconds(1)));
        assertEquals(0, adapter.inFlightCount());
    }

    @Test
    void supportsCallsThatCompleteSynchronously() throws Exception {
        DrainableInferenceProviderAdapter adapter = new DrainableInferenceProviderAdapter(
                provider(request -> CompletableFuture.completedFuture(
                        InferenceResult.failed(InferenceStatus.FAILED, "completed"))));

        adapter.execute(request()).toCompletableFuture().join();
        adapter.stopAccepting();

        assertTrue(adapter.awaitDrained(Duration.ofSeconds(1)));
        assertEquals(0, adapter.inFlightCount());
    }

    @Test
    void rejectsAwaitBeforeAdmissionHasBeenClosed() {
        DrainableInferenceProviderAdapter adapter = new DrainableInferenceProviderAdapter(
                provider(request -> CompletableFuture.completedFuture(
                        InferenceResult.failed(InferenceStatus.FAILED, "completed"))));

        assertThrows(IllegalStateException.class,
                () -> adapter.awaitDrained(Duration.ZERO));
    }

    @Test
    void releasesAdmissionWhenDelegateThrowsOrReturnsNull() {
        DrainableInferenceProviderAdapter throwing = new DrainableInferenceProviderAdapter(
                provider(request -> { throw new IllegalStateException("provider failure"); }));
        assertEquals(InferenceStatus.FAILED, throwing.execute(request()).toCompletableFuture().join().status());
        throwing.stopAccepting();
        assertTrue(assertDoesNotThrow(() -> throwing.awaitDrained(Duration.ofSeconds(1))));

        DrainableInferenceProviderAdapter nullStage = new DrainableInferenceProviderAdapter(
                provider(request -> null));
        assertEquals(InferenceStatus.FAILED, nullStage.execute(request()).toCompletableFuture().join().status());
        nullStage.stopAccepting();
        assertTrue(assertDoesNotThrow(() -> nullStage.awaitDrained(Duration.ofSeconds(1))));
    }

    private static InferenceRequest request() {
        return InferenceRequest.of(InferencePlan.direct("model-a", "provider-a", Set.of()),
                InferenceInput.of("hello"));
    }

    private static InferenceProviderAdapter provider(
            java.util.function.Function<InferenceRequest, CompletionStage<InferenceResult>> execution) {
        return new InferenceProviderAdapter() {
            @Override public String providerId() { return "provider-a"; }
            @Override public boolean supports(String modelId) { return "model-a".equals(modelId); }
            @Override public CompletionStage<InferenceResult> execute(InferenceRequest request) {
                return execution.apply(request);
            }
        };
    }
}
