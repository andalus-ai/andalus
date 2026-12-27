package tech.kayys.andalus.agent.react;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import tech.kayys.andalus.agent.AndalusAgentListener;
import tech.kayys.andalus.agent.PermissionDecision;
import tech.kayys.andalus.json.JsonValue;
import tech.kayys.andalus.provider.ChatMessage;
import tech.kayys.andalus.provider.ConversationSnapshot;
import tech.kayys.andalus.provider.Provider;
import tech.kayys.andalus.provider.StreamEvent;
import tech.kayys.andalus.provider.ToolSpec;
import tech.kayys.andalus.spi.memory.Memory;
import tech.kayys.andalus.tool.SimpleToolDescriptor;
import tech.kayys.andalus.tool.Tool;
import tech.kayys.andalus.tool.ToolInvocationId;
import tech.kayys.andalus.tool.ToolResult;

class ReActAgentConversationHistoryTest {

    @Test
    void recordsAssistantToolUseBeforeMatchingToolResultAndPreservesProviderCallId() {
        List<ChatMessage> storedHistory = new ArrayList<>();
        Memory<ChatMessage> memory = new Memory<>() {
            @Override public void addMessage(ChatMessage message) { storedHistory.add(message); }
            @Override public List<ChatMessage> getHistory() { return List.copyOf(storedHistory); }
            @Override public void clear() { storedHistory.clear(); }
        };

        AtomicInteger providerCalls = new AtomicInteger();
        AtomicReference<List<ChatMessage>> secondRequestHistory = new AtomicReference<>();
        Provider provider = new Provider() {
            @Override public String id() { return "conversation-history-test"; }

            @Override
            public void streamChat(List<ChatMessage> messages, String systemPrompt, List<ToolSpec> tools,
                    double temperature, int maxTokens, java.util.function.Consumer<StreamEvent> onEvent) {
                if (providerCalls.getAndIncrement() == 0) {
                    onEvent.accept(new StreamEvent.ToolUseStart("provider-call-42", "lookup"));
                    onEvent.accept(new StreamEvent.ToolUseEnd("provider-call-42",
                            JsonValue.object().put("query", "weather")));
                    onEvent.accept(new StreamEvent.MessageStop("tool_use"));
                } else {
                    secondRequestHistory.set(List.copyOf(messages));
                    onEvent.accept(new StreamEvent.MessageStop("end_turn"));
                }
            }
        };

        Tool tool = (Tool) Proxy.newProxyInstance(Tool.class.getClassLoader(), new Class<?>[] { Tool.class },
                (proxy, method, args) -> switch (method.getName()) {
                    case "descriptor" -> SimpleToolDescriptor.of("lookup", "Test lookup", Map.of());
                    case "execute" -> CompletableFuture.completedFuture(ToolResult.success(
                            ToolInvocationId.generate(), Map.of("answer", "42"), Duration.ZERO, "test"));
                    case "toString" -> "lookup-test-tool";
                    default -> null;
                });

        ReActAgent agent = new ReActAgent();
        agent.setProvider(provider);
        agent.setMemory(memory);
        agent.setTools(List.of(tool));
        agent.send("find the weather", new NoOpListener());

        AtomicInteger done = new AtomicInteger();
        agent.send("Find the answer", listener(done));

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
    }


    @Test
    void correlatesInterleavedToolCallsByProviderCallId() {
        AtomicInteger providerCalls = new AtomicInteger();
        Provider provider = new Provider() {
            @Override public String id() { return "interleaved-tool-call-history-test"; }

            @Override
            public void streamChat(List<ChatMessage> messages, String systemPrompt, List<ToolSpec> tools,
                    double temperature, int maxTokens, Consumer<StreamEvent> onEvent) throws IOException, InterruptedException {
                if (providerCalls.getAndIncrement() == 0) {
                    onEvent.accept(new StreamEvent.ToolUseStart("call-one", "lookup-one"));
                    onEvent.accept(new StreamEvent.ToolUseStart("call-two", "lookup-two"));
                    onEvent.accept(new StreamEvent.ToolUseEnd("call-one",
                            JsonValue.object().put("query", "first")));
                    onEvent.accept(new StreamEvent.ToolUseEnd("call-two",
                            JsonValue.object().put("query", "second")));
                    onEvent.accept(new StreamEvent.MessageStop("tool_use"));
                } else {
                    onEvent.accept(new StreamEvent.MessageStop("end_turn"));
                }
            }
        };

        Tool first = namedTool("lookup-one");
        Tool second = namedTool("lookup-two");
        InMemoryChatMessageMemory memory = new InMemoryChatMessageMemory();
        ReActAgent agent = new ReActAgent();
        agent.setProvider(provider);
        agent.setMemory(memory);
        agent.setTools(List.of(first, second));

        agent.send("run both lookups", listener(new AtomicInteger()));

        List<ChatMessage> history = memory.getHistory();
        assertEquals(5, history.size());
        ContentPart.ToolUse firstUse = assertInstanceOf(ContentPart.ToolUse.class, history.get(1).content.get(0));
        assertEquals("call-one", firstUse.id());
        assertEquals("lookup-one", firstUse.name());
        ContentPart.ToolResult firstResult = assertInstanceOf(ContentPart.ToolResult.class,
                history.get(2).content.get(0));
        assertEquals("call-one", firstResult.toolUseId());
        ContentPart.ToolUse secondUse = assertInstanceOf(ContentPart.ToolUse.class, history.get(3).content.get(0));
        assertEquals("call-two", secondUse.id());
        assertEquals("lookup-two", secondUse.name());
        ContentPart.ToolResult secondResult = assertInstanceOf(ContentPart.ToolResult.class,
                history.get(4).content.get(0));
        assertEquals("call-two", secondResult.toolUseId());
    }

    private static Tool namedTool(String name) {
        return new Tool() {
            private final ToolDescriptor descriptor = new ToolDescriptor() {
                @Override public String name() { return name; }
                @Override public String description() { return "Test " + name; }
                @Override public String version() { return "1"; }
                @Override public Metadata metadata() {
                    return Metadata.builder().name(name()).description(description()).version(version()).build();
                }
                @Override public Map<String, Object> inputSchema() { return Map.of("type", "object"); }
            };

            @Override public ToolDescriptor descriptor() { return descriptor; }

            @Override
            public CompletableFuture<ToolResult> execute(ToolInvocation invocation, ToolContext context) {
                return CompletableFuture.completedFuture(ToolResult.success(
                        ToolInvocationId.generate(), Map.of("tool", name), Duration.ZERO, "test"));
            }
        };
    }

    @Test
    void recordsAssistantTextEvenWhenNoToolIsRequested() {
        Provider provider = new Provider() {
            @Override public String id() { return "assistant-text-history-test"; }

            @Override
            public void streamChat(List<ChatMessage> messages, String systemPrompt, List<ToolSpec> tools,
                    double temperature, int maxTokens, Consumer<StreamEvent> onEvent) throws IOException, InterruptedException {
                onEvent.accept(new StreamEvent.TextDelta("hello"));
                onEvent.accept(new StreamEvent.MessageStop("end_turn"));
            }
        };

        InMemoryChatMessageMemory memory = new InMemoryChatMessageMemory();
        ReActAgent agent = new ReActAgent();
        agent.setProvider(provider);
        agent.setMemory(memory);

        agent.send("hi", listener(new AtomicInteger()));

        assertEquals(2, memory.getHistory().size());
        assertEquals("hi", memory.getHistory().get(0).textOnly());
        assertEquals("hello", memory.getHistory().get(1).textOnly());
    }

    private static final class ContentPartAssertions {
        private static void assertToolUse(ChatMessage message, String id, String name, String query) {
            assertEquals(1, message.content.size());
            assertTrue(message.content.get(0) instanceof tech.kayys.andalus.resource.ContentPart.ToolUse);
            var toolUse = (tech.kayys.andalus.resource.ContentPart.ToolUse) message.content.get(0);
            assertEquals(id, toolUse.id());
            assertEquals(name, toolUse.name());
            assertEquals(query, toolUse.input().get("query"));
        }

        private static void assertToolResult(ChatMessage message, String id) {
            assertEquals(1, message.content.size());
            assertTrue(message.content.get(0) instanceof tech.kayys.andalus.resource.ContentPart.ToolResult);
            var result = (tech.kayys.andalus.resource.ContentPart.ToolResult) message.content.get(0);
            assertEquals(id, result.toolUseId());
            assertEquals(false, result.isError());
        }
    }

    private static final class NoOpListener implements AndalusAgentListener {
        @Override public void onTextDelta(String value) {}
        @Override public void onToolCallStart(String id, String name) {}
        @Override public void onToolCallReady(String id, String name, Map<String, Object> input) {}
        @Override public void onToolPermissionNeeded(String id, String name, Map<String, Object> input,
                java.util.function.Consumer<PermissionDecision> responder) {}
        @Override public void onToolResult(String id, String name, ToolResult result) {}
        @Override public void onUsage(int inputTokens, int outputTokens) {}
        @Override public void onDone(String stopReason) {}
        @Override public void onError(String message) { throw new AssertionError(message); }
    }
}
