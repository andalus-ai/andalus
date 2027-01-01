package tech.kayys.andalus.execution;

import tech.kayys.andalus.agent.AgentContext;
import tech.kayys.andalus.agent.AgentResponse;
import tech.kayys.andalus.execution.event.EventLedger;
import tech.kayys.andalus.execution.event.ExecutionEvent;
import tech.kayys.andalus.execution.event.ExecutionEventType;
import tech.kayys.andalus.execution.lifecycle.ExecutionSemantics;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Default implementation of ExecutionStateStore.
 */
public class DefaultExecutionStateStore implements ExecutionStateStore {

    private static final Logger LOG = Logger.getLogger(DefaultExecutionStateStore.class.getName());

    private final CheckpointStore checkpointStore;
    private final EventLedger eventLedger;
    private final ExecutionCheckpointStore executionCheckpointStore;
    private final String tenantId;
    private final ExecutionLifecycleTransaction lifecycleTransaction;
    private final Map<String, Long> lifecycleVersions = new ConcurrentHashMap<>();
    private final Map<String, AgentExecutionState> states = new ConcurrentHashMap<>();
    private final AtomicLong eventSeq = new AtomicLong();
    /** Stable attempt identity shared by checkpoints in the current attempt. */
    private final Map<String, ExecutionAttemptId> attemptIds = new ConcurrentHashMap<>();

    public DefaultExecutionStateStore(CheckpointStore checkpointStore, EventLedger eventLedger) {
        this(checkpointStore, eventLedger, new InMemoryExecutionCheckpointStore(),
                ExecutionCheckpointStore.LEGACY_TENANT_ID);
    }

    public DefaultExecutionStateStore(
            CheckpointStore checkpointStore,
            EventLedger eventLedger,
            ExecutionCheckpointStore executionCheckpointStore) {
        this(checkpointStore, eventLedger, executionCheckpointStore,
                ExecutionCheckpointStore.LEGACY_TENANT_ID, null);
    }

    public DefaultExecutionStateStore(
            CheckpointStore checkpointStore, EventLedger eventLedger,
            ExecutionCheckpointStore executionCheckpointStore, String tenantId) {
        this(checkpointStore, eventLedger, executionCheckpointStore, tenantId, null);
    }

    /**
     * Creates a tenant-scoped state store backed by an optional atomic lifecycle
     * transaction. Existing constructors retain their legacy/in-memory behavior.
     * The transaction must never be attached to the legacy tenant namespace.
     */
    public DefaultExecutionStateStore(
            CheckpointStore checkpointStore, EventLedger eventLedger,
            ExecutionCheckpointStore executionCheckpointStore, String tenantId,
            ExecutionLifecycleTransaction lifecycleTransaction) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("tenantId cannot be blank");
        }
        if (lifecycleTransaction != null
                && (ExecutionCheckpointStore.LEGACY_TENANT_ID.equals(tenantId)
                || EventLedger.LEGACY_TENANT_ID.equals(tenantId))) {
            throw new IllegalArgumentException("Atomic lifecycle persistence requires a trusted, non-legacy tenantId");
        }
        this.checkpointStore = checkpointStore;
        this.eventLedger = eventLedger;
        this.executionCheckpointStore = executionCheckpointStore != null
                ? executionCheckpointStore : new InMemoryExecutionCheckpointStore();
        this.tenantId = tenantId;
        this.lifecycleTransaction = lifecycleTransaction;
    }

    @Override
    public AgentExecutionState get(String executionId) {
        return states.computeIfAbsent(executionId, this::newInitialState);
    }

    /**
     * Hydrates the in-memory lifecycle projection from an already validated
     * persisted checkpoint. Restoration is not a live transition: it emits no
     * lifecycle events and does not re-run transition policy.
     */
    AgentExecutionState restore(ExecutionCheckpoint checkpoint) {
        java.util.Objects.requireNonNull(checkpoint, "checkpoint");
        String executionId = checkpoint.executionId();
        if (lifecycleTransaction != null) {
            java.util.Optional<ExecutionLifecycleRecord> durable = lifecycleTransaction.load(tenantId, executionId);
            if (durable.isPresent()) {
                lifecycleVersions.put(executionId, durable.get().version());
                states.put(executionId, durable.get().state());
                if (checkpoint.attempt() == durable.get().state().attempt()) {
                    attemptIds.put(executionId, checkpoint.attemptId());
                } else {
                    attemptIds.remove(executionId);
                }
                return durable.get().state();
            }
            lifecycleVersions.putIfAbsent(executionId, 0L);
        }
        AgentExecutionState restored = states.compute(executionId, (id, current) -> {
            AgentExecutionState existing = current != null ? current : newInitialState(id);
            ExecutionStateSnapshot snapshot = ExecutionStateSnapshot.fromMetadata(checkpoint.metadata())
                    .orElse(null);
            return new AgentExecutionState(
                    id,
                    checkpoint.status(),
                    checkpoint.phase(),
                    checkpoint.attempt(),
                    checkpoint.iteration(),
                    checkpoint.checkpointId().value(),
                    snapshot != null ? snapshot.lastEventId() : existing.lastEventId(),
                    snapshot != null ? snapshot.modelId() : existing.modelId(),
                    snapshot != null ? snapshot.inputTokens() : existing.inputTokens(),
                    snapshot != null ? snapshot.outputTokens() : existing.outputTokens(),
                    snapshot != null ? snapshot.startedAt() : existing.startedAt(),
                    snapshot != null ? snapshot.updatedAt() : Instant.now(),
                    snapshot != null ? snapshot.deadline() : existing.deadline(),
                    snapshot != null ? snapshot.lastHeartbeatAt() : existing.lastHeartbeatAt(),
                    snapshot != null ? snapshot.idempotencyKey() : existing.idempotencyKey(),
                    snapshot != null ? snapshot.executionSemantics() : existing.executionSemantics());
        });
        attemptIds.put(executionId, checkpoint.attemptId());
        return restored;
    }

    @Override
    public AgentExecutionState transition(String executionId, ExecutionPhase phase, Map<String, Object> metadata) {
        final AgentExecutionState[] result = new AgentExecutionState[1];
        states.compute(executionId, (id, current) -> {
            AgentExecutionState actual = current != null ? current : newInitialState(id);
            AgentExecutionState next = actual.withPhase(phase);
            ExecutionEventType eventType = mapPhaseToEvent(phase);
            if (eventType != null) {
                recordEvent(ExecutionEvent.of(
                        executionId,
                        eventSeq.getAndIncrement(),
                        eventType,
                        phase.name(),
                        metadata != null ? metadata : Map.of()
                ));
            }
            result[0] = next;
            return next;
        });
        return result[0];
    }

    @Override
    public AgentExecutionState transitionStatus(
            String executionId,
            ExecutionStatus expectedCurrent,
            ExecutionStatus newStatus) {

        ExecutionLifecycleRules.requireTransition(executionId, expectedCurrent, newStatus);

        final AgentExecutionState[] result = new AgentExecutionState[1];

        try {
            states.compute(executionId, (id, current) -> {
                AgentExecutionState actual = current != null ? current : newInitialState(id);

                if (actual.status() != expectedCurrent) {
                    throw new InvalidExecutionTransitionException(id, actual.status(), newStatus);
                }

                AgentExecutionState next = copyWithStatus(actual, newStatus);
                // Commit the lifecycle fact before publishing the new local projection.
                // If durable persistence fails, the compute operation leaves the
                // previous state visible instead of reporting an uncommitted transition.
                commitStatusChange(executionId, expectedCurrent, newStatus, next);
                result[0] = next;
                return next;
            });
        } catch (java.util.ConcurrentModificationException staleVersion) {
            refreshLifecycleProjection(executionId);
            throw staleVersion;
        }

        return result[0];
    }

    /**
     * Compatibility wrapper that preserves the historical method signature
     * without bypassing lifecycle validation. The read is intentionally
     * followed by a compare-and-set transition: if another caller changes the
     * state in between, transitionStatus rejects the stale expectation.
     *
     * @deprecated Prefer transitionStatus with an explicit expected status.
     */
    @Override
    @Deprecated(since = "2026.12", forRemoval = false)
    public AgentExecutionState changeStatus(String executionId, ExecutionStatus status) {
        AgentExecutionState current = get(executionId);
        return transitionStatus(executionId, current.status(), status);
    }

    @Override
    public AgentExecutionState incrementAttempt(String executionId) {
        final AgentExecutionState[] result = new AgentExecutionState[1];

        states.compute(executionId, (id, current) -> {
            AgentExecutionState actual = current != null ? current : newInitialState(id);
            AgentExecutionState next = actual.withAttempt(actual.attempt() + 1);
            result[0] = next;
            return next;
        });

        // A retry is a new attempt boundary; the next checkpoint lazily
        // allocates a fresh identity for the incremented attempt ordinal.
        attemptIds.remove(executionId);
        return result[0];
    }

    @Override
    public AgentExecutionState heartbeat(String executionId) {
        final AgentExecutionState[] result = new AgentExecutionState[1];

        states.compute(executionId, (id, current) -> {
            AgentExecutionState actual = current != null ? current : newInitialState(id);
            AgentExecutionState next = actual.heartbeat();
            result[0] = next;
            return next;
        });

        return result[0];
    }

    @Override
    public AgentExecutionState configure(
            String executionId,
            Instant deadline,
            String idempotencyKey,
            ExecutionSemantics semantics) {

        final AgentExecutionState[] result = new AgentExecutionState[1];

        states.compute(executionId, (id, current) -> {
            AgentExecutionState actual = current != null ? current : newInitialState(id);
            AgentExecutionState next = new AgentExecutionState(
                    actual.executionId(),
                    actual.status(),
                    actual.phase(),
                    actual.attempt(),
                    actual.iteration(),
                    actual.checkpointId(),
                    actual.lastEventId(),
                    actual.modelId(),
                    actual.inputTokens(),
                    actual.outputTokens(),
                    actual.startedAt(),
                    Instant.now(),
                    deadline,
                    Instant.now(),
                    idempotencyKey,
                    semantics
            );
            result[0] = next;
            return next;
        });

        return result[0];
    }

    @Override
    public ExecutionCheckpoint checkpoint(String executionId, AgentContext context) {
        return checkpoint(executionId, context, Map.of());
    }

    @Override
    public ExecutionCheckpoint checkpoint(
            String executionId, AgentContext context, Map<String, Object> metadata) {
        AgentExecutionState state = get(executionId);

        ExecutionAttemptId attemptId = attemptIds.compute(executionId, (id, current) -> {
            if (current != null) {
                return current;
            }
            // Restore the attempt identity after process/service reconstruction
            // when the latest persisted checkpoint belongs to this same attempt.
            return executionCheckpointStore.load(tenantId, id)
                    .filter(previous -> previous.attempt() == state.attempt())
                    .map(ExecutionCheckpoint::attemptId)
                    .orElseGet(ExecutionAttemptId::create);
        });

        Map<String, Object> checkpointMetadata = new java.util.LinkedHashMap<>(
                metadata != null ? metadata : Map.of());
        if (checkpointMetadata.containsKey(ExecutionStateSnapshot.METADATA_KEY)) {
            throw new IllegalArgumentException("Checkpoint metadata key is reserved: "
                    + ExecutionStateSnapshot.METADATA_KEY);
        }
        checkpointMetadata.put(ExecutionStateSnapshot.METADATA_KEY,
                ExecutionStateSnapshot.from(state).toMetadataValue());

        ExecutionCheckpoint checkpoint = ExecutionCheckpoint.of(
                executionId,
                state.status(),
                state.phase(),
                state.attempt(),
                attemptId,
                state.iteration(),
                context,
                checkpointMetadata
        );

        if (executionCheckpointStore != null) {
            executionCheckpointStore.save(tenantId, checkpoint);
        }

        states.compute(executionId, (id, current) -> {
            AgentExecutionState actual = current != null ? current : newInitialState(id);
            return new AgentExecutionState(
                    actual.executionId(),
                    actual.status(),
                    actual.phase(),
                    actual.attempt(),
                    actual.iteration(),
                    checkpoint.checkpointId().value(),
                    actual.lastEventId(),
                    actual.modelId(),
                    actual.inputTokens(),
                    actual.outputTokens(),
                    actual.startedAt(),
                    Instant.now(),
                    actual.deadline(),
                    actual.lastHeartbeatAt(),
                    actual.idempotencyKey(),
                    actual.executionSemantics()
            );
        });

        if (eventLedger != null) {
            try {
                recordEvent(ExecutionEvent.of(
                        executionId,
                        eventSeq.getAndIncrement(),
                        ExecutionEventType.CHECKPOINT_CREATED,
                        checkpoint.checkpointId().value(),
                        Map.of("phase", state.phase().name(), "status", state.status().name())
                ));
            } catch (RuntimeException ledgerFailure) {
                // The checkpoint is already committed and its ID is published in
                // the state projection. A secondary audit/metrics sink failure
                // must not make callers treat that committed checkpoint as failed
                // (or skip subsequent compatibility-store writes).
                LOG.log(Level.WARNING,
                        "Checkpoint {0} committed for execution {1}, but event-ledger append failed",
                        new Object[] { checkpoint.checkpointId().value(), executionId });
                LOG.log(Level.FINE, "Checkpoint event-ledger failure", ledgerFailure);
            }
        }

        return checkpoint;
    }


    /**
     * Commits a PAUSED checkpoint before publishing PAUSED to in-process readers.
     * The per-execution map computation serializes this operation with lifecycle
     * transitions in this store instance. A distributed worker lease/fence is
     * still required to exclude another runtime process owning the same execution.
     */
    @Override
    public ExecutionCheckpoint pauseAndCheckpoint(
            String executionId, AgentContext context, Map<String, Object> metadata) {
        java.util.Objects.requireNonNull(context, "context");
        if (lifecycleTransaction != null) {
            throw new UnsupportedOperationException(
                    "pauseAndCheckpoint is unavailable with atomic lifecycle persistence until checkpoint writes "
                            + "participate in the same transaction");
        }
        final ExecutionCheckpoint[] committed = new ExecutionCheckpoint[1];
        final ExecutionStatus[] previousStatus = new ExecutionStatus[1];

        states.compute(executionId, (id, current) -> {
            AgentExecutionState actual = current != null ? current : newInitialState(id);
            ExecutionLifecycleRules.requireTransition(id, actual.status(), ExecutionStatus.PAUSED);
            if (actual.status() != ExecutionStatus.RUNNING) {
                throw new InvalidExecutionTransitionException(id, actual.status(), ExecutionStatus.PAUSED);
            }

            AgentExecutionState paused = copyWithStatus(actual, ExecutionStatus.PAUSED);
            ExecutionAttemptId attemptId = attemptIds.compute(id, (ignored, existing) -> {
                if (existing != null) {
                    return existing;
                }
                return executionCheckpointStore.load(tenantId, id)
                        .filter(previous -> previous.attempt() == paused.attempt())
                        .map(ExecutionCheckpoint::attemptId)
                        .orElseGet(ExecutionAttemptId::create);
            });

            Map<String, Object> checkpointMetadata = new java.util.LinkedHashMap<>(
                    metadata != null ? metadata : Map.of());
            if (checkpointMetadata.containsKey(ExecutionStateSnapshot.METADATA_KEY)) {
                throw new IllegalArgumentException("Checkpoint metadata key is reserved: "
                        + ExecutionStateSnapshot.METADATA_KEY);
            }
            checkpointMetadata.put(ExecutionStateSnapshot.METADATA_KEY,
                    ExecutionStateSnapshot.from(paused).toMetadataValue());

            ExecutionCheckpoint checkpoint = ExecutionCheckpoint.of(
                    id,
                    ExecutionStatus.PAUSED,
                    paused.phase(),
                    paused.attempt(),
                    attemptId,
                    paused.iteration(),
                    context,
                    checkpointMetadata);

            // The authoritative store commit happens before PAUSED is visible
            // through this instance's in-memory state projection.
            executionCheckpointStore.save(tenantId, checkpoint);
            committed[0] = checkpoint;
            previousStatus[0] = actual.status();

            return new AgentExecutionState(
                    paused.executionId(),
                    paused.status(),
                    paused.phase(),
                    paused.attempt(),
                    paused.iteration(),
                    checkpoint.checkpointId().value(),
                    paused.lastEventId(),
                    paused.modelId(),
                    paused.inputTokens(),
                    paused.outputTokens(),
                    paused.startedAt(),
                    Instant.now(),
                    paused.deadline(),
                    paused.lastHeartbeatAt(),
                    paused.idempotencyKey(),
                    paused.executionSemantics());
        });

        try {
            recordStatusChange(executionId, previousStatus[0], ExecutionStatus.PAUSED);
        } catch (RuntimeException ledgerFailure) {
            LOG.log(Level.WARNING,
                    "Pause checkpoint committed for execution {0}, but status event append failed",
                    executionId);
            LOG.log(Level.FINE, "Pause status event-ledger failure", ledgerFailure);
        }
        try {
            eventLedgerRecordCheckpoint(executionId, committed[0]);
        } catch (RuntimeException ledgerFailure) {
            LOG.log(Level.WARNING,
                    "Pause checkpoint committed for execution {0}, but checkpoint event append failed",
                    executionId);
            LOG.log(Level.FINE, "Pause checkpoint event-ledger failure", ledgerFailure);
        }
        return committed[0];
    }

    private void eventLedgerRecordCheckpoint(String executionId, ExecutionCheckpoint checkpoint) {
        if (eventLedger == null || checkpoint == null) {
            return;
        }
        recordEvent(ExecutionEvent.of(
                executionId,
                eventSeq.getAndIncrement(),
                ExecutionEventType.CHECKPOINT_CREATED,
                checkpoint.checkpointId().value(),
                Map.of("phase", checkpoint.phase().name(), "status", checkpoint.status().name())
        ));
    }

    @Override
    public void checkpoint(AgentExecutionState state) {
        // Legacy marker method
    }

    @Override
    public void complete(String executionId, AgentResponse response) {
        try {
            states.compute(executionId, (id, current) -> {
                AgentExecutionState actual = current != null ? current : newInitialState(id);

                // Cancellation or an already committed completion wins over a late
                // asynchronous success callback. Do not emit a second completion event.
                if (actual.status() == ExecutionStatus.CANCELLED
                        || actual.status() == ExecutionStatus.COMPLETED) {
                    return actual;
                }

                ExecutionLifecycleRules.requireTransition(id, actual.status(), ExecutionStatus.COMPLETED);
                AgentExecutionState next = new AgentExecutionState(
                        id,
                        ExecutionStatus.COMPLETED,
                        ExecutionPhase.COMPLETE,
                        actual.attempt(),
                        actual.iteration(),
                        actual.checkpointId(),
                        actual.lastEventId(),
                        actual.modelId(),
                        actual.inputTokens(),
                        actual.outputTokens(),
                        actual.startedAt(),
                        Instant.now(),
                        actual.deadline(),
                        actual.lastHeartbeatAt(),
                        actual.idempotencyKey(),
                        actual.executionSemantics()
                );
                ExecutionEvent completedEvent = ExecutionEvent.of(
                        executionId,
                        eventSeq.getAndIncrement(),
                        ExecutionEventType.EXECUTION_COMPLETED,
                        ExecutionStatus.COMPLETED.name(),
                        Map.of("success", response != null && response.success()));
                if (lifecycleTransaction != null) {
                    commitLifecycleState(executionId, next, completedEvent);
                } else if (eventLedger != null) {
                    recordEvent(completedEvent);
                }
                return next;
            });
        } catch (java.util.ConcurrentModificationException staleVersion) {
            refreshLifecycleProjection(executionId);
            throw staleVersion;
        }

    }

    @Override
    public void fail(String executionId, Throwable error) {
        try {
            states.compute(executionId, (id, current) -> {
                AgentExecutionState actual = current != null ? current : newInitialState(id);

                // A terminal outcome wins. Late provider/tool callbacks must not
                // replace cancellation or successful completion with failure.
                if (actual.status() == ExecutionStatus.CANCELLED
                        || actual.status() == ExecutionStatus.COMPLETED) {
                    return actual;
                }

                // Failure is a live lifecycle transition, not an unconditional
                // state assignment. This keeps it consistent with transitionStatus.
                if (actual.status() == ExecutionStatus.FAILED) {
                    return actual; // idempotent duplicate failure callback
                }
                ExecutionLifecycleRules.requireTransition(id, actual.status(), ExecutionStatus.FAILED);
                AgentExecutionState next = new AgentExecutionState(
                        id,
                        ExecutionStatus.FAILED,
                        ExecutionPhase.COMPLETE,
                        actual.attempt(),
                        actual.iteration(),
                        actual.checkpointId(),
                        actual.lastEventId(),
                        actual.modelId(),
                        actual.inputTokens(),
                        actual.outputTokens(),
                        actual.startedAt(),
                        Instant.now(),
                        actual.deadline(),
                        actual.lastHeartbeatAt(),
                        actual.idempotencyKey(),
                        actual.executionSemantics()
                );
                ExecutionEvent failedEvent = ExecutionEvent.of(
                        executionId,
                        eventSeq.getAndIncrement(),
                        ExecutionEventType.EXECUTION_FAILED,
                        ExecutionStatus.FAILED.name(),
                        Map.of("error", error != null ? error.getMessage() : "unknown"));
                if (lifecycleTransaction != null) {
                    commitLifecycleState(executionId, next, failedEvent);
                } else if (eventLedger != null) {
                    recordEvent(failedEvent);
                }
                return next;
            });
        } catch (java.util.ConcurrentModificationException staleVersion) {
            refreshLifecycleProjection(executionId);
            throw staleVersion;
        }

    }

    /**
     * Hydrates the in-memory projection from the latest lifecycle checkpoint.
     * Fields not represented by ExecutionCheckpoint intentionally retain their
     * documented defaults; they are not inferred from unrelated metadata.
     */
    private AgentExecutionState newInitialState(String executionId) {
        if (lifecycleTransaction != null) {
            java.util.Optional<ExecutionLifecycleRecord> durable = lifecycleTransaction.load(tenantId, executionId);
            if (durable.isPresent()) {
                lifecycleVersions.put(executionId, durable.get().version());
                return durable.get().state();
            }
            lifecycleVersions.putIfAbsent(executionId, 0L);
        }
        return executionCheckpointStore.load(tenantId, executionId)
                .map(checkpoint -> {
                    Instant restoredAt = checkpoint.createdAt();
                    attemptIds.putIfAbsent(executionId, checkpoint.attemptId());
                    ExecutionStateSnapshot snapshot = ExecutionStateSnapshot
                            .fromMetadata(checkpoint.metadata()).orElse(null);
                    return new AgentExecutionState(
                            executionId,
                            checkpoint.status(),
                            checkpoint.phase(),
                            checkpoint.attempt(),
                            checkpoint.iteration(),
                            checkpoint.checkpointId().value(),
                            snapshot != null ? snapshot.lastEventId() : null,
                            snapshot != null ? snapshot.modelId() : null,
                            snapshot != null ? snapshot.inputTokens() : 0,
                            snapshot != null ? snapshot.outputTokens() : 0,
                            snapshot != null ? snapshot.startedAt() : restoredAt,
                            snapshot != null ? snapshot.updatedAt() : restoredAt,
                            snapshot != null ? snapshot.deadline() : null,
                            snapshot != null ? snapshot.lastHeartbeatAt() : restoredAt,
                            snapshot != null ? snapshot.idempotencyKey() : null,
                            snapshot != null ? snapshot.executionSemantics() : ExecutionSemantics.AT_LEAST_ONCE
                    );
                })
                .orElseGet(() -> {
                    Instant now = Instant.now();
                    return new AgentExecutionState(
                            executionId,
                            ExecutionStatus.PENDING,
                            ExecutionPhase.INPUT,
                            0,
                            0,
                            null,
                            null,
                            null,
                            0,
                            0,
                            now,
                            now,
                            null,
                            now,
                            null,
                            ExecutionSemantics.AT_LEAST_ONCE
                    );
                });
    }

    private AgentExecutionState copyWithStatus(AgentExecutionState state, ExecutionStatus status) {
        return new AgentExecutionState(
                state.executionId(),
                status,
                state.phase(),
                state.attempt(),
                state.iteration(),
                state.checkpointId(),
                state.lastEventId(),
                state.modelId(),
                state.inputTokens(),
                state.outputTokens(),
                state.startedAt(),
                Instant.now(),
                state.deadline(),
                Instant.now(),
                state.idempotencyKey(),
                state.executionSemantics()
        );
    }

    private void commitStatusChange(
            String executionId, ExecutionStatus from, ExecutionStatus to, AgentExecutionState nextState) {
        if (from == to) {
            return;
        }
        ExecutionEventType eventType = statusEventType(from, to);
        if (eventType == null) {
            if (lifecycleTransaction != null) {
                throw new UnsupportedOperationException(
                        "No durable lifecycle event mapping exists for status " + to);
            }
            return;
        }
        ExecutionEvent event = ExecutionEvent.of(
                executionId,
                eventSeq.getAndIncrement(),
                eventType,
                to.name(),
                Map.of("from", from != null ? from.name() : "null", "to", to.name()));
        if (lifecycleTransaction != null) {
            commitLifecycleState(executionId, nextState, event);
        } else {
            recordEvent(event);
        }
    }

    private void recordStatusChange(String executionId, ExecutionStatus from, ExecutionStatus to) {
        if (eventLedger == null || from == to) {
            return;
        }
        ExecutionEventType eventType = statusEventType(from, to);
        if (eventType != null) {
            recordEvent(ExecutionEvent.of(
                    executionId,
                    eventSeq.getAndIncrement(),
                    eventType,
                    to.name(),
                    Map.of("from", from != null ? from.name() : "null", "to", to.name())));
        }
    }

    private ExecutionEventType statusEventType(ExecutionStatus from, ExecutionStatus to) {
        return switch (to) {
            case RUNNING -> (from == ExecutionStatus.PAUSED)
                    ? ExecutionEventType.EXECUTION_RESUMED
                    : ExecutionEventType.EXECUTION_STARTED;
            case PAUSED -> ExecutionEventType.EXECUTION_PAUSED;
            case COMPLETED -> ExecutionEventType.EXECUTION_COMPLETED;
            case FAILED, ERROR, TIMEOUT -> ExecutionEventType.EXECUTION_FAILED;
            case CANCELLED -> ExecutionEventType.EXECUTION_CANCELLED;
            default -> null;
        };
    }

    private void refreshLifecycleProjection(String executionId) {
        if (lifecycleTransaction == null) {
            return;
        }
        lifecycleTransaction.load(tenantId, executionId).ifPresentOrElse(record -> {
            lifecycleVersions.put(executionId, record.version());
            states.put(executionId, record.state());
        }, () -> {
            lifecycleVersions.put(executionId, 0L);
            states.remove(executionId);
        });
    }

    private void commitLifecycleState(String executionId, AgentExecutionState nextState, ExecutionEvent event) {
        long expectedVersion = lifecycleVersions.computeIfAbsent(executionId, id ->
                lifecycleTransaction.load(tenantId, id).map(ExecutionLifecycleRecord::version).orElse(0L));
        ExecutionEvent sequencedEvent = new ExecutionEvent(
                event.eventId(),
                event.executionId(),
                expectedVersion,
                event.timestamp(),
                event.type(),
                event.actor(),
                event.payload(),
                event.correlationId());
        ExecutionLifecycleRecord committed = lifecycleTransaction.commit(
                tenantId, expectedVersion, nextState, sequencedEvent);
        lifecycleVersions.put(executionId, committed.version());
    }

    /**
     * Preserve the legacy tenantless API for compatibility constructors.
     * Explicit tenant IDs always use the tenant-aware contract.
     */
    private void recordEvent(ExecutionEvent event) {
        if (eventLedger == null || event == null) {
            return;
        }
        if (ExecutionCheckpointStore.LEGACY_TENANT_ID.equals(tenantId)) {
            eventLedger.record(event);
        } else {
            eventLedger.record(tenantId, event);
        }
    }

    private ExecutionEventType mapPhaseToEvent(ExecutionPhase phase) {
        return switch (phase) {
            case INPUT -> ExecutionEventType.EXECUTION_STARTED;
            case CONTEXT -> ExecutionEventType.CONTEXT_COMPILED;
            case TOOL -> ExecutionEventType.TOOL_REQUESTED;
            case INFERENCE -> ExecutionEventType.MODEL_ROUTING_RESOLVED;
            default -> null;
        };
    }
}
