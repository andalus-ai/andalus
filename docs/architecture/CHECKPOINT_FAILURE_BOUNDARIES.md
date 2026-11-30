# Runtime Checkpoint Failure Boundaries

## Scope

This document records the failure semantics of the Runtime checkpoint path. It does not claim cross-store transactions or process-restart durability for in-memory adapters.

## Commit order

A Runtime lifecycle checkpoint currently follows this order:

1. Construct the lifecycle checkpoint from the current execution state and `AgentContext`.
2. Save it through `ExecutionCheckpointStore`.
3. Publish the committed checkpoint ID into the in-memory `AgentExecutionState` projection.
4. Append `CHECKPOINT_CREATED` to the optional `EventLedger`.
5. The ReAct checkpoint bridge writes the compatibility `AgentContext` through the Framework Runtime-SPI `CheckpointStore`.

The lifecycle checkpoint store is the authoritative Runtime resume source when a lifecycle checkpoint is present. The Runtime service falls back to the Runtime-SPI context store only when no lifecycle checkpoint exists.

## Failure policy

| Failure point | Commit status | Required behavior |
|---|---|---|
| Lifecycle checkpoint store rejects save | Not committed | Propagate failure; do not publish the checkpoint ID or write the compatibility snapshot |
| In-memory state projection update | Checkpoint already committed | Treat as a consistency defect; reconcile from the committed checkpoint |
| Event ledger append after checkpoint commit | Checkpoint committed | Do not report checkpoint failure solely because the secondary event/metrics sink failed; log the sink failure |
| Compatibility AgentContext store save | Lifecycle checkpoint may already be committed | Propagate the compatibility write failure for now; do not claim a cross-store transaction |
| Process restart with in-memory stores | Not durable | Do not claim crash-safe recovery |

The event-ledger policy is implemented in `DefaultExecutionStateStore.checkpoint`: an event-ledger `RuntimeException` is logged after the checkpoint is committed and the state projection is updated. This prevents a secondary audit/metrics failure from making the caller believe that the primary checkpoint was rejected, and prevents it from skipping the subsequent compatibility-store write.

This policy is intentionally narrow. It does not suppress lifecycle checkpoint-store failures, compatibility-store failures, or event-ledger failures on unrelated lifecycle transitions.

## Pause and resume limitations

- `pause()` currently transitions the local lifecycle state to `PAUSED` before it writes the checkpoint. A checkpoint failure can therefore leave the in-memory status paused without a matching new checkpoint.
- `pause()` does not suspend the active model/tool operation.
- `resume()` changes `PAUSED` to `RUNNING`; it does not restart the ReAct loop.
- The current dual-write path is not transactional. A later migration must make one versioned checkpoint record authoritative and retain compatibility writes only as an explicitly managed migration concern.

These are known limitations, not guarantees. Do not build user-facing pause/resume promises on top of these methods until the lifecycle-control work is complete.

## Next implementation gates

1. Add fault-injection tests for lifecycle-store failure, compatibility-store failure, and event-ledger failure independently.
2. Define an authoritative checkpoint commit operation for context, lifecycle metadata, cache/resource references and integrity metadata.
3. Define pause semantics as either cooperative suspension at a safe checkpoint boundary or rename the operation to avoid implying suspension.
4. Make resume re-enter the execution loop from a validated checkpoint, including tool idempotency and pending approval semantics.
5. Verify restart behavior using a durable adapter before describing the Runtime as crash-recoverable.
