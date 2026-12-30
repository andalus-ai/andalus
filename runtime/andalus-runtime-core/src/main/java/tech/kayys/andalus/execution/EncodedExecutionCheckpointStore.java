package tech.kayys.andalus.execution;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import tech.kayys.andalus.execution.snapshot.ExecutionCheckpointEnvelopeCodec;

/**
 * Adapts the domain lifecycle store to a persistence repository containing
 * only explicit, versioned checkpoint DTOs.
 *
 * <p>This keeps persistence implementations independent of live AgentContext
 * object graphs and prevents Java serialization from becoming a storage format.</p>
 */
public final class EncodedExecutionCheckpointStore implements ExecutionCheckpointStore {
    private final ExecutionCheckpointValueStore values;
    private final ExecutionCheckpointEnvelopeCodec codec;

    public EncodedExecutionCheckpointStore(
            ExecutionCheckpointValueStore values,
            ExecutionCheckpointEnvelopeCodec codec) {
        this.values = Objects.requireNonNull(values, "values");
        this.codec = Objects.requireNonNull(codec, "codec");
    }

    @Override
    public void save(ExecutionCheckpoint checkpoint) {
        values.save(codec.encode(Objects.requireNonNull(checkpoint, "checkpoint")));
    }

    @Override
    public void save(String tenantId, ExecutionCheckpoint checkpoint) {
        Objects.requireNonNull(checkpoint, "checkpoint");
        verifyTenant(tenantId, checkpoint);
        values.save(tenantId, codec.encode(checkpoint));
    }

    @Override
    public Optional<ExecutionCheckpoint> load(String executionId) {
        return values.loadLatest(executionId).map(codec::decode);
    }

    @Override
    public Optional<ExecutionCheckpoint> load(String tenantId, String executionId) {
        return values.loadLatest(tenantId, executionId).map(codec::decode)
                .map(checkpoint -> verifyTenant(tenantId, checkpoint));
    }

    @Override
    public Optional<ExecutionCheckpoint> load(
            String executionId, ExecutionCheckpointId checkpointId) {
        Objects.requireNonNull(checkpointId, "checkpointId");
        return values.load(executionId, checkpointId.value()).map(codec::decode);
    }

    @Override
    public Optional<ExecutionCheckpoint> load(
            String tenantId, String executionId, ExecutionCheckpointId checkpointId) {
        Objects.requireNonNull(checkpointId, "checkpointId");
        return values.load(tenantId, executionId, checkpointId.value()).map(codec::decode)
                .map(checkpoint -> verifyTenant(tenantId, checkpoint));
    }

    @Override
    public List<ExecutionCheckpoint> history(String executionId) {
        return values.history(executionId).stream().map(codec::decode).toList();
    }

    @Override
    public List<ExecutionCheckpoint> history(String tenantId, String executionId) {
        return values.history(tenantId, executionId).stream().map(codec::decode)
                .map(checkpoint -> verifyTenant(tenantId, checkpoint)).toList();
    }

    @Override
    public void delete(String executionId) {
        values.delete(executionId);
    }

    @Override
    public void delete(String tenantId, String executionId) {
        values.delete(tenantId, executionId);
    }

    private static ExecutionCheckpoint verifyTenant(String tenantId, ExecutionCheckpoint checkpoint) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("tenantId cannot be blank");
        }
        if (!ExecutionCheckpointStore.LEGACY_TENANT_ID.equals(tenantId)
                && (checkpoint.context() == null
                    || !Objects.equals(tenantId, checkpoint.context().tenantId()))) {
            throw new SecurityException("Checkpoint AgentContext tenant does not match storage tenant scope");
        }
        return checkpoint;
    }

}
