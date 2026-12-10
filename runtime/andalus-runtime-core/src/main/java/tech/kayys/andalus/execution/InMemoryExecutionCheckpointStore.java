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

    private final Map<String, List<ExecutionCheckpoint>> checkpoints =
        new ConcurrentHashMap<>();

    @Override
    public void save(ExecutionCheckpoint checkpoint) {
        Objects.requireNonNull(checkpoint, "checkpoint");

        // Compute serializes save/delete for this execution key. Mutating the
        // history inside that boundary prevents a writer from appending to a
        // list that delete has already detached from the map.
        checkpoints.compute(checkpoint.executionId(), (executionId, existing) -> {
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
        List<ExecutionCheckpoint> history = checkpoints.get(executionId);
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
        List<ExecutionCheckpoint> history = checkpoints.get(executionId);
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
        List<ExecutionCheckpoint> history = checkpoints.get(executionId);
        if (history == null) {
            return Collections.emptyList();
        }

        synchronized (history) {
            return List.copyOf(history);
        }
    }

    @Override
    public void delete(String executionId) {
        // ConcurrentHashMap.compute and save's compute use the same per-key
        // serialization boundary, so delete cannot race with a detached writer.
        checkpoints.computeIfPresent(executionId, (ignored, history) -> null);
    }
}
