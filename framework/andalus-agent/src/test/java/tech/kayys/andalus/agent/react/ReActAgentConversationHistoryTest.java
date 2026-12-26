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

        assertEquals(2, providerCalls.get());
        assertEquals(3, storedHistory.size());
        assertEquals(ChatMessage.Role.USER, storedHistory.get(0).role);
        assertEquals(ChatMessage.Role.ASSISTANT, storedHistory.get(1).role);
        assertEquals(ChatMessage.Role.USER, storedHistory.get(2).role);

        ContentPartAssertions.assertToolUse(storedHistory.get(1), "provider-call-42", "lookup", "weather");
        ContentPartAssertions.assertToolResult(storedHistory.get(2), "provider-call-42");
        assertTrue(secondRequestHistory.get() != null);
        assertEquals(3, secondRequestHistory.get().size());
        ContentPartAssertions.assertToolUse(secondRequestHistory.get().get(1),
                "provider-call-42", "lookup", "weather");
        ContentPartAssertions.assertToolResult(secondRequestHistory.get().get(2), "provider-call-42");

        ConversationSnapshot snapshot = ConversationSnapshot.capture(storedHistory, null);
        List<ChatMessage> restored = ConversationSnapshot.fromValue(snapshot.toValue()).restore(null);
        assertEquals(3, restored.size());
        ContentPartAssertions.assertToolUse(restored.get(1), "provider-call-42", "lookup", "weather");
        ContentPartAssertions.assertToolResult(restored.get(2), "provider-call-42");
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
