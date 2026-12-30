package tech.kayys.andalus.execution;

import jakarta.enterprise.context.ApplicationScoped;
import io.quarkus.arc.DefaultBean;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory lifecycle checkpoint implementation.
 *
 * <p>This implementation is suitable for standalone/community mode and tests.
 * It is process-local and does not provide crash durability; server deployments
 * that require recovery across restarts must provide a persistent implementation.</p>
 */
@ApplicationScoped
@DefaultBean
public class InMemoryExecutionCheckpointStore
    implements ExecutionCheckpointStore {

    private record Key(String tenantId, String executionId) { }

    private final Map<Key, List<ExecutionCheckpoint>> checkpoints =
        new ConcurrentHashMap<>();

    @Override
    public void save(ExecutionCheckpoint checkpoint) {
        save(LEGACY_TENANT_ID, checkpoint);
    }

    @Override
    public void save(String tenantId, ExecutionCheckpoint checkpoint) {
        Objects.requireNonNull(checkpoint, "checkpoint");
        Key key = key(tenantId, checkpoint.executionId());
        if (!LEGACY_TENANT_ID.equals(tenantId)
                && (checkpoint.context() == null
                    || !Objects.equals(tenantId, checkpoint.context().tenantId()))) {
            throw new SecurityException("Checkpoint AgentContext tenant does not match storage tenant scope");
        }

        // Compute serializes save/delete for this execution key. Mutating the
        // history inside that boundary prevents a writer from appending to a
        // list that delete has already detached from the map.
        checkpoints.compute(key, (executionId, existing) -> {
            List<ExecutionCheckpoint> history = existing != null
                ? existing
                : new ArrayList<>();

            synchronized (history) {
                boolean duplicateId = history.stream()
                    .anyMatch(item -> item.checkpointId().equals(checkpoint.checkpointId()));
                if (duplicateId) {
                    throw new IllegalStateException(
                        "Checkpoint ID already exists for execution " + checkpoint.executionId()
                    );
                }
                history.add(checkpoint);
            }
            return history;
        });
    }

    @Override
    public Optional<ExecutionCheckpoint> load(String executionId) {
        return load(LEGACY_TENANT_ID, executionId);
    }

    @Override
    public Optional<ExecutionCheckpoint> load(String tenantId, String executionId) {
        List<ExecutionCheckpoint> history = checkpoints.get(key(tenantId, executionId));
        if (history == null) {
            return Optional.empty();
        }

        synchronized (history) {
            return history.isEmpty()
                ? Optional.empty()
                : Optional.of(history.get(history.size() - 1));
        }
    }

    @Override
    public Optional<ExecutionCheckpoint> load(
        String executionId,
        ExecutionCheckpointId checkpointId
    ) {
        return load(LEGACY_TENANT_ID, executionId, checkpointId);
    }

    @Override
    public Optional<ExecutionCheckpoint> load(
        String tenantId, String executionId, ExecutionCheckpointId checkpointId
    ) {
        List<ExecutionCheckpoint> history = checkpoints.get(key(tenantId, executionId));
        if (history == null) {
            return Optional.empty();
        }

        synchronized (history) {
            return history.stream()
                .filter(checkpoint -> checkpoint.checkpointId().equals(checkpointId))
                .findFirst();
        }
    }

    @Override
    public List<ExecutionCheckpoint> history(String executionId) {
        return history(LEGACY_TENANT_ID, executionId);
    }

    @Override
    public List<ExecutionCheckpoint> history(String tenantId, String executionId) {
        List<ExecutionCheckpoint> history = checkpoints.get(key(tenantId, executionId));
        if (history == null) {
            return Collections.emptyList();
        }

        synchronized (history) {
            return List.copyOf(history);
        }
    }

    @Override
    public void delete(String executionId) {
        delete(LEGACY_TENANT_ID, executionId);
    }

    @Override
    public void delete(String tenantId, String executionId) {
        Key key = key(tenantId, executionId);
        // Serialize delete with save on the same composite key.
        checkpoints.computeIfPresent(key, (ignored, history) -> null);
    }

    private static Key key(String tenantId, String executionId) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("tenantId cannot be blank");
        }
        if (executionId == null || executionId.isBlank()) {
            throw new IllegalArgumentException("executionId cannot be blank");
        }
        return new Key(tenantId, executionId);
    }
}
