package tech.kayys.andalus.provider;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

import tech.kayys.andalus.resource.Artifact;
import tech.kayys.andalus.resource.ContentPart;

/**
 * Versioned, provider-neutral snapshot of a conversation transcript.
 *
 * <p>Only an explicit value algebra is stored. Artifact bytes are never copied
 * into a checkpoint: image content requires a durable, tenant-scoped reference.
 * This is a transcript contract, not a ReAct cursor or a resume implementation.</p>
 */
public record ConversationSnapshot(int schemaVersion, List<Message> messages) {
    public static final int CURRENT_SCHEMA_VERSION = 1;
    private static final int MAX_MESSAGES = 10_000;
    private static final int MAX_PARTS = 50_000;
    private static final int MAX_TEXT_CHARS = 1_000_000;
    private static final int MAX_VALUE_DEPTH = 32;

    public ConversationSnapshot {
        if (schemaVersion != CURRENT_SCHEMA_VERSION) {
            throw new IllegalArgumentException("Unsupported conversation snapshot schema: " + schemaVersion);
        }
        Objects.requireNonNull(messages, "messages");
        if (messages.size() > MAX_MESSAGES) throw new IllegalArgumentException("Conversation contains too many messages");
        messages = List.copyOf(messages);
        int partCount = 0;
        for (Message message : messages) {
            partCount += message.parts().size();
            if (partCount > MAX_PARTS) throw new IllegalArgumentException("Conversation contains too many content parts");
        }
    }

    /** Captures exact message/content ordering from provider memory. */
    public static ConversationSnapshot capture(
            List<ChatMessage> history, Function<Artifact, ArtifactReference> artifactReferenceResolver) {
        Objects.requireNonNull(history, "history");
        List<Message> messages = new ArrayList<>(history.size());
        for (ChatMessage message : history) {
            Objects.requireNonNull(message, "history contains a null message");
            Objects.requireNonNull(message.role, "message role");
            Objects.requireNonNull(message.content, "message content");
            List<Part> parts = new ArrayList<>(message.content.size());
            for (ContentPart part : message.content) {
                parts.add(capturePart(Objects.requireNonNull(part, "history contains a null content part"),
                        artifactReferenceResolver));
            }
            Objects.requireNonNull(message.role, "message role");
            messages.add(new Message(message.role == ChatMessage.Role.USER ? Role.USER : Role.ASSISTANT, parts));
        }
        return new ConversationSnapshot(CURRENT_SCHEMA_VERSION, messages);
    }

    /** Restores exact message/content ordering; image references are resolved by the host. */
    public List<ChatMessage> restore(Function<ArtifactReference, Artifact> artifactResolver) {
        List<ChatMessage> restored = new ArrayList<>(messages.size());
        for (Message message : messages) {
            List<ContentPart> parts = new ArrayList<>(message.parts().size());
            for (Part part : message.parts()) parts.add(restorePart(part, artifactResolver));
            restored.add(new ChatMessage(
                    message.role() == Role.USER ? ChatMessage.Role.USER : ChatMessage.Role.ASSISTANT, parts));
        }
        return List.copyOf(restored);
    }

    /** Converts the snapshot to primitive/map/list values accepted by CheckpointValueCodec. */
    public Map<String, Object> toValue() {
        List<Object> encodedMessages = new ArrayList<>(messages.size());
        for (Message message : messages) {
            List<Object> encodedParts = new ArrayList<>(message.parts().size());
            for (Part part : message.parts()) encodedParts.add(encodePart(part));
            encodedMessages.add(Map.of("role", message.role().name(), "parts", List.copyOf(encodedParts)));
        }
        return Map.of("schemaVersion", schemaVersion, "messages", List.copyOf(encodedMessages));
    }

    /** Strictly parses the explicit snapshot value algebra; unknown variants are rejected. */
    public static ConversationSnapshot fromValue(Object value) {
        Map<String, Object> root = objectMap(value, "snapshot");
        requireKeys(root, List.of("schemaVersion", "messages"), "snapshot");
        int version = integer(root.get("schemaVersion"), "snapshot.schemaVersion");
        if (version != CURRENT_SCHEMA_VERSION) throw new IllegalArgumentException("Unsupported conversation snapshot schema: " + version);
        List<?> rawMessages = list(root.get("messages"), "snapshot.messages");
        List<Message> messages = new ArrayList<>(rawMessages.size());
        for (int i = 0; i < rawMessages.size(); i++) {
            String path = "snapshot.messages[" + i + "]";
            Map<String, Object> rawMessage = objectMap(rawMessages.get(i), path);
            requireKeys(rawMessage, List.of("role", "parts"), path);
            Role role = enumValue(Role.class, rawMessage.get("role"), path + ".role");
            List<?> rawParts = list(rawMessage.get("parts"), path + ".parts");
            List<Part> parts = new ArrayList<>(rawParts.size());
            for (int j = 0; j < rawParts.size(); j++) parts.add(decodePart(rawParts.get(j), path + ".parts[" + j + "]"));
            messages.add(new Message(role, parts));
        }
        return new ConversationSnapshot(version, messages);
    }

    private static Part capturePart(ContentPart part, Function<Artifact, ArtifactReference> resolver) {
        Map<String, Object> metadata = safeMap(part.metadata(), "content.metadata");
        if (part instanceof ContentPart.Text text) return new TextPart(text.text(), metadata);
        if (part instanceof ContentPart.Image image) {
            if (resolver == null) throw new IllegalArgumentException("Image content requires a durable artifact reference resolver");
            Artifact artifact = Objects.requireNonNull(image.artifact(), "image artifact");
            return new ImagePart(Objects.requireNonNull(resolver.apply(artifact), "artifact resolver returned null"), metadata);
        }
        if (part instanceof ContentPart.ToolUse toolUse) {
            return new ToolUsePart(toolUse.id(), toolUse.name(), safeMap(toolUse.input(), "toolUse.input"), metadata);
        }
        if (part instanceof ContentPart.ToolResult toolResult) {
            return new ToolResultPart(toolResult.toolUseId(), toolResult.content(), toolResult.isError(), metadata);
        }
        throw new IllegalArgumentException("Unsupported conversation content part: " + part.getClass().getName());
    }

    private static ContentPart restorePart(Part part, Function<ArtifactReference, Artifact> resolver) {
        if (part instanceof TextPart text) return new ContentPart.Text(text.text(), text.metadata());
        if (part instanceof ImagePart image) {
            if (resolver == null) throw new IllegalArgumentException("Image content requires a durable artifact resolver");
            Artifact artifact = Objects.requireNonNull(resolver.apply(image.artifact()), "artifact resolver returned null");
            return new ContentPart.Image(artifact, image.metadata());
        }
        if (part instanceof ToolUsePart toolUse) {
            return new ContentPart.ToolUse(toolUse.id(), toolUse.name(), toolUse.input(), toolUse.metadata());
        }
        if (part instanceof ToolResultPart result) {
            return new ContentPart.ToolResult(result.toolUseId(), result.content(), result.isError(), result.metadata());
        }
        throw new IllegalArgumentException("Unsupported snapshot content part: " + part.getClass().getName());
    }

    private static Map<String, Object> encodePart(Part part) {
        Map<String, Object> encoded = new LinkedHashMap<>();
        encoded.put("metadata", part.metadata());
        if (part instanceof TextPart text) {
            encoded.put("type", "text");
            encoded.put("text", text.text());
        } else if (part instanceof ImagePart image) {
            encoded.put("type", "image");
            encoded.put("artifact", Map.of("tenantId", image.artifact().tenantId(),
                    "artifactId", image.artifact().artifactId(), "sha256", image.artifact().sha256(),
                    "mediaType", image.artifact().mediaType()));
        } else if (part instanceof ToolUsePart toolUse) {
            encoded.put("type", "tool_use");
            encoded.put("id", toolUse.id());
            encoded.put("name", toolUse.name());
            encoded.put("input", toolUse.input());
        } else if (part instanceof ToolResultPart result) {
            encoded.put("type", "tool_result");
            encoded.put("toolUseId", result.toolUseId());
            encoded.put("content", result.content());
            encoded.put("isError", result.isError());
        } else {
            throw new IllegalArgumentException("Unsupported snapshot content part: " + part.getClass().getName());
        }
        return Collections.unmodifiableMap(encoded);
    }

    private static Part decodePart(Object value, String path) {
        Map<String, Object> map = objectMap(value, path);
        String type = string(map.get("type"), path + ".type");
        Map<String, Object> metadata = safeMap(
                objectMap(map.getOrDefault("metadata", Map.of()), path + ".metadata"), path + ".metadata");
        return switch (type) {
            case "text" -> {
                requireKeys(map, List.of("type", "text", "metadata"), path);
                yield new TextPart(string(map.get("text"), path + ".text"), metadata);
            }
            case "image" -> {
                requireKeys(map, List.of("type", "artifact", "metadata"), path);
                Map<String, Object> artifact = objectMap(map.get("artifact"), path + ".artifact");
                requireKeys(artifact, List.of("tenantId", "artifactId", "sha256", "mediaType"), path + ".artifact");
                yield new ImagePart(new ArtifactReference(
                        string(artifact.get("tenantId"), path + ".artifact.tenantId"),
                        string(artifact.get("artifactId"), path + ".artifact.artifactId"),
                        string(artifact.get("sha256"), path + ".artifact.sha256"),
                        string(artifact.get("mediaType"), path + ".artifact.mediaType")), metadata);
            }
            case "tool_use" -> {
                requireKeys(map, List.of("type", "id", "name", "input", "metadata"), path);
                yield new ToolUsePart(string(map.get("id"), path + ".id"), string(map.get("name"), path + ".name"),
                        safeMap(objectMap(map.get("input"), path + ".input"), path + ".input"), metadata);
            }
            case "tool_result" -> {
                requireKeys(map, List.of("type", "toolUseId", "content", "isError", "metadata"), path);
                if (!(map.get("isError") instanceof Boolean isError)) {
                    throw new IllegalArgumentException(path + ".isError must be a boolean");
                }
                yield new ToolResultPart(string(map.get("toolUseId"), path + ".toolUseId"),
                        string(map.get("content"), path + ".content"), isError, metadata);
            }
            default -> throw new IllegalArgumentException("Unknown content part type at " + path + ": " + type);
        };
    }

    private static Map<String, Object> safeMap(Map<String, ?> source, String path) {
        Objects.requireNonNull(source, path);
        @SuppressWarnings("unchecked")
        Map<String, Object> safe = (Map<String, Object>) safeValue(source, path, 0, new IdentityHashMap<>());
        return safe;
    }

    private static Object safeValue(Object value, String path, int depth, IdentityHashMap<Object, Boolean> visiting) {
        if (depth > MAX_VALUE_DEPTH) throw new IllegalArgumentException("Metadata nesting exceeds limit at " + path);
        if (value == null || value instanceof String || value instanceof Boolean || value instanceof BigDecimal
                || value instanceof BigInteger || value instanceof Byte || value instanceof Short
                || value instanceof Integer || value instanceof Long) {
            if (value instanceof String text && text.length() > MAX_TEXT_CHARS) {
                throw new IllegalArgumentException("String exceeds snapshot limit at " + path);
            }
            return value;
        }
        if (value instanceof Float number) {
            if (!Float.isFinite(number)) throw new IllegalArgumentException("Non-finite number at " + path);
            return BigDecimal.valueOf(number.doubleValue());
        }
        if (value instanceof Double number) {
            if (!Double.isFinite(number)) throw new IllegalArgumentException("Non-finite number at " + path);
            return BigDecimal.valueOf(number);
        }
        if (visiting.put(value, Boolean.TRUE) != null) throw new IllegalArgumentException("Cyclic metadata at " + path);
        try {
            if (value instanceof Map<?, ?> map) {
                Map<String, Object> copy = new LinkedHashMap<>();
                for (Map.Entry<?, ?> entry : map.entrySet()) {
                    if (!(entry.getKey() instanceof String key)) throw new IllegalArgumentException("Metadata map key is not a string at " + path);
                    if (isSensitiveKey(key)) {
                        throw new IllegalArgumentException("Credential-like key is not permitted in conversation snapshots at " + path + "." + key);
                    }
                    copy.put(key, safeValue(entry.getValue(), path + "." + key, depth + 1, visiting));
                }
                return Collections.unmodifiableMap(copy);
            }
            if (value instanceof List<?> list) {
                List<Object> copy = new ArrayList<>(list.size());
                for (int i = 0; i < list.size(); i++) copy.add(safeValue(list.get(i), path + "[" + i + "]", depth + 1, visiting));
                return Collections.unmodifiableList(copy);
            }
            throw new IllegalArgumentException("Unsupported metadata value at " + path + ": " + value.getClass().getName());
        } finally {
            visiting.remove(value);
        }
    }

    /**
     * Rejects credential-bearing field names without treating ordinary token
     * accounting fields (for example max_tokens) as credentials.
     *
     * <p>This is a structural guard, not content redaction: free-form text and
     * tool-result strings still require host-side classification/redaction.</p>
     */
    private static boolean isSensitiveKey(String key) {
        String normalized = key.replaceAll("[^A-Za-z0-9]", "").toLowerCase(java.util.Locale.ROOT);
        return normalized.contains("password")
                || normalized.contains("passwd")
                || normalized.contains("passphrase")
                || normalized.contains("secret")
                || normalized.contains("credential")
                || normalized.contains("authorization")
                || normalized.contains("privatekey")
                || normalized.contains("apikey")
                || normalized.contains("accesskey")
                || normalized.contains("accesstoken")
                || normalized.contains("refreshtoken")
                || normalized.contains("idtoken")
                || normalized.contains("bearertoken")
                || normalized.contains("sessioncookie")
                || normalized.contains("signingkey")
                || normalized.contains("encryptionkey");
    }

    private static Map<String, Object> objectMap(Object value, String path) {
        if (!(value instanceof Map<?, ?> raw)) throw new IllegalArgumentException(path + " must be a map");
        Map<String, Object> result = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : raw.entrySet()) {
            if (!(entry.getKey() instanceof String key)) throw new IllegalArgumentException(path + " contains a non-string key");
            result.put(key, entry.getValue());
        }
        return result;
    }

    private static List<?> list(Object value, String path) {
        if (!(value instanceof List<?> result)) throw new IllegalArgumentException(path + " must be a list");
        return result;
    }

    private static String string(Object value, String path) {
        if (!(value instanceof String result)) throw new IllegalArgumentException(path + " must be a string");
        if (result.length() > MAX_TEXT_CHARS) throw new IllegalArgumentException(path + " exceeds snapshot limit");
        return result;
    }

    private static int integer(Object value, String path) {
        if (!(value instanceof Number number)) throw new IllegalArgumentException(path + " must be an integer");
        try {
            return new BigDecimal(number.toString()).intValueExact();
        } catch (ArithmeticException | NumberFormatException invalid) {
            throw new IllegalArgumentException(path + " must be an integer", invalid);
        }
    }

    private static <E extends Enum<E>> E enumValue(Class<E> type, Object value, String path) {
        String name = string(value, path);
        try {
            return Enum.valueOf(type, name);
        } catch (IllegalArgumentException invalid) {
            throw new IllegalArgumentException("Unknown value at " + path + ": " + name, invalid);
        }
    }

    private static void requireKeys(Map<String, Object> map, List<String> required, String path) {
        if (!map.keySet().equals(new java.util.LinkedHashSet<>(required))) {
            throw new IllegalArgumentException(path + " has missing or unknown fields; expected " + required);
        }
    }

    public enum Role { USER, ASSISTANT }

    public sealed interface Part permits TextPart, ImagePart, ToolUsePart, ToolResultPart {
        Map<String, Object> metadata();
    }

    public record Message(Role role, List<Part> parts) {
        public Message {
            Objects.requireNonNull(role, "role");
            Objects.requireNonNull(parts, "parts");
            parts = List.copyOf(parts);
        }
    }

    public record TextPart(String text, Map<String, Object> metadata) implements Part {
        public TextPart {
            validateText(text, "text");
            metadata = safeMap(metadata, "text.metadata");
        }
    }

    public record ImagePart(ArtifactReference artifact, Map<String, Object> metadata) implements Part {
        public ImagePart {
            Objects.requireNonNull(artifact, "artifact");
            metadata = safeMap(metadata, "image.metadata");
        }
    }

    public record ToolUsePart(String id, String name, Map<String, Object> input,
            Map<String, Object> metadata) implements Part {
        public ToolUsePart {
            requireNonBlank(id, "id");
            requireNonBlank(name, "name");
            input = safeMap(input, "toolUse.input");
            metadata = safeMap(metadata, "toolUse.metadata");
        }
    }

    public record ToolResultPart(String toolUseId, String content, boolean isError,
            Map<String, Object> metadata) implements Part {
        public ToolResultPart {
            requireNonBlank(toolUseId, "toolUseId");
            validateText(content, "toolResult.content");
            metadata = safeMap(metadata, "toolResult.metadata");
        }
    }

    /** Host-owned stable locator; the host must enforce tenant authorization on resolution. */
    public record ArtifactReference(String tenantId, String artifactId, String sha256, String mediaType) {
        public ArtifactReference {
            requireNonBlank(tenantId, "tenantId");
            requireNonBlank(artifactId, "artifactId");
            requireNonBlank(sha256, "sha256");
            requireNonBlank(mediaType, "mediaType");
            if (!sha256.matches("[0-9a-fA-F]{64}")) {
                throw new IllegalArgumentException("artifact sha256 must contain 64 hexadecimal characters");
            }
        }
    }

    private static void validateText(String value, String name) {
        Objects.requireNonNull(value, name);
        if (value.length() > MAX_TEXT_CHARS) throw new IllegalArgumentException(name + " exceeds snapshot limit");
    }

    private static void requireNonBlank(String value, String name) {
        Objects.requireNonNull(value, name);
        if (value.isBlank()) throw new IllegalArgumentException(name + " cannot be blank");
        if (value.length() > MAX_TEXT_CHARS) throw new IllegalArgumentException(name + " exceeds snapshot limit");
    }
}
