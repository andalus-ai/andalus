package tech.kayys.andalus.agent.memory;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import tech.kayys.andalus.provider.ChatMessage;
import tech.kayys.andalus.spi.memory.Memory;

/**
 * Per-execution in-memory conversation history.
 *
 * <p>This implementation does not window or evict messages. Recovery callers
 * must either persist the complete transcript or fail; silently trimming old
 * messages would make a continuation snapshot incomplete.</p>
 */
public final class InMemoryChatMessageMemory implements Memory<ChatMessage> {

    private final List<ChatMessage> history = new ArrayList<>();

    @Override
    public synchronized void addMessage(ChatMessage message) {
        history.add(Objects.requireNonNull(message, "message"));
    }

    @Override
    public synchronized List<ChatMessage> getHistory() {
        return List.copyOf(history);
    }

    @Override
    public synchronized void clear() {
        history.clear();
    }
}
