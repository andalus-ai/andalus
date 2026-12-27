package tech.kayys.andalus.agent.memory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import org.junit.jupiter.api.Test;
import tech.kayys.andalus.provider.ChatMessage;

class InMemoryChatMessageMemoryTest {

    @Test
    void preservesCompleteOrderedHistoryWithoutWindowing() {
        InMemoryChatMessageMemory memory = new InMemoryChatMessageMemory();
        for (int i = 0; i < 12_000; i++) {
            memory.addMessage(ChatMessage.userText("message-" + i));
        }

        List<ChatMessage> history = memory.getHistory();
        assertEquals(12_000, history.size());
        assertEquals("message-0", history.getFirst().textOnly());
        assertEquals("message-11999", history.getLast().textOnly());
        assertThrows(UnsupportedOperationException.class,
                () -> history.add(ChatMessage.userText("mutate")));
    }

    @Test
    void rejectsNullMessagesAndSupportsClear() {
        InMemoryChatMessageMemory memory = new InMemoryChatMessageMemory();
        assertThrows(NullPointerException.class, () -> memory.addMessage(null));

        memory.addMessage(ChatMessage.userText("hello"));
        memory.clear();

        assertEquals(List.of(), memory.getHistory());
    }
}
