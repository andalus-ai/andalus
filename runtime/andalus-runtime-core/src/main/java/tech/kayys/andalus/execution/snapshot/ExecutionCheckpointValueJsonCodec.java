package tech.kayys.andalus.execution.snapshot;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializerProvider;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.module.SimpleModule;
import com.fasterxml.jackson.databind.ser.std.StdSerializer;
import com.fasterxml.jackson.databind.deser.std.StdDeserializer;
import java.io.IOException;
import java.util.Objects;
import tech.kayys.andalus.execution.snapshot.CheckpointValueCodec.CheckpointValue;

/**
 * JSON codec for the complete persistence DTO graph.
 *
 * <p>CheckpointValue is encoded with explicit tags by CheckpointValueJsonCodec;
 * all other fields are ordinary versioned records. No polymorphic default typing
 * or persisted Java class names are enabled.</p>
 */
public final class ExecutionCheckpointValueJsonCodec {
    private final ObjectMapper mapper;

    public ExecutionCheckpointValueJsonCodec(ObjectMapper objectMapper) {
        Objects.requireNonNull(objectMapper, "objectMapper");
        CheckpointValueJsonCodec values = new CheckpointValueJsonCodec(objectMapper);
        ObjectMapper configured = objectMapper.copy();
        SimpleModule module = new SimpleModule("andalus-checkpoint-value-wire-format");
        module.addSerializer(CheckpointValue.class, new StdSerializer<>(CheckpointValue.class) {
            @Override
            public void serialize(CheckpointValue value, JsonGenerator generator,
                                  SerializerProvider provider) throws IOException {
                JsonNode tagged = objectMapper.readTree(values.encode(value));
                generator.writeTree(tagged);
            }
        });
        module.addDeserializer(CheckpointValue.class, new StdDeserializer<>(CheckpointValue.class) {
            @Override
            public CheckpointValue deserialize(JsonParser parser,
                                               DeserializationContext context) throws IOException {
                JsonNode tagged = parser.getCodec().readTree(parser);
                return values.decode(tagged.toString());
            }
        });
        configured.registerModule(module);
        this.mapper = configured;
    }

    public String encode(ExecutionCheckpointEnvelopeCodec.ExecutionCheckpointValue value) {
        Objects.requireNonNull(value, "value");
        try {
            return mapper.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("Unable to encode execution checkpoint DTO", exception);
        }
    }

    public ExecutionCheckpointEnvelopeCodec.ExecutionCheckpointValue decode(String json) {
        Objects.requireNonNull(json, "json");
        try {
            return mapper.readValue(json, ExecutionCheckpointEnvelopeCodec.ExecutionCheckpointValue.class);
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("Unable to decode execution checkpoint DTO", exception);
        }
    }
}
