package tech.kayys.andalus.agent.react;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import tech.kayys.andalus.agent.AndalusAgentListener;
import tech.kayys.andalus.agent.PermissionDecision;
import tech.kayys.andalus.agent.memory.InMemoryChatMessageMemory;
import tech.kayys.andalus.json.JsonValue;
import tech.kayys.andalus.provider.ChatMessage;
import tech.kayys.andalus.provider.ConversationSnapshot;
import tech.kayys.andalus.provider.Provider;
import tech.kayys.andalus.provider.StreamEvent;
import tech.kayys.andalus.provider.ToolSpec;
import tech.kayys.andalus.resource.ContentPart;
import tech.kayys.andalus.tool.SimpleToolDescriptor;
import tech.kayys.andalus.tool.Tool;
import tech.kayys.andalus.tool.ToolInvocationId;
import tech.kayys.andalus.tool.ToolResult;

class ReActAgentConversationHistoryTest {

    @Test
    void recordsOneAssistantToolUseBeforeItsMatchingResultAndPreservesProviderCallId() {
        AtomicInteger providerCalls = new AtomicInteger();
        AtomicReference<List<ChatMessage>> secondRequestHistory = new AtomicReference<>();
        Provider provider = new Provider() {
            @Override
            public String id() {
                return "conversation-history-test";
            }

            @Override
            public void streamChat(List<ChatMessage> messages, String systemPrompt, List<ToolSpec> tools,
                    double temperature, int maxTokens, java.util.function.Consumer<StreamEvent> onEvent) {
                if (providerCalls.getAndIncrement() == 0) {
                    onEvent.accept(new StreamEvent.TextDelta("Looking it up."));
                    onEvent.accept(new StreamEvent.ToolUseStart("call-42", "lookup"));
                    onEvent.accept(new StreamEvent.ToolUseEnd("call-42",
                            JsonValue.object().put("query", "weather")));
                    onEvent.accept(new StreamEvent.MessageStop("tool_use"));
                } else {
                    secondRequestHistory.set(List.copyOf(messages));
                    onEvent.accept(new StreamEvent.TextDelta("The answer is ready."));
                    onEvent.accept(new StreamEvent.MessageStop("end_turn"));
                }
            }
        };

        InMemoryChatMessageMemory memory = new InMemoryChatMessageMemory();
        ReActAgent agent = new ReActAgent();
        agent.setProvider(provider);
        agent.setMemory(memory);
        agent.setTools(List.of(tool("lookup")));

        AtomicInteger done = new AtomicInteger();
        agent.send("Find the answer", new TestListener(done));

        List<ChatMessage> history = memory.getHistory();
        assertEquals(4, history.size());
        assertEquals("Find the answer", history.get(0).textOnly());
        assertEquals(ChatMessage.Role.ASSISTANT, history.get(1).role);
        assertEquals("Looking it up.", ((ContentPart.Text) history.get(1).content.get(0)).text());

        ContentPart.ToolUse toolUse = assertInstanceOf(ContentPart.ToolUse.class, history.get(1).content.get(1));
        assertEquals("call-42", toolUse.id());
        assertEquals("lookup", toolUse.name());

        ContentPart.ToolResult toolResult = assertInstanceOf(ContentPart.ToolResult.class,
                history.get(2).content.get(0));
        assertEquals("call-42", toolResult.toolUseId());
        assertEquals("The answer is ready.", history.get(3).textOnly());
        assertEquals(1, done.get());

        List<ChatMessage> requestHistory = secondRequestHistory.get();
        org.junit.jupiter.api.Assertions.assertNotNull(requestHistory);
        assertEquals(3, requestHistory.size());
        assertEquals("call-42",
                assertInstanceOf(ContentPart.ToolUse.class, requestHistory.get(1).content.get(1)).id());
        assertEquals("call-42",
                assertInstanceOf(ContentPart.ToolResult.class, requestHistory.get(2).content.get(0)).toolUseId());
    }

    @Test
    void correlatesInterleavedToolCallsByProviderCallId() {
        AtomicInteger providerCalls = new AtomicInteger();
        Provider provider = new Provider() {
            @Override
            public String id() {
                return "interleaved-tool-call-history-test";
            }

            @Override
            public void streamChat(List<ChatMessage> messages, String systemPrompt, List<ToolSpec> tools,
                    double temperature, int maxTokens, java.util.function.Consumer<StreamEvent> onEvent) {
                if (providerCalls.getAndIncrement() == 0) {
                    onEvent.accept(new StreamEvent.ToolUseStart("call-one", "lookup-one"));
                    onEvent.accept(new StreamEvent.ToolUseStart("call-two", "lookup-two"));
                    // End events arrive in the opposite order to starts. Transcript
                    // order must still follow the provider's original call order.
                    onEvent.accept(new StreamEvent.ToolUseEnd("call-two",
                            JsonValue.object().put("query", "second")));
                    onEvent.accept(new StreamEvent.ToolUseEnd("call-one",
                            JsonValue.object().put("query", "first")));
                    onEvent.accept(new StreamEvent.MessageStop("tool_use"));
                } else {
                    onEvent.accept(new StreamEvent.MessageStop("end_turn"));
                }
            }
        };

        InMemoryChatMessageMemory memory = new InMemoryChatMessageMemory();
        ReActAgent agent = new ReActAgent();
        agent.setProvider(provider);
        agent.setMemory(memory);
        agent.setTools(List.of(tool("lookup-one"), tool("lookup-two")));

        agent.send("run both lookups", new TestListener(new AtomicInteger()));

        List<ChatMessage> history = memory.getHistory();
        assertEquals(3, history.size());

        // One assistant message contains all tool-use parts from the provider
        // response, followed by one user message containing the paired results.
        assertEquals(ChatMessage.Role.ASSISTANT, history.get(1).role);
        assertEquals(2, history.get(1).content.size());
        ContentPart.ToolUse firstUse = assertInstanceOf(ContentPart.ToolUse.class, history.get(1).content.get(0));
        assertEquals("call-one", firstUse.id());
        assertEquals("lookup-one", firstUse.name());
        ContentPart.ToolUse secondUse = assertInstanceOf(ContentPart.ToolUse.class, history.get(1).content.get(1));
        assertEquals("call-two", secondUse.id());
        assertEquals("lookup-two", secondUse.name());

        assertEquals(ChatMessage.Role.USER, history.get(2).role);
        assertEquals(2, history.get(2).content.size());
        ContentPart.ToolResult firstResult = assertInstanceOf(ContentPart.ToolResult.class,
                history.get(2).content.get(0));
        assertEquals("call-one", firstResult.toolUseId());
        ContentPart.ToolResult secondResult = assertInstanceOf(ContentPart.ToolResult.class,
                history.get(2).content.get(1));
        assertEquals("call-two", secondResult.toolUseId());

        // The grouped protocol turn must survive the persisted transcript algebra.
        List<ChatMessage> restored = ConversationSnapshot.fromValue(
                ConversationSnapshot.capture(history, null).toValue()).restore(null);
        assertEquals(3, restored.size());
        assertEquals(2, restored.get(1).content.size());
        assertEquals("call-one",
                assertInstanceOf(ContentPart.ToolUse.class, restored.get(1).content.get(0)).id());
        assertEquals("call-two",
                assertInstanceOf(ContentPart.ToolUse.class, restored.get(1).content.get(1)).id());
        assertEquals("call-one",
                assertInstanceOf(ContentPart.ToolResult.class, restored.get(2).content.get(0)).toolUseId());
        assertEquals("call-two",
                assertInstanceOf(ContentPart.ToolResult.class, restored.get(2).content.get(1)).toolUseId());
    }

    @Test
    void recordsAssistantTextEvenWhenNoToolIsRequested() {
        Provider provider = new Provider() {
            @Override
            public String id() {
                return "assistant-text-history-test";
            }

            @Override
            public void streamChat(List<ChatMessage> messages, String systemPrompt, List<ToolSpec> tools,
                    double temperature, int maxTokens, java.util.function.Consumer<StreamEvent> onEvent) {
                onEvent.accept(new StreamEvent.TextDelta("hello"));
                onEvent.accept(new StreamEvent.MessageStop("end_turn"));
            }
        };

        InMemoryChatMessageMemory memory = new InMemoryChatMessageMemory();
        ReActAgent agent = new ReActAgent();
        agent.setProvider(provider);
        agent.setMemory(memory);

        AtomicInteger done = new AtomicInteger();
        agent.send("hi", new TestListener(done));

        assertEquals(2, memory.getHistory().size());
        assertEquals("hi", memory.getHistory().get(0).textOnly());
        assertEquals("hello", memory.getHistory().get(1).textOnly());
        assertEquals(1, done.get());
    }

    private static Tool tool(String name) {
        return (Tool) Proxy.newProxyInstance(Tool.class.getClassLoader(), new Class<?>[] { Tool.class },
                (proxy, method, args) -> switch (method.getName()) {
                    case "descriptor" -> SimpleToolDescriptor.of(name, "Test " + name, Map.of());
                    case "execute" -> CompletableFuture.completedFuture(ToolResult.success(
                            ToolInvocationId.generate(), Map.of("tool", name), Duration.ZERO, "test"));
                    case "toString" -> name + "-test-tool";
                    default -> null;
                });
    }

    private static final class TestListener implements AndalusAgentListener {
        private final AtomicInteger done;

        private TestListener(AtomicInteger done) {
            this.done = done;
        }

        @Override public void onTextDelta(String value) { }
        @Override public void onToolCallStart(String id, String name) { }
        @Override public void onToolCallReady(String id, String name, Map<String, Object> input) { }
        @Override public void onToolPermissionNeeded(String id, String name, Map<String, Object> input,
                java.util.function.Consumer<PermissionDecision> responder) { }
        @Override public void onToolResult(String id, String name, ToolResult result) { }
        @Override public void onUsage(int inputTokens, int outputTokens) { }
        @Override public void onDone(String stopReason) { done.incrementAndGet(); }
        @Override public void onError(String message) { throw new AssertionError(message); }
    }
}
