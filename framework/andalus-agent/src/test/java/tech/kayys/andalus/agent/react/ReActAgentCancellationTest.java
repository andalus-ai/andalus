package tech.kayys.andalus.agent.react;

import org.junit.jupiter.api.Test;
import tech.kayys.andalus.agent.AndalusAgentListener;
import tech.kayys.andalus.agent.PermissionDecision;
import tech.kayys.andalus.provider.Provider;
import tech.kayys.andalus.provider.ProviderInvocationContext;
import tech.kayys.andalus.provider.ProviderStreamHandle;
import tech.kayys.andalus.provider.ChatMessage;
import tech.kayys.andalus.provider.StreamEvent;
import tech.kayys.andalus.provider.ToolSpec;
import tech.kayys.andalus.tool.CancellationToken;
import tech.kayys.andalus.tool.ToolResult;

import java.util.List;
import java.time.Instant;
import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReActAgentCancellationTest {

    @Test
    void successfulProviderCallReportsStartedThenCompleted() {
        List<String> outcomes = new java.util.concurrent.CopyOnWriteArrayList<>();
        ReActAgent agent = new ReActAgent();
        agent.setProvider(provider(events -> events.accept(new StreamEvent.MessageStop("end_turn"))));
        agent.setProviderInvocationLifecycleObserver(observer(outcomes, new AtomicReference<>()));

        agent.send("hello", listener(new AtomicInteger(), new AtomicInteger(), new AtomicInteger()));

        assertEquals(List.of("STARTED", "COMPLETED"), outcomes);
    }

    @Test
    void synchronousProviderDispatchFailureReportsFailed() {
        List<String> outcomes = new java.util.concurrent.CopyOnWriteArrayList<>();
        AtomicReference<String> failureType = new AtomicReference<>();
        Provider provider = new Provider() {
            @Override public String id() { return "test"; }
            @Override public void streamChat(List<ChatMessage> messages, String prompt, List<ToolSpec> tools,
                    double temperature, int maxTokens, java.util.function.Consumer<StreamEvent> events) {}
            @Override public ProviderStreamHandle streamChatCancellable(ProviderInvocationContext invocation,
                    List<ChatMessage> messages, String prompt, List<ToolSpec> tools, double temperature,
                    int maxTokens, java.util.function.Consumer<StreamEvent> events) {
                throw new IllegalStateException("dispatch failed");
            }
        };
        ReActAgent agent = new ReActAgent();
        agent.setProvider(provider);
        agent.setProviderInvocationLifecycleObserver(observer(outcomes, failureType));

        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> agent.send("hello", listener(new AtomicInteger(), new AtomicInteger(), new AtomicInteger())));

        assertEquals(List.of("STARTED", "FAILED"), outcomes);
        assertEquals(IllegalStateException.class.getName(), failureType.get());
    }

    @Test
    void exceptionalProviderStreamReportsFailed() {
        List<String> outcomes = new java.util.concurrent.CopyOnWriteArrayList<>();
        AtomicReference<String> failureType = new AtomicReference<>();
        ReActAgent agent = new ReActAgent();
        agent.setProvider(provider(events -> { throw new IllegalStateException("provider worker failed"); }));
        agent.setProviderInvocationLifecycleObserver(observer(outcomes, failureType));

        agent.send("hello", listener(new AtomicInteger(), new AtomicInteger(), new AtomicInteger()));

        assertEquals(List.of("STARTED", "FAILED"), outcomes);
        assertEquals(IOException.class.getName(), failureType.get());
    }

    @Test
    void interruptionWhileWaitingForProviderReportsCancelled() throws Exception {
        CountDownLatch providerEntered = new CountDownLatch(1);
        CountDownLatch neverReleased = new CountDownLatch(1);
        List<String> outcomes = new java.util.concurrent.CopyOnWriteArrayList<>();
        ReActAgent agent = new ReActAgent();
        agent.setProvider(provider(events -> {
            providerEntered.countDown();
            try {
                neverReleased.await();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new RuntimeException(interrupted);
            }
        }));
        agent.setProviderInvocationLifecycleObserver(observer(outcomes, new AtomicReference<>()));
        Thread caller = Thread.ofVirtual().start(() ->
                agent.send("hello", listener(new AtomicInteger(), new AtomicInteger(), new AtomicInteger())));

        assertTrue(providerEntered.await(5, TimeUnit.SECONDS));
        caller.interrupt();
        caller.join(5_000);

        assertFalse(caller.isAlive(), "interrupted ReAct caller should terminate");
        assertEquals(List.of("STARTED", "CANCELLED"), outcomes);
    }

    @Test
    void cancelledBeforeSendDoesNotInvokeProvider() {
        CancellationToken cancellation = CancellationToken.create();
        cancellation.cancel();
        AtomicInteger providerCalls = new AtomicInteger();
        AtomicInteger errors = new AtomicInteger();

        Provider provider = provider((events) -> providerCalls.incrementAndGet());
        ReActAgent agent = new ReActAgent();
        agent.setProvider(provider);
        agent.setCancellationToken(cancellation);

        agent.send("hello", listener(new AtomicInteger(), errors, new AtomicInteger()));

        assertEquals(0, providerCalls.get());
        assertEquals(1, errors.get());
    }

    @Test
    void cancellationDuringStreamSuppressesLaterEventsAndCompletion() {
        CancellationToken cancellation = CancellationToken.create();
        AtomicInteger textEvents = new AtomicInteger();
        AtomicInteger errors = new AtomicInteger();
        AtomicInteger done = new AtomicInteger();

        Provider provider = provider(events -> {
            events.accept(new StreamEvent.TextDelta("before"));
            cancellation.cancel();
            events.accept(new StreamEvent.TextDelta("after"));
            events.accept(new StreamEvent.MessageStop("end_turn"));
        });

        ReActAgent agent = new ReActAgent();
        agent.setProvider(provider);
        agent.setCancellationToken(cancellation);
        List<String> outcomes = new java.util.concurrent.CopyOnWriteArrayList<>();
        agent.setProviderInvocationLifecycleObserver(observer(outcomes, new AtomicReference<>()));

        agent.send("hello", listener(textEvents, errors, done));

        assertEquals(1, textEvents.get());
        assertEquals(1, errors.get());
        assertEquals(0, done.get());
        assertEquals(List.of("STARTED", "CANCELLED"), outcomes);
    }

    private BaseReActAgent.ProviderInvocationLifecycleObserver observer(
            List<String> outcomes, AtomicReference<String> failureType) {
        return new BaseReActAgent.ProviderInvocationLifecycleObserver() {
            @Override public void onStarted(ProviderInvocationContext invocation) { outcomes.add("STARTED"); }
            @Override public void onCompleted(ProviderInvocationContext invocation, Instant at) { outcomes.add("COMPLETED"); }
            @Override public void onFailed(ProviderInvocationContext invocation, Instant at, String type) {
                failureType.set(type);
                outcomes.add("FAILED");
            }
            @Override public void onCancelled(ProviderInvocationContext invocation, Instant at) { outcomes.add("CANCELLED"); }
        };
    }

    private Provider provider(java.util.function.Consumer<java.util.function.Consumer<StreamEvent>> action) {
        return new Provider() {
            @Override
            public String id() {
                return "test";
            }

            @Override
            public void streamChat(List<tech.kayys.andalus.provider.ChatMessage> messages,
                                   String systemPrompt,
                                   List<ToolSpec> tools,
                                   double temperature,
                                   int maxTokens,
                                   java.util.function.Consumer<StreamEvent> onEvent) {
                action.accept(onEvent);
            }
        };
    }

    private AndalusAgentListener listener(AtomicInteger text, AtomicInteger errors, AtomicInteger done) {
        return new AndalusAgentListener() {
            @Override public void onTextDelta(String value) { text.incrementAndGet(); }
            @Override public void onToolCallStart(String id, String name) {}
            @Override public void onToolCallReady(String id, String name, Map<String, Object> input) {}
            @Override public void onToolPermissionNeeded(String id, String name, Map<String, Object> input,
                                                          java.util.function.Consumer<PermissionDecision> responder) {}
            @Override public void onToolResult(String id, String name, ToolResult result) {}
            @Override public void onUsage(int inputTokens, int outputTokens) {}
            @Override public void onDone(String stopReason) { done.incrementAndGet(); }
            @Override public void onError(String message) { errors.incrementAndGet(); }
        };
    }
}
