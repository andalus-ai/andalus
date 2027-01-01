package tech.kayys.andalus.execution.core.checkpoint;

import tech.kayys.andalus.execution.checkpoint.CheckpointDraft;
import tech.kayys.andalus.execution.checkpoint.CheckpointIntegrity;
import tech.kayys.andalus.execution.checkpoint.CheckpointManifest;
import tech.kayys.andalus.execution.checkpoint.CheckpointStore;
import tech.kayys.andalus.execution.checkpoint.ExecutionCheckpoint;
import tech.kayys.andalus.execution.checkpoint.SequencedCheckpointStore;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Process-local checkpoint store for development and tests.
 * This implementation does not provide crash durability.
 */
public class InMemoryExecutionCheckpointStore implements SequencedCheckpointStore {

    private final Map<String, ExecutionCheckpoint> byId = new ConcurrentHashMap<>();
    private final Map<String, List<ExecutionCheckpoint>> byExecution = new ConcurrentHashMap<>();
    private final Map<TenantCheckpointKey, ExecutionCheckpoint> tenantById = new ConcurrentHashMap<>();
    private final Map<TenantExecutionKey, List<ExecutionCheckpoint>> tenantByExecution = new ConcurrentHashMap<>();

    private record TenantCheckpointKey(String tenantId, String checkpointId) {}
    private record TenantExecutionKey(String tenantId, String executionId) {}

    /**
     * Tenant-scoped REST/storage path. The tenant is part of both lookup keys,
     * so identical execution and checkpoint IDs in different tenants remain isolated.
     */
    @Override
    public void save(String tenantId, ExecutionCheckpoint checkpoint) {
        requireTenant(tenantId);
        Objects.requireNonNull(checkpoint, "checkpoint cannot be null");

        TenantExecutionKey executionKey = new TenantExecutionKey(tenantId, checkpoint.executionId());
        TenantCheckpointKey checkpointKey = new TenantCheckpointKey(tenantId, checkpoint.checkpointId());
        List<ExecutionCheckpoint> history = tenantByExecution.computeIfAbsent(
                executionKey, ignored -> Collections.synchronizedList(new ArrayList<>()));

        synchronized (history) {
            if (!history.isEmpty()) {
                ExecutionCheckpoint latest = history.get(history.size() - 1);
                if (checkpoint.sequence() <= latest.sequence()) {
                    throw new IllegalArgumentException(
                            "Checkpoint sequence " + checkpoint.sequence()
                                    + " must be greater than previous " + latest.sequence());
                }
            }

            ExecutionCheckpoint existing = tenantById.putIfAbsent(checkpointKey, checkpoint);
            if (existing != null) {
                throw new IllegalArgumentException(
                        "Checkpoint ID already exists for tenant: " + checkpoint.checkpointId());
            }
            history.add(checkpoint);
        }
    }

    @Override
    public Optional<ExecutionCheckpoint> get(String tenantId, String checkpointId) {
        requireTenant(tenantId);
        if (checkpointId == null || checkpointId.isBlank()) {
            return Optional.empty();
        }
        ExecutionCheckpoint checkpoint = tenantById.get(new TenantCheckpointKey(tenantId, checkpointId));
        if (checkpoint == null) {
            return Optional.empty();
        }
        List<ExecutionCheckpoint> history = tenantByExecution.get(
                new TenantExecutionKey(tenantId, checkpoint.executionId()));
        if (history == null) {
            return Optional.empty();
        }
        synchronized (history) {
            return history.stream()
                    .filter(candidate -> candidate.checkpointId().equals(checkpointId))
                    .findFirst();
        }
    }

    @Override
    public Optional<ExecutionCheckpoint> getLatest(String tenantId, String executionId) {
        requireTenant(tenantId);
        if (executionId == null || executionId.isBlank()) {
            return Optional.empty();
        }
        List<ExecutionCheckpoint> history = tenantByExecution.get(new TenantExecutionKey(tenantId, executionId));
        if (history == null) {
            return Optional.empty();
        }
        synchronized (history) {
            return history.isEmpty() ? Optional.empty() : Optional.of(history.get(history.size() - 1));
        }
    }

    @Override
    public List<ExecutionCheckpoint> list(String tenantId, String executionId) {
        requireTenant(tenantId);
        if (executionId == null || executionId.isBlank()) {
            return List.of();
        }
        List<ExecutionCheckpoint> history = tenantByExecution.get(new TenantExecutionKey(tenantId, executionId));
        if (history == null) {
            return List.of();
        }
        synchronized (history) {
            return List.copyOf(history);
        }
    }

    private static void requireTenant(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("tenantId must not be blank");
        }
    }

    /**
     * Compatibility path for callers that already provide a sequence.
     * New lifecycle integrations should prefer {@link #append(CheckpointDraft)}.
     */
    @Override
    public void save(ExecutionCheckpoint checkpoint) {
        Objects.requireNonNull(checkpoint, "checkpoint cannot be null");

        List<ExecutionCheckpoint> history = byExecution.computeIfAbsent(
                checkpoint.executionId(), ignored -> new ArrayList<>());

        synchronized (history) {
            if (!history.isEmpty()) {
                ExecutionCheckpoint latest = history.get(history.size() - 1);
                if (checkpoint.sequence() <= latest.sequence()) {
                    throw new IllegalArgumentException(
                            "Checkpoint sequence " + checkpoint.sequence()
                                    + " must be greater than previous " + latest.sequence());
                }
            }

            ExecutionCheckpoint existing = byId.putIfAbsent(checkpoint.checkpointId(), checkpoint);
            if (existing != null) {
                throw new IllegalArgumentException(
                        "Checkpoint ID already exists: " + checkpoint.checkpointId());
            }

            history.add(checkpoint);
        }
    }

    /**
     * Allocates the next sequence and publishes the checkpoint under the same
     * per-execution monitor. Replaying identical content with the same ID is
     * idempotent; reusing the ID for different content is rejected.
     */
    @Override
    public ExecutionCheckpoint append(CheckpointDraft draft) {
        Objects.requireNonNull(draft, "draft cannot be null");

        List<ExecutionCheckpoint> history = byExecution.computeIfAbsent(
                draft.executionId(), ignored -> new ArrayList<>());

        synchronized (history) {
            ExecutionCheckpoint existing = byId.get(draft.checkpointId());
            if (existing != null) {
                if (sameContent(existing, draft)) {
                    return existing;
                }
                throw new IllegalArgumentException(
                        "Checkpoint ID already exists with different content: " + draft.checkpointId());
            }

            long sequence = history.isEmpty()
                    ? 1L
                    : Math.addExact(history.get(history.size() - 1).sequence(), 1L);
            byte[] payload = draft.payload();
            CheckpointManifest manifest = new CheckpointManifest(
                    draft.checkpointId(),
                    sequence,
                    draft.stateKeys(),
                    draft.artifactIds(),
                    draft.externalResourceUris(),
                    CheckpointIntegrity.sha256(payload),
                    draft.timestamp(),
                    draft.metadata());
            ExecutionCheckpoint checkpoint = new ExecutionCheckpoint(
                    draft.checkpointId(),
                    draft.executionId(),
                    draft.attemptId(),
                    sequence,
                    payload,
                    manifest,
                    draft.timestamp(),
                    draft.metadata());

            // Reuse the compatibility commit path while holding the same
            // monitor; Java monitors are reentrant.
            save(checkpoint);
            return checkpoint;
        }
    }

    private boolean sameContent(ExecutionCheckpoint existing, CheckpointDraft draft) {
        return existing.executionId().equals(draft.executionId())
                && existing.attemptId().equals(draft.attemptId())
                && Arrays.equals(existing.payload(), draft.payload())
                && existing.timestamp().equals(draft.timestamp())
                && existing.metadata().equals(draft.metadata())
                && existing.manifest().stateKeys().equals(draft.stateKeys())
                && existing.manifest().artifactIds().equals(draft.artifactIds())
                && existing.manifest().externalResourceUris().equals(draft.externalResourceUris());
    }

    @Override
    public Optional<ExecutionCheckpoint> get(String checkpointId) {
        ExecutionCheckpoint checkpoint = byId.get(checkpointId);
        if (checkpoint == null) {
            return Optional.empty();
        }
        List<ExecutionCheckpoint> history = byExecution.get(checkpoint.executionId());
        if (history == null) {
            return Optional.empty();
        }
        synchronized (history) {
            return history.stream()
                    .filter(candidate -> candidate.checkpointId().equals(checkpointId))
                    .findFirst();
        }
    }

    @Override
    public Optional<ExecutionCheckpoint> getLatest(String executionId) {
        List<ExecutionCheckpoint> history = byExecution.get(executionId);
        if (history == null) {
            return Optional.empty();
        }
        synchronized (history) {
            return history.isEmpty() ? Optional.empty() : Optional.of(history.get(history.size() - 1));
        }
    }

    @Override
    public List<ExecutionCheckpoint> list(String executionId) {
        List<ExecutionCheckpoint> history = byExecution.get(executionId);
        if (history == null) {
            return List.of();
        }
        synchronized (history) {
            return List.copyOf(history);
        }
    }

    private record TenantExecutionKey(String tenantId, String executionId) {}
    private record TenantCheckpointKey(String tenantId, String checkpointId) {}

    private final Map<TenantCheckpointKey, ExecutionCheckpoint> tenantById = new ConcurrentHashMap<>();
    private final Map<TenantExecutionKey, List<ExecutionCheckpoint>> tenantByExecution = new ConcurrentHashMap<>();

    @Override
    public void save(String tenantId, ExecutionCheckpoint checkpoint) {
        requireTenantId(tenantId);
        Objects.requireNonNull(checkpoint, "checkpoint cannot be null");
        TenantExecutionKey executionKey = new TenantExecutionKey(tenantId, checkpoint.executionId());
        TenantCheckpointKey checkpointKey = new TenantCheckpointKey(tenantId, checkpoint.checkpointId());
        List<ExecutionCheckpoint> history = tenantByExecution.computeIfAbsent(
                executionKey, ignored -> new ArrayList<>());
        synchronized (history) {
            if (!history.isEmpty()) {
                ExecutionCheckpoint latest = history.get(history.size() - 1);
                if (checkpoint.sequence() <= latest.sequence()) {
                    throw new IllegalArgumentException("Checkpoint sequence must be greater than previous sequence");
                }
            }
            ExecutionCheckpoint existing = tenantById.putIfAbsent(checkpointKey, checkpoint);
            if (existing != null) {
                throw new IllegalArgumentException("Checkpoint ID already exists for tenant");
            }
            history.add(checkpoint);
        }
    }

    @Override
    public Optional<ExecutionCheckpoint> get(String tenantId, String checkpointId) {
        requireTenantId(tenantId);
        if (checkpointId == null || checkpointId.isBlank()) {
            return Optional.empty();
        }
        ExecutionCheckpoint checkpoint = tenantById.get(new TenantCheckpointKey(tenantId, checkpointId));
        if (checkpoint == null) {
            return Optional.empty();
        }
        List<ExecutionCheckpoint> history = tenantByExecution.get(
                new TenantExecutionKey(tenantId, checkpoint.executionId()));
        if (history == null) {
            return Optional.empty();
        }
        synchronized (history) {
            return history.stream()
                    .filter(candidate -> candidate.checkpointId().equals(checkpointId))
                    .findFirst();
        }
    }

    @Override
    public Optional<ExecutionCheckpoint> getLatest(String tenantId, String executionId) {
        requireTenantId(tenantId);
        if (executionId == null || executionId.isBlank()) {
            return Optional.empty();
        }
        List<ExecutionCheckpoint> history = tenantByExecution.get(new TenantExecutionKey(tenantId, executionId));
        if (history == null) {
            return Optional.empty();
        }
        synchronized (history) {
            return history.isEmpty() ? Optional.empty() : Optional.of(history.get(history.size() - 1));
        }
    }

    @Override
    public List<ExecutionCheckpoint> list(String tenantId, String executionId) {
        requireTenantId(tenantId);
        if (executionId == null || executionId.isBlank()) {
            return List.of();
        }
        List<ExecutionCheckpoint> history = tenantByExecution.get(new TenantExecutionKey(tenantId, executionId));
        if (history == null) {
            return List.of();
        }
        synchronized (history) {
            return List.copyOf(history);
        }
    }

    private static void requireTenantId(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("tenantId must not be blank");
        }
    }

}
