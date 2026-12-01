package tech.kayys.andalus.model.catalog;

import tech.kayys.andalus.provider.ChatMessage;
import tech.kayys.andalus.provider.Provider;
import tech.kayys.andalus.provider.ProviderStreamHandle;
import tech.kayys.andalus.provider.StreamEvent;
import tech.kayys.andalus.provider.ToolSpec;
import tech.kayys.andalus.resource.Modality;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/** Measures provider invocation latency and time-to-first-visible-token. */
public final class InstrumentedProvider implements Provider {
    private final Provider delegate;
    private final ModelOrchestrationMetrics metrics;

    public InstrumentedProvider(Provider delegate, ModelOrchestrationMetrics metrics) {
        this.delegate = java.util.Objects.requireNonNull(delegate, "delegate is required");
        this.metrics = metrics;
    }

    @Override public String id() { return delegate.id(); }
    @Override public Set<Modality> supportedModalities() { return delegate.supportedModalities(); }

    @Override
    public void streamChat(List<ChatMessage> messages, String systemPrompt, List<ToolSpec> tools,
                           double temperature, int maxTokens, Consumer<StreamEvent> onEvent)
            throws IOException, InterruptedException {
        long started = System.nanoTime();
        AtomicLong firstTokenAt = new AtomicLong(-1L);
        AtomicBoolean providerError = new AtomicBoolean(false);
        try {
            delegate.streamChat(messages, systemPrompt, tools, temperature, maxTokens, event -> {
                observe(event, firstTokenAt, providerError);
                onEvent.accept(event);
            });
            record(firstTokenAt, providerError.get(), started, null);
        } catch (IOException | InterruptedException | RuntimeException failure) {
            record(firstTokenAt, true, started, failure);
            throw failure;
        }
    }

    @Override
    public ProviderStreamHandle streamChatCancellable(
            List<ChatMessage> messages, String systemPrompt, List<ToolSpec> tools,
            double temperature, int maxTokens, Consumer<StreamEvent> onEvent) {
        return streamChatCancellable(null, messages, systemPrompt, tools, temperature, maxTokens, onEvent);
    }

    @Override
    public ProviderStreamHandle streamChatCancellable(
            tech.kayys.andalus.provider.ProviderInvocationContext invocation,
            List<ChatMessage> messages, String systemPrompt, List<ToolSpec> tools,
            double temperature, int maxTokens, Consumer<StreamEvent> onEvent) {
        return streamChatCancellable(java.util.Objects.requireNonNull(invocation, "invocation is required"),
                messages, systemPrompt, tools, temperature, maxTokens, onEvent);
    }

    private ProviderStreamHandle streamChatCancellable(
            tech.kayys.andalus.provider.ProviderInvocationContext invocation,
            List<ChatMessage> messages, String systemPrompt, List<ToolSpec> tools,
            double temperature, int maxTokens, Consumer<StreamEvent> onEvent) {
        long started = System.nanoTime();
        AtomicLong firstTokenAt = new AtomicLong(-1L);
        AtomicBoolean providerError = new AtomicBoolean(false);
        final ProviderStreamHandle handle;
        try {
            Consumer<StreamEvent> measuredEvents = event -> {
                observe(event, firstTokenAt, providerError);
                onEvent.accept(event);
            };
            handle = invocation == null
                    ? delegate.streamChatCancellable(messages, systemPrompt, tools, temperature, maxTokens, measuredEvents)
                    : delegate.streamChatCancellable(invocation, messages, systemPrompt, tools, temperature, maxTokens, measuredEvents);
            /*
             * Keep the invocation-aware overload all the way to the selected
             * provider; otherwise this metrics decorator would erase identity.
             */
            /* legacy and invocation-aware paths share the same event wrapper */
            /*
                        observe(event, firstTokenAt, providerError);
                        onEvent.accept(event);
        } catch (RuntimeException failure) {
            record(firstTokenAt, true, started, failure);
            throw failure;
        }
        if (handle == null) {
            record(firstTokenAt, true, started, null);
            throw new IllegalStateException("Provider returned a null stream handle.");
        }
        CompletionStage<Void> completion = handle.completion();
        if (completion == null) {
            record(firstTokenAt, true, started, null);
            throw new IllegalStateException("Provider returned a stream handle with null completion.");
        }
        completion.whenComplete((ignored, failure) ->
                record(firstTokenAt, providerError.get() || failure != null, started, failure));
        return new ProviderStreamHandle() {
            @Override public CompletionStage<Void> completion() { return completion; }
            @Override public boolean cancel() { return handle.cancel(); }
            @Override public boolean isCancelled() { return handle.isCancelled(); }
        };
    }

    private void observe(StreamEvent event, AtomicLong firstTokenAt, AtomicBoolean providerError) {
        if (event instanceof StreamEvent.TextDelta delta && delta.text() != null && !delta.text().isEmpty()) {
            firstTokenAt.compareAndSet(-1L, System.nanoTime());
        } else if (event instanceof StreamEvent.Error) {
            providerError.set(true);
        }
    }

    private void record(AtomicLong firstTokenAt, boolean failed, long started, Throwable failure) {
        if (metrics == null) return;
        long elapsed = Math.max(0L, System.nanoTime() - started);
        Throwable cause = failure;
        while (cause instanceof CompletionException || cause instanceof java.util.concurrent.ExecutionException) {
            if (cause.getCause() == null) break;
            cause = cause.getCause();
        }
        ModelOrchestrationMetrics.DispatchOutcome outcome =
                cause instanceof java.util.concurrent.CancellationException
                        ? ModelOrchestrationMetrics.DispatchOutcome.CANCELLED
                        : cause instanceof java.util.concurrent.TimeoutException
                        ? ModelOrchestrationMetrics.DispatchOutcome.TIMEOUT
                        : failed
                        ? ModelOrchestrationMetrics.DispatchOutcome.FAILURE
                        : ModelOrchestrationMetrics.DispatchOutcome.SUCCESS;
        metrics.dispatch(outcome, Duration.ofNanos(elapsed));
        long first = firstTokenAt.get();
        if (first >= started) {
            metrics.timeToFirstToken(Duration.ofNanos(Math.max(0L, first - started)));
        }
    }
}
