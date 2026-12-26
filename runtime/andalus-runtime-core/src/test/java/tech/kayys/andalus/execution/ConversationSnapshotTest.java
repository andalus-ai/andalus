package tech.kayys.andalus.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tech.kayys.andalus.provider.ChatMessage;
import tech.kayys.andalus.resource.ContentPart;

class ConversationSnapshotTest {

    @Test
    void roundTripsTextToolUseToolResultAndNestedMetadata() {
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("provider", "test");
        metadata.put("nullable", null);
        metadata.put("weights", List.of(1, new BigDecimal("2.50")));

        List<ChatMessage> history = List.of(
                ChatMessage.userText("inspect this"),
                ChatMessage.assistant(List.of(
                        new ContentPart.Text("checking", metadata),
                        new ContentPart.ToolUse("call-17", "lookup",
                                Map.of("query", "record", "limit", 3), Map.of("source", "model")))),
                ChatMessage.toolResults(List.of(
                        new ContentPart.ToolResult("call-17", "{\"found\":true}", false, Map.of("status", 200)))),
                ChatMessage.assistantText("Found it."));

        ConversationSnapshot captured = ConversationSnapshot.capture(history);
        ConversationSnapshot decoded = ConversationSnapshot.fromMetadataValue(captured.toMetadataValue());

        assertEquals(captured, decoded);
        assertEquals(history.size(), decoded.toChatMessages().size());
        assertEquals("call-17",
                ((ContentPart.ToolUse) decoded.toChatMessages().get(1).content.get(1)).id());
        assertEquals("call-17",
                ((ContentPart.ToolResult) decoded.toChatMessages().get(2).content.get(0)).toolUseId());
        assertEquals(null,
                ((ContentPart.Text) decoded.toChatMessages().get(1).content.get(0)).metadata().get("nullable"));
    }

    @Test
    void rejectsImageContentUntilDurableArtifactReferencesExist() {
        ChatMessage imageMessage = new ChatMessage(ChatMessage.Role.USER,
                List.of(new ContentPart.Image(null, Map.of())));

        IllegalArgumentException failure = assertThrows(IllegalArgumentException.class,
                () -> ConversationSnapshot.capture(List.of(imageMessage)));

        org.junit.jupiter.api.Assertions.assertTrue(failure.getMessage().contains("durable authorized artifact reference"));
    }

    @Test
    void rejectsUnknownSchemaAndUnknownContentVariants() {
        assertThrows(IllegalArgumentException.class,
                () -> new ConversationSnapshot(2, List.of()));

        Map<String, Object> unknownPart = Map.of(
                "type", "audio",
                "metadata", Map.of());
        Map<String, Object> message = Map.of(
                "role", "USER",
                "parts", List.of(unknownPart));
        Map<String, Object> root = Map.of(
                "schemaVersion", 1,
                "messages", List.of(message));

        assertThrows(IllegalArgumentException.class,
                () -> ConversationSnapshot.fromMetadataValue(root));
    }
}
