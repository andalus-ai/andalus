package tech.kayys.andalus.model.catalog;

import jakarta.enterprise.inject.Instance;
import org.junit.jupiter.api.Test;
import tech.kayys.andalus.provider.ChatMessage;
import tech.kayys.andalus.provider.Provider;
import tech.kayys.andalus.provider.ProviderStreamHandle;
import tech.kayys.andalus.provider.StreamEvent;
import tech.kayys.andalus.provider.ToolSpec;
import tech.kayys.andalus.resource.Modality;
import tech.kayys.andalus.telemetry.Metrics;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class InstrumentedProviderTest {
    @SuppressWarnings("unchecked")
    private ModelOrchestrationMetrics metrics(Metrics sink) {
        Instance<Metrics> instance = mock(Instance.class);
        when(instance.isResolvable()).thenReturn(true);
        when(instance.get()).thenReturn(sink);
        return new ModelOrchestrationMetrics(instance);
    }

    @Test
    void recordsDispatchDurationAndTimeToFirstToken() {
        Metrics sink = mock(Metrics.class);
        Provider delegate = provider(CompletableFuture.completedFuture(null), false);
        InstrumentedProvider provider = new InstrumentedProvider(delegate, metrics(sink));

        provider.streamChatCancellable(List.of(), "", List.of(), 0.2, 128, ignored -> {});

        verify(sink).counter("andalus.inference.dispatches", 1L, Map.of("outcome", "success"));
        verify(sink).histogram(eq("andalus.inference.dispatch.duration"), anyDouble(),
                eq(Map.of("outcome", "success")));
        verify(sink).histogram(eq("andalus.inference.time_to_first_token"), anyDouble(), eq(Map.of()));
    }

    @Test
    void classifiesProviderTimeoutSeparately() {
        Metrics sink = mock(Metrics.class);
        CompletableFuture<Void> failed = new CompletableFuture<>();
        failed.completeExceptionally(new TimeoutException("timeout"));
        InstrumentedProvider provider = new InstrumentedProvider(provider(failed, false), metrics(sink));

        provider.streamChatCancellable(List.of(), "", List.of(), 0.2, 128, ignored -> {});

        verify(sink).counter("andalus.inference.dispatches", 1L, Map.of("outcome", "timeout"));
    }

    @Test
    void preservesProviderErrorEventsAndCancellationHandle() {
        Metrics sink = mock(Metrics.class);
        Provider delegate = provider(CompletableFuture.completedFuture(null), true);
        InstrumentedProvider provider = new InstrumentedProvider(delegate, metrics(sink));
        java.util.concurrent.atomic.AtomicBoolean received = new java.util.concurrent.atomic.AtomicBoolean();

        ProviderStreamHandle handle = provider.streamChatCancellable(
                List.of(), "", List.of(), 0.2, 128,
                event -> received.set(event instanceof StreamEvent.Error));
        org.junit.jupiter.api.Assertions.assertTrue(received.get());
        verify(sink).counter("andalus.inference.dispatches", 1L, Map.of("outcome", "failure"));
        handle.cancel();
        verify(delegate, never()).streamChat(anyList(), anyString(), anyList(), anyDouble(), anyInt(), any());
    }

    private Provider provider(CompletableFuture<Void> completion, boolean emitError) {
        return new Provider() {
            @Override public String id() { return "test-provider"; }
            @Override public Set<Modality> supportedModalities() { return Set.of(Modality.TEXT); }
            @Override public void streamChat(List<ChatMessage> messages, String systemPrompt,
                    List<ToolSpec> tools, double temperature, int maxTokens, Consumer<StreamEvent> onEvent) {}
            @Override public ProviderStreamHandle streamChatCancellable(List<ChatMessage> messages,
                    String systemPrompt, List<ToolSpec> tools, double temperature, int maxTokens,
                    Consumer<StreamEvent> onEvent) {
                onEvent.accept(emitError ? new StreamEvent.Error("provider error") : new StreamEvent.TextDelta("hello"));
                return new ProviderStreamHandle() {
                    @Override public CompletionStage<Void> completion() { return completion; }
                    @Override public boolean cancel() { return true; }
                    @Override public boolean isCancelled() { return false; }
                };
            }
        };
    }
}
