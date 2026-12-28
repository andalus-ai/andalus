package tech.kayys.andalus.provider;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import tech.kayys.andalus.resource.Artifact;
import tech.kayys.andalus.resource.ContentPart;

class ConversationSnapshotTest {

    @Test
    void roundTripsOrderedTextAndToolMessagesThroughCheckpointValueAlgebra() {
        List<ChatMessage> history = List.of(
                ChatMessage.userText("question"),
                ChatMessage.assistant(List.of(
                        new ContentPart.Text("thinking", Map.of("source", "model")),
                        new ContentPart.ToolUse("call-17", "lookup", Map.of("query", "weather"),
                                Map.of("attempt", 2)))),
                ChatMessage.toolResults(List.of(
                        new ContentPart.ToolResult("call-17", "sunny", false, Map.of("cached", true)))),
                ChatMessage.assistantText("final"));

        ConversationSnapshot captured = ConversationSnapshot.capture(history, null);
        ConversationSnapshot decoded = ConversationSnapshot.fromValue(captured.toValue());
        List<ChatMessage> restored = decoded.restore(null);

        assertEquals(4, restored.size());
        assertEquals("question", restored.get(0).textOnly());
        assertEquals("call-17", ((ContentPart.ToolUse) restored.get(1).content.get(1)).id());
        assertEquals("lookup", ((ContentPart.ToolUse) restored.get(1).content.get(1)).name());
        assertEquals("call-17", ((ContentPart.ToolResult) restored.get(2).content.get(0)).toolUseId());
        assertEquals("sunny", ((ContentPart.ToolResult) restored.get(2).content.get(0)).content());
        assertEquals("final", restored.get(3).textOnly());
        assertNotSame(history, restored);
    }

    @Test
    void roundTripsTenantScopedArtifactReferenceWithoutEmbeddingArtifactBytes() {
        String digest = "a".repeat(64);
        ConversationSnapshot.ArtifactReference reference =
                new ConversationSnapshot.ArtifactReference("tenant-a", "artifact-9", digest, "image/png");
        ConversationSnapshot original = new ConversationSnapshot(1, List.of(
                new ConversationSnapshot.Message(ConversationSnapshot.Role.USER, List.of(
                        new ConversationSnapshot.ImagePart(reference, Map.of("alt", "diagram"))))));

        ConversationSnapshot decoded = ConversationSnapshot.fromValue(original.toValue());
        ConversationSnapshot.ImagePart image =
                (ConversationSnapshot.ImagePart) decoded.messages().get(0).parts().get(0);

        assertEquals(reference, image.artifact());
        assertEquals("tenant-a", image.artifact().tenantId());
        assertEquals(digest, image.artifact().sha256());
    }

    @Test
    void resolvesImageOnlyThroughExplicitHostResolver() {
        Artifact artifact = artifactProxy();
        ConversationSnapshot.ArtifactReference reference =
                new ConversationSnapshot.ArtifactReference("tenant-a", "artifact-9", "b".repeat(64), "image/png");
        ConversationSnapshot snapshot = new ConversationSnapshot(1, List.of(
                new ConversationSnapshot.Message(ConversationSnapshot.Role.USER, List.of(
                        new ConversationSnapshot.ImagePart(reference, Map.of())))));

        AtomicReference<ConversationSnapshot.ArtifactReference> resolved = new AtomicReference<>();
        List<ChatMessage> messages = snapshot.restore(ref -> {
            resolved.set(ref);
            return artifact;
        });

        assertEquals(reference, resolved.get());
        assertTrue(messages.get(0).content.get(0) instanceof ContentPart.Image);
        assertEquals(artifact, ((ContentPart.Image) messages.get(0).content.get(0)).artifact());
    }

    @Test
    void rejectsImageCaptureWithoutDurableArtifactResolver() {
        Artifact artifact = artifactProxy();
        ChatMessage message = new ChatMessage(ChatMessage.Role.USER,
                List.of(new ContentPart.Image(artifact, Map.of())));

        assertThrows(IllegalArgumentException.class,
                () -> ConversationSnapshot.capture(List.of(message), null));
    }

    @Test
    void rejectsUnsupportedMetadataInsteadOfSilentlyDroppingIt() {
        ChatMessage message = new ChatMessage(ChatMessage.Role.ASSISTANT,
                List.of(new ContentPart.Text("text", Map.of("unsupported", new Object()))));

        assertThrows(IllegalArgumentException.class,
                () -> ConversationSnapshot.capture(List.of(message), null));
    }

    @Test
    void rejectsCredentialLikeKeysInToolInputsAndNestedMetadata() {
        ChatMessage toolInput = new ChatMessage(ChatMessage.Role.ASSISTANT,
                List.of(new ContentPart.ToolUse("call-18", "lookup",
                        Map.of("options", Map.of("api_key", "must-not-be-persisted")), Map.of())));
        assertThrows(IllegalArgumentException.class,
                () -> ConversationSnapshot.capture(List.of(toolInput), null));

        ChatMessage metadata = new ChatMessage(ChatMessage.Role.ASSISTANT,
                List.of(new ContentPart.Text("safe text",
                        Map.of("provider", Map.of("Authorization-Header", "Bearer value")))));
        assertThrows(IllegalArgumentException.class,
                () -> ConversationSnapshot.capture(List.of(metadata), null));
    }

    @Test
    void rejectsCredentialLikeKeysWhenDecodingPersistedSnapshotValues() {
        Map<String, Object> toolUse = Map.of(
                "type", "tool_use",
                "id", "call-19",
                "name", "lookup",
                "input", Map.of("nested", Map.of("client_secret", "must-not-be-restored")),
                "metadata", Map.of());
        Map<String, Object> message = Map.of("role", "ASSISTANT", "parts", List.of(toolUse));
        Map<String, Object> snapshot = Map.of("schemaVersion", 1, "messages", List.of(message));

        assertThrows(IllegalArgumentException.class, () -> ConversationSnapshot.fromValue(snapshot));
    }

    @Test
    void allowsNonCredentialTokenAccountingKeys() {
        ChatMessage message = new ChatMessage(ChatMessage.Role.ASSISTANT,
                List.of(new ContentPart.Text("completed",
                        Map.of("max_tokens", 2048, "token_count", 128))));
        ConversationSnapshot snapshot = ConversationSnapshot.capture(List.of(message), null);
        assertEquals(2048, snapshot.messages().get(0).parts().get(0).metadata().get("max_tokens"));
        assertEquals(128, snapshot.messages().get(0).parts().get(0).metadata().get("token_count"));
    }

    @Test
    void rejectsUnknownSchemaAndUnknownContentVariant() {
        assertThrows(IllegalArgumentException.class,
                () -> ConversationSnapshot.fromValue(Map.of("schemaVersion", 99, "messages", List.of())));

        Map<String, Object> unknownPart = Map.of("type", "audio", "metadata", Map.of());
        Map<String, Object> message = Map.of("role", "USER", "parts", List.of(unknownPart));
        assertThrows(IllegalArgumentException.class,
                () -> ConversationSnapshot.fromValue(Map.of("schemaVersion", 1, "messages", List.of(message))));
    }

    @Test
    void preservesSafeNumericMetadataAsCheckpointCompatibleValues() {
        ConversationSnapshot snapshot = new ConversationSnapshot(1, List.of(
                new ConversationSnapshot.Message(ConversationSnapshot.Role.ASSISTANT, List.of(
                        new ConversationSnapshot.TextPart("ok", Map.of("confidence", new BigDecimal("0.95")))))));
        ConversationSnapshot decoded = ConversationSnapshot.fromValue(snapshot.toValue());

        assertEquals(new BigDecimal("0.95"),
                decoded.messages().get(0).parts().get(0).metadata().get("confidence"));
    }

    private static Artifact artifactProxy() {
        return (Artifact) Proxy.newProxyInstance(
                Artifact.class.getClassLoader(),
                new Class<?>[] { Artifact.class },
                (proxy, method, args) -> switch (method.getName()) {
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "toString" -> "ArtifactProxy";
                    default -> null;
                });
    }
}
