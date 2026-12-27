package tech.kayys.andalus.agent.react;

import org.junit.jupiter.api.Test;
import tech.kayys.andalus.agent.AndalusAgentListener;
import tech.kayys.andalus.agent.PermissionDecision;
import tech.kayys.andalus.provider.Provider;
import tech.kayys.andalus.provider.StreamEvent;
import tech.kayys.andalus.provider.ToolSpec;
import tech.kayys.andalus.tool.ToolResult;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ReActAgentPauseTest {

    @Test
    void pauseRequestedDuringProviderStreamWaitsForStreamCompletionAndSuppressesDone() {
        AtomicBoolean pauseRequested = new AtomicBoolean();
        AtomicInteger providerCalls = new AtomicInteger();
        AtomicInteger safePoints = new AtomicInteger();
        AtomicInteger done = new AtomicInteger();
        AtomicInteger errors = new AtomicInteger();

        Provider provider = new Provider() {
            @Override
            public String id() {
                return "pause-test";
            }

            @Override
            public void streamChat(List<tech.kayys.andalus.provider.ChatMessage> messages,
                                   String systemPrompt,
                                   List<ToolSpec> tools,
                                   double temperature,
                                   int maxTokens,
                                   java.util.function.Consumer<StreamEvent> onEvent) {
                providerCalls.incrementAndGet();
                onEvent.accept(new StreamEvent.TextDelta("partial"));
                pauseRequested.set(true);
            }
        };

        ReActAgent agent = new ReActAgent();
        agent.setProvider(provider);
        agent.setPauseBridge(new BaseReActAgent.PauseBridge() {
            @Override
            public boolean tryBeginProviderOperation() {
                return !pauseRequested.get();
            }

            @Override
            public boolean isPauseRequested() {
                return pauseRequested.get();
            }

            @Override
            public boolean onSafePoint(int completedModelSteps) {
                assertEquals(1, completedModelSteps);
                safePoints.incrementAndGet();
                return true;
            }

            @Override
            public void onExecutionCompleted() {}
        });

        agent.send("hello", listener(done, errors));

        assertEquals(1, providerCalls.get());
        assertEquals(1, safePoints.get());
        assertEquals(0, done.get());
        assertEquals(0, errors.get());
    }

    @Test
    void pauseRequestedBeforeProviderAdmissionDoesNotStartProvider() {
        AtomicInteger providerCalls = new AtomicInteger();
        AtomicInteger safePoints = new AtomicInteger();
        AtomicInteger done = new AtomicInteger();
        AtomicInteger errors = new AtomicInteger();

        Provider provider = new Provider() {
            @Override
            public String id() {
                return "pause-before-admission";
            }

            @Override
            public void streamChat(List<tech.kayys.andalus.provider.ChatMessage> messages,
                                   String systemPrompt,
                                   List<ToolSpec> tools,
                                   double temperature,
                                   int maxTokens,
                                   java.util.function.Consumer<StreamEvent> onEvent) {
                providerCalls.incrementAndGet();
            }
        };

        ReActAgent agent = new ReActAgent();
        agent.setProvider(provider);
        agent.setPauseBridge(new BaseReActAgent.PauseBridge() {
            @Override
            public boolean tryBeginProviderOperation() {
                return false;
            }

            @Override
            public boolean isPauseRequested() {
                return true;
            }

            @Override
            public boolean onSafePoint(int completedModelSteps) {
                assertEquals(0, completedModelSteps);
                safePoints.incrementAndGet();
                return true;
            }

            @Override
            public void onExecutionCompleted() {}
        });

        agent.send("hello", listener(done, errors));

        assertEquals(0, providerCalls.get());
        assertEquals(1, safePoints.get());
        assertEquals(0, done.get());
        assertEquals(0, errors.get());
    }

    @Test
    void completedFinalResponseWinsOverLatePauseRequest() {
        AtomicBoolean pauseRequested = new AtomicBoolean();
        AtomicInteger safePoints = new AtomicInteger();
        AtomicInteger completionWins = new AtomicInteger();
        AtomicInteger done = new AtomicInteger();
        AtomicInteger errors = new AtomicInteger();

        Provider provider = new Provider() {
            @Override
            public String id() {
                return "pause-completion-race";
            }

            @Override
            public void streamChat(List<tech.kayys.andalus.provider.ChatMessage> messages,
                                   String systemPrompt,
                                   List<ToolSpec> tools,
                                   double temperature,
                                   int maxTokens,
                                   java.util.function.Consumer<StreamEvent> onEvent) {
                pauseRequested.set(true);
                onEvent.accept(new StreamEvent.MessageStop("end_turn"));
            }
        };

        ReActAgent agent = new ReActAgent();
        agent.setProvider(provider);
        agent.setPauseBridge(new BaseReActAgent.PauseBridge() {
            @Override
            public boolean tryBeginProviderOperation() {
                return !pauseRequested.get();
            }

            @Override
            public boolean isPauseRequested() {
                return pauseRequested.get();
            }

            @Override
            public boolean onSafePoint(int completedModelSteps) {
                safePoints.incrementAndGet();
                return true;
            }

            @Override
            public void onExecutionCompleted() {
                completionWins.incrementAndGet();
            }
        });

        agent.send("hello", listener(done, errors));

        assertEquals(0, safePoints.get());
        assertEquals(1, completionWins.get());
        assertEquals(1, done.get());
        assertEquals(0, errors.get());
    }

    private AndalusAgentListener listener(AtomicInteger done, AtomicInteger errors) {
        return new AndalusAgentListener() {
            @Override public void onTextDelta(String value) {}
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
