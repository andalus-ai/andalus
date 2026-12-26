package tech.kayys.andalus.execution;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import tech.kayys.andalus.execution.snapshot.CheckpointValueCodec;
import tech.kayys.andalus.provider.ChatMessage;
import tech.kayys.andalus.resource.ContentPart;

/**
 * Explicit, versioned representation of the provider-neutral conversation
 * transcript used by a ReAct execution.
 *
 * <p>This type deliberately supports only content variants that can be
 * represented without retaining framework objects. Image artifacts are
 * rejected until a durable, tenant-authorized artifact reference contract is
 * available. Callers must not silently omit unsupported content.</p>
 */
public record ConversationSnapshot(int schemaVersion, List<Message> messages) {

    public static final int SCHEMA_VERSION = 1;
    private static final int MAX_MESSAGES = 10_000;
    private static final int MAX_PARTS_PER_MESSAGE = 256;
    private static final int MAX_TEXT_LENGTH = 4 * 1024 * 1024;
    private static final CheckpointValueCodec VALUE_CODEC = new CheckpointValueCodec();

    public ConversationSnapshot {
        if (schemaVersion != SCHEMA_VERSION) {
            throw new IllegalArgumentException("Unsupported conversation snapshot schema: " + schemaVersion);
        }
        Objects.requireNonNull(messages, "messages");
        if (messages.size() > MAX_MESSAGES) {
            throw new IllegalArgumentException("Conversation exceeds maximum message count");
        }
        messages = List.copyOf(messages);
    }

    /** Captures the exact ordered history without dropping unsupported content. */
    public static ConversationSnapshot capture(List<ChatMessage> history) {
        Objects.requireNonNull(history, "history");
        if (history.size() > MAX_MESSAGES) {
            throw new IllegalArgumentException("Conversation exceeds maximum message count");
        }
        List<Message> captured = new ArrayList<>(history.size());
        for (int messageIndex = 0; messageIndex < history.size(); messageIndex++) {
            ChatMessage message = Objects.requireNonNull(history.get(messageIndex),
                    "history[" + messageIndex + "]");
            if (message.content == null || message.content.size() > MAX_PARTS_PER_MESSAGE) {
                throw new IllegalArgumentException("Invalid content list at history[" + messageIndex + "]");
            }
            List<Part> parts = new ArrayList<>(message.content.size());
            for (int partIndex = 0; partIndex < message.content.size(); partIndex++) {
                ContentPart part = Objects.requireNonNull(message.content.get(partIndex),
                        "history[" + messageIndex + "].content[" + partIndex + "]");
                String path = "history[" + messageIndex + "].content[" + partIndex + "]";
                if (part instanceof ContentPart.Text text) {
                    parts.add(new TextPart(requireText(text.text(), path + ".text"),
                            immutableMap(text.metadata(), path + ".metadata")));
                } else if (part instanceof ContentPart.ToolUse toolUse) {
                    parts.add(new ToolUsePart(requireText(toolUse.id(), path + ".id"),
                            requireText(toolUse.name(), path + ".name"),
                            immutableMap(toolUse.input(), path + ".input"),
                            immutableMap(toolUse.metadata(), path + ".metadata")));
                } else if (part instanceof ContentPart.ToolResult result) {
                    parts.add(new ToolResultPart(requireText(result.toolUseId(), path + ".toolUseId"),
                            requireText(result.content(), path + ".content"), result.isError(),
                            immutableMap(result.metadata(), path + ".metadata")));
                } else if (part instanceof ContentPart.Image) {
                    throw new IllegalArgumentException(path
                            + " contains an image Artifact; a durable authorized artifact reference is required");
                } else {
                    throw new IllegalArgumentException(path + " contains unsupported content: "
                            + part.getClass().getName());
                }
            }
            captured.add(new Message(message.role, parts));
        }
        return new ConversationSnapshot(SCHEMA_VERSION, captured);
    }

    /** Restores framework messages from the explicit snapshot algebra. */
    public List<ChatMessage> toChatMessages() {
        List<ChatMessage> restored = new ArrayList<>(messages.size());
        for (Message message : messages) {
            List<ContentPart> parts = new ArrayList<>(message.parts().size());
            for (Part part : message.parts()) {
                if (part instanceof TextPart text) {
                    parts.add(new ContentPart.Text(text.text(), text.metadata()));
                } else if (part instanceof ToolUsePart toolUse) {
                    parts.add(new ContentPart.ToolUse(toolUse.id(), toolUse.name(),
                            toolUse.input(), toolUse.metadata()));
                } else if (part instanceof ToolResultPart result) {
                    parts.add(new ContentPart.ToolResult(result.toolUseId(), result.content(),
                            result.isError(), result.metadata()));
                } else {
                    throw new IllegalStateException("Unsupported conversation snapshot part: "
                            + part.getClass().getName());
                }
            }
            restored.add(new ChatMessage(message.role(), parts));
        }
        return List.copyOf(restored);
    }

    /** Converts this snapshot to the allow-listed primitive/map/list value algebra. */
    public Map<String, Object> toMetadataValue() {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("schemaVersion", schemaVersion);
        List<Map<String, Object>> encodedMessages = new ArrayList<>(messages.size());
        for (Message message : messages) {
            Map<String, Object> encodedMessage = new LinkedHashMap<>();
            encodedMessage.put("role", message.role().name());
            List<Map<String, Object>> encodedParts = new ArrayList<>(message.parts().size());
            for (Part part : message.parts()) {
                Map<String, Object> encodedPart = new LinkedHashMap<>();
                if (part instanceof TextPart text) {
                    encodedPart.put("type", "text");
                    encodedPart.put("text", text.text());
                    encodedPart.put("metadata", text.metadata());
                } else if (part instanceof ToolUsePart toolUse) {
                    encodedPart.put("type", "tool_use");
                    encodedPart.put("id", toolUse.id());
                    encodedPart.put("name", toolUse.name());
                    encodedPart.put("input", toolUse.input());
                    encodedPart.put("metadata", toolUse.metadata());
                } else if (part instanceof ToolResultPart result) {
                    encodedPart.put("type", "tool_result");
                    encodedPart.put("toolUseId", result.toolUseId());
                    encodedPart.put("content", result.content());
                    encodedPart.put("isError", result.isError());
                    encodedPart.put("metadata", result.metadata());
                } else {
                    throw new IllegalStateException("Unsupported conversation snapshot part: "
                            + part.getClass().getName());
                }
                encodedParts.add(Map.copyOf(encodedPart));
            }
            encodedMessage.put("parts", List.copyOf(encodedParts));
            encodedMessages.add(Map.copyOf(encodedMessage));
        }
        root.put("messages", List.copyOf(encodedMessages));
        return Map.copyOf(root);
    }

    /** Strictly decodes the versioned primitive/map/list representation. */
    public static ConversationSnapshot fromMetadataValue(Object rawValue) {
        Map<?, ?> root = asMap(rawValue, "conversation");
        long version = asLong(root.get("schemaVersion"), "schemaVersion");
        if (version != SCHEMA_VERSION) {
            throw new IllegalArgumentException("Unsupported conversation snapshot schema: " + version);
        }
        List<?> rawMessages = asList(root.get("messages"), "messages");
        if (rawMessages.size() > MAX_MESSAGES) {
            throw new IllegalArgumentException("Conversation exceeds maximum message count");
        }
        List<Message> messages = new ArrayList<>(rawMessages.size());
        for (int messageIndex = 0; messageIndex < rawMessages.size(); messageIndex++) {
            Map<?, ?> rawMessage = asMap(rawMessages.get(messageIndex), "messages[" + messageIndex + "]");
            ChatMessage.Role role;
            try {
                role = ChatMessage.Role.valueOf(asString(rawMessage.get("role"), "role"));
            } catch (IllegalArgumentException invalidRole) {
                throw new IllegalArgumentException("Invalid conversation role at messages[" + messageIndex + "]",
                        invalidRole);
            }
            List<?> rawParts = asList(rawMessage.get("parts"), "parts");
            if (rawParts.size() > MAX_PARTS_PER_MESSAGE) {
                throw new IllegalArgumentException("Message exceeds maximum content-part count");
            }
            List<Part> parts = new ArrayList<>(rawParts.size());
            for (Object rawPart : rawParts) {
                Map<?, ?> part = asMap(rawPart, "part");
                String type = asString(part.get("type"), "part.type");
                Map<String, Object> metadata = immutableMap(asMap(part.get("metadata"), "part.metadata"),
                        "part.metadata");
                switch (type) {
                    case "text" -> parts.add(new TextPart(
                            requireText(asString(part.get("text"), "part.text"), "part.text"), metadata));
                    case "tool_use" -> parts.add(new ToolUsePart(
                            requireText(asString(part.get("id"), "part.id"), "part.id"),
                            requireText(asString(part.get("name"), "part.name"), "part.name"),
                            immutableMap(asMap(part.get("input"), "part.input"), "part.input"), metadata));
                    case "tool_result" -> parts.add(new ToolResultPart(
                            requireText(asString(part.get("toolUseId"), "part.toolUseId"), "part.toolUseId"),
                            requireText(asString(part.get("content"), "part.content"), "part.content"),
                            asBoolean(part.get("isError"), "part.isError"), metadata));
                    default -> throw new IllegalArgumentException("Unsupported conversation content type: " + type);
                }
            }
            messages.add(new Message(role, parts));
        }
        return new ConversationSnapshot((int) version, messages);
    }

    private static Map<String, Object> immutableMap(Map<?, ?> source, String path) {
        Objects.requireNonNull(source, path);
        Object decoded = VALUE_CODEC.decode(VALUE_CODEC.encode(source));
        if (!(decoded instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException(path + " must contain a string-keyed value map");
        }
        Map<String, Object> copy = new LinkedHashMap<>();
        map.forEach((key, value) -> {
            if (!(key instanceof String text)) {
                throw new IllegalArgumentException(path + " keys must be strings");
            }
            copy.put(text, value);
        });
        return Collections.unmodifiableMap(copy);
    }

    private static String requireText(String value, String path) {
        Objects.requireNonNull(value, path);
        if (value.length() > MAX_TEXT_LENGTH) {
            throw new IllegalArgumentException(path + " exceeds maximum text length");
        }
        return value;
    }

    private static Map<?, ?> asMap(Object value, String field) {
        if (!(value instanceof Map<?, ?> map)) throw new IllegalArgumentException(field + " must be a map");
        return map;
    }

    private static List<?> asList(Object value, String field) {
        if (!(value instanceof List<?> list)) throw new IllegalArgumentException(field + " must be a list");
        return list;
    }

    private static String asString(Object value, String field) {
        if (!(value instanceof String text)) throw new IllegalArgumentException(field + " must be a string");
        return text;
    }

    private static long asLong(Object value, String field) {
        if (value instanceof Number number) {
            try {
                return new java.math.BigDecimal(number.toString()).longValueExact();
            } catch (ArithmeticException invalid) {
                throw new IllegalArgumentException(field + " must be an integer", invalid);
            }
        }
        throw new IllegalArgumentException(field + " must be an integer");
    }

    private static boolean asBoolean(Object value, String field) {
        if (!(value instanceof Boolean result)) throw new IllegalArgumentException(field + " must be a boolean");
        return result;
    }

    public record Message(ChatMessage.Role role, List<Part> parts) {
        public Message {
            Objects.requireNonNull(role, "role");
            Objects.requireNonNull(parts, "parts");
            if (parts.size() > MAX_PARTS_PER_MESSAGE) {
                throw new IllegalArgumentException("Message exceeds maximum content-part count");
            }
            parts = List.copyOf(parts);
        }
    }

    public sealed interface Part permits TextPart, ToolUsePart, ToolResultPart { }

    public record TextPart(String text, Map<String, Object> metadata) implements Part {
        public TextPart {
            text = requireText(text, "text");
            metadata = immutableMap(metadata, "metadata");
        }
    }

    public record ToolUsePart(String id, String name, Map<String, Object> input,
            Map<String, Object> metadata) implements Part {
        public ToolUsePart {
            id = requireText(id, "id");
            name = requireText(name, "name");
            input = immutableMap(input, "input");
            metadata = immutableMap(metadata, "metadata");
        }
    }

    public record ToolResultPart(String toolUseId, String content, boolean isError,
            Map<String, Object> metadata) implements Part {
        public ToolResultPart {
            toolUseId = requireText(toolUseId, "toolUseId");
            content = requireText(content, "content");
            metadata = immutableMap(metadata, "metadata");
        }
    }
}
