# Runtime–Framework Checkpoint Migration Plan

- **Status:** Design and source-evidence checkpoint; implementation not yet approved
- **Date:** 2026-11-30
- **Repositories:** `andalus-ai/andalus`, `andalus-ai/andalus-framework`
- **Framework decision:** [ADR-0004 — Runtime adapter boundary](https://github.com/andalus-ai/andalus-framework/blob/main/docs/architecture/ADR-0004-runtime-checkpoint-adapter-boundary.md)
- **Related Runtime evidence:** [Checkpoint failure boundaries](CHECKPOINT_FAILURE_BOUNDARIES.md)

## Executive decision

Do not replace Runtime's current checkpoint stores with a thin adapter over Framework `CheckpointStore` yet. The Framework API requires stable `AttemptId`, monotonically increasing sequence, immutable payload bytes and an integrity manifest. Runtime's current lifecycle checkpoint has integer attempt/iteration fields and an `AgentContext`, but no Framework attempt identity, sequence or manifest. A direct mapping would invent or lose recovery semantics.

The next implementation slice is therefore **contract preparation and conformance**, not a speculative adapter.

## Current source evidence

| Runtime source | Current responsibility | Limitation |
|---|---|---|
| `ExecutionCheckpoint` | Runtime lifecycle ID, execution ID, status, phase, integer attempt/iteration, AgentContext, timestamp, metadata | No stable AttemptId, sequence or manifest |
| `ExecutionCheckpointEnvelopeCodec` | Schema-v1 explicit encoding of lifecycle envelope | Does not encode Framework attempt/sequence/manifest fields |
| `AgentContextCheckpointCodec` | Schema-v1 allow-listed AgentContext value encoding | Must remain the source for legacy payload compatibility |
| `EncodedExecutionCheckpointStore` | Encodes Runtime checkpoints into `ExecutionCheckpointValueStore` | Persistence semantics are delegated to that store |
| `ExecutionCheckpointValueStore` | Save/load/latest/history/delete for Runtime DTOs | Interface documentation does not itself guarantee atomic sequence allocation, idempotency or crash durability |
| Runtime-SPI `CheckpointStore` | Legacy semantic AgentContext snapshot path | Separate sequential write; can diverge from lifecycle checkpoint |

The Framework canonical port is `tech.kayys.andalus.execution.checkpoint.CheckpointStore` in `andalus-execution-api`. Its record carries checkpoint ID, execution ID, Framework `AttemptId`, sequence, payload bytes, manifest, timestamp and metadata. Its store contract requires atomic append and strictly increasing accepted sequences.

## Non-negotiable design constraints

1. Preserve schema-v1 decoding for all existing Runtime checkpoint records.
2. Do not use Java native serialization, Jackson default typing, class-name-based instantiation or lossy stringification.
3. Do not map integer attempt to `AttemptId` without a stable identity contract.
4. Do not allocate sequence from wall-clock timestamps, list size, or a process-local counter.
5. Do not discard Framework manifest state/artifact/resource references or integrity metadata.
6. Do not treat two sequential store writes as an atomic transaction.
7. Keep persistence implementation, Quarkus/CDI wiring and database-specific behavior in Runtime.
8. Keep the Framework API free of Runtime types and dependencies.

## Target data flow

```mermaid
flowchart TD
    A[Runtime lifecycle transition] --> B[Build immutable Runtime checkpoint DTO]
    B --> C[Deterministic versioned payload codec]
    C --> D[Resolve stable AttemptId and next sequence]
    D --> E[Build Framework manifest and SHA-256 integrity]
    E --> F[Framework CheckpointStore atomic append]
    F --> G[Committed checkpoint ID and sequence]
    G --> H[Runtime state projection / event publication]
    I[Recovery request] --> J[Framework store latest by execution]
    J --> K[Verify manifest and payload integrity]
    K --> L[Decode Runtime DTO]
    L --> M[Restore AgentContext and lifecycle state]
    N[Legacy schema-v1 store] -. read fallback during migration .-> M
    ```

## Phased implementation

### C0 — Contract readiness

- Specify stable attempt identity across retry and restart.
- Specify sequence allocation and atomicity boundary.
- Specify idempotency behavior for same checkpoint ID and conflicting content.
- Define canonical manifest population and missing external-resource behavior.
- Define delete, retention, tenant isolation and latest/history semantics.

### C1 — Codec and conformance

- Define a versioned Runtime checkpoint payload DTO that composes the existing AgentContext value DTO rather than creating a second context codec.
- Preserve status, phase, attempt, iteration, timestamps and metadata.
- Reject unsupported schema versions and unknown value tags.
- Test deterministic encoding, defensive copies, checksum rejection and complete round trips.
- Add Framework CheckpointStore contract tests for concurrent writers, stale sequence, duplicate ID, atomic visibility and immutable history.

### C2 — Runtime adapter

- Implement the adapter only after C0/C1 are accepted.
- Keep the adapter in Runtime; depend only on Framework execution API.
- Reuse `AgentContextCheckpointCodec` and `ExecutionCheckpointEnvelopeCodec` for compatibility. Do not introduce a competing serialization stack.
- Ensure persistence transaction owns sequence allocation and append.
- Keep the existing Runtime store as a read fallback; use a feature-gated canonical write path only when rollback semantics are explicit.

### C3 — Durable recovery and cutover

- Validate a concrete durable persistence adapter through process-restart tests.
- Test concurrent checkpoint attempts, retries, crash between commit and projection, corrupt payload, missing artifacts, duplicate delivery and schema migration.
- Observe legacy fallback reads and canonical store health.
- Stop legacy writes only after parity, rollback window and downstream consumer review.
- Revisit pause/resume semantics separately: pause must stop at a safe boundary and resume must restart the execution loop from validated state.

## Acceptance criteria

- Same checkpoint ID + same payload is idempotent; same ID + different payload is rejected.
- Sequence is strictly increasing under concurrent writers and remains correct after restart.
- No successful save is visible partially in point lookup/history.
- Payload bytes are immutable to callers and verified before decode.
- All AgentContext and lifecycle fields needed for recovery round-trip without defaults replacing persisted values.
- Tenant/user/security identity and pending approval/tool semantics survive restart.
- Existing schema-v1 records remain readable throughout migration.
- Failure injection proves no successful pause/checkpoint response when the authoritative write fails.

## Current limitations

- The current default stores are in-memory; no crash-durability claim is made.
- The existing Runtime checkpoint and Framework checkpoint models are not losslessly mappable today.
- The compatibility AgentContext write is separate from the lifecycle checkpoint commit.
- `pause()` does not suspend an active operation, and `resume()` does not restart the ReAct loop. This plan does not claim those semantics are fixed.

## Runtime lifecycle hydration increment (2026-12-10)

The Runtime lifecycle projection now hydrates on first access from the latest lifecycle checkpoint when one exists. Hydration restores only fields explicitly carried by that checkpoint:

- execution status and phase;
- attempt ordinal and stable ExecutionAttemptId;
- iteration and checkpoint ID.

The checkpoint timestamp is used as the best available restored timestamp for the projection. Model identity, token counters, deadline, idempotency key, heartbeat history and execution semantics are not encoded by the current checkpoint record; hydration deliberately does not claim to restore them.

Retry remains a distinct operation: incrementAttempt advances the ordinal and invalidates the in-memory attempt identity so the next checkpoint receives a new identity. Reconstructing the state store and reading/checkpointing the same attempt retains the persisted identity.

This is **state projection hydration**, not complete operation replay. It does not restore a provider stream, tool side effects, pending approvals, or a safe ReAct continuation point. Durable restart recovery and cooperative pause/resume remain gated on the Framework adapter contract, operation journal semantics, and safe-point implementation.


## Lifecycle status mutation hardening (2026-12-10)

The `ExecutionStateStore.changeStatus(executionId, status)` method was an unconditional state assignment and could bypass `ExecutionLifecycleRules`. The method is retained for source compatibility but deprecated. The default implementation now reads the current status and delegates to `transitionStatus(executionId, expectedCurrent, newStatus)`, which validates the transition and performs the expected-state comparison atomically under the per-execution state-map computation.

New and migrated callers should use `transitionStatus` directly and supply the expected current status. A concurrent state change between the compatibility wrapper's read and transition is rejected as a stale transition; callers must re-read and make an explicit decision rather than silently overwriting newer state.

Checkpoint hydration remains a separate reconstruction path and does not emit live lifecycle transition events. It is not exposed as an unrestricted status setter. The compatibility method is not removed in this increment because downstream and external implementations may still compile against the interface; removal requires a separately reviewed breaking-change window.
