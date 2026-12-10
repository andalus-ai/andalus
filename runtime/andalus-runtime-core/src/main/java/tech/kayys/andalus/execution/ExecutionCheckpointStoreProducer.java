package tech.kayys.andalus.execution;

import io.quarkus.arc.properties.IfBuildProperty;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;
import java.util.Objects;
import tech.kayys.andalus.execution.snapshot.AgentContextCheckpointCodec;
import tech.kayys.andalus.execution.snapshot.AgentMessageCheckpointCodec;
import tech.kayys.andalus.execution.snapshot.ArtifactCheckpointCodec;
import tech.kayys.andalus.execution.snapshot.CheckpointValueCodec;
import tech.kayys.andalus.execution.snapshot.ContextDataCheckpointCodec;
import tech.kayys.andalus.execution.snapshot.ExecutionCheckpointEnvelopeCodec;
import tech.kayys.andalus.execution.snapshot.OutputResultCheckpointCodec;

/**
 * Selects the durable Runtime checkpoint adapter only when the host explicitly
 * opts into PostgreSQL. The in-memory store remains the default for embedded and
 * test deployments.
 */
@ApplicationScoped
public class ExecutionCheckpointStoreProducer {

    @Produces
    @ApplicationScoped
    @IfBuildProperty(name = "andalus.execution.checkpoint-store", stringValue = "postgres")
    public ExecutionCheckpointStore postgresExecutionCheckpointStore(ExecutionCheckpointValueStore values) {
        Objects.requireNonNull(values, "values");
        return new EncodedExecutionCheckpointStore(values, createEnvelopeCodec());
    }

    static ExecutionCheckpointEnvelopeCodec createEnvelopeCodec() {
        CheckpointValueCodec values = new CheckpointValueCodec();
        ArtifactCheckpointCodec artifacts = new ArtifactCheckpointCodec(values);
        AgentContextCheckpointCodec contexts = new AgentContextCheckpointCodec(
                values,
                artifacts,
                new AgentMessageCheckpointCodec(values, artifacts),
                new ContextDataCheckpointCodec(values),
                new OutputResultCheckpointCodec(values, artifacts));
        return new ExecutionCheckpointEnvelopeCodec(contexts, values);
    }
}
