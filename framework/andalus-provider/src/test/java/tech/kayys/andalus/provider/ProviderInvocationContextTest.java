package tech.kayys.andalus.provider;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;

class ProviderInvocationContextTest {

    @Test
    void invocationContextValidatesIdentityAndKeepsUnknownModelExplicit() {
        ProviderInvocationContext context = new ProviderInvocationContext(
                "provider-a", Optional.empty(), Optional.empty(),
                Optional.of("execution-1"), "invocation-1", Instant.parse("2026-12-01T00:00:00Z"));

        assertEquals("provider-a", context.providerId());
        assertTrue(context.modelId().isEmpty());
        assertTrue(context.modelRevision().isEmpty());
        assertEquals(Optional.of("execution-1"), context.executionId());
        assertThrows(IllegalArgumentException.class, () -> new ProviderInvocationContext(
                " ", Optional.empty(), Optional.empty(), Optional.empty(), "invocation-2", Instant.now()));
    }

    @Test
    void compatibilityOverloadDelegatesToLegacyProviderMethod() {
        AtomicBoolean called = new AtomicBoolean();
        Provider provider = new Provider() {
            @Override public String id() { return "provider-a"; }

            @Override
            public void streamChat(List<ChatMessage> messages, String prompt, List<ToolSpec> tools,
                                   double temperature, int maxTokens, Consumer<StreamEvent> onEvent) {
                called.set(true);
            }
        };
        ProviderInvocationContext context = new ProviderInvocationContext(
                "provider-a", Optional.of("model-a"), Optional.empty(),
                Optional.of("execution-1"), "invocation-1", Instant.now());

        ProviderStreamHandle handle = provider.streamChatCancellable(
                context, List.of(), "", List.of(), 0.0, 16, ignored -> {});

        assertDoesNotThrow(() -> handle.completion().toCompletableFuture().get(2, TimeUnit.SECONDS));
        assertTrue(called.get());
    }

    @Test
    void invocationContextCannotBeUsedWithDifferentProvider() {
        Provider provider = new Provider() {
            @Override public String id() { return "provider-b"; }
            @Override public void streamChat(List<ChatMessage> messages, String prompt, List<ToolSpec> tools,
                                             double temperature, int maxTokens, Consumer<StreamEvent> onEvent) {}
        };
        ProviderInvocationContext context = new ProviderInvocationContext(
                "provider-a", Optional.empty(), Optional.empty(),
                Optional.empty(), "invocation-1", Instant.now());

        assertThrows(IllegalArgumentException.class, () -> provider.streamChatCancellable(
                context, List.of(), "", List.of(), 0.0, 16, ignored -> {}));
    }
}
