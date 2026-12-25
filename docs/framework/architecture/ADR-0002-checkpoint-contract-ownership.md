# ADR-0002: Establish Checkpoint Contract Ownership

- **Status:** Proposed
- **Date:** 2026-10-30
- **Decision owners:** Framework and runtime maintainers
- **Related documents:** [Contract inventory](CONTRACT_INVENTORY.md), [Contract consumer map](CONTRACT_CONSUMER_MAP.md), [ADR-0001](ADR-0001-execution-context-ownership.md)

## Context

The framework currently exposes four checkpoint-store contracts with overlapping names but different payloads and semantics:

| Artifact | Fully qualified name | Payload / responsibility |
|---|---|---|
| `andalus-engine` (before migration) | `tech.kayys.andalus.execution.CheckpointStore` | Stores and restores engine `ExecutionSnapshot` values |
| `andalus-runtime-spi` | `tech.kayys.andalus.execution.CheckpointStore` | Saves and loads runtime `AgentContext` values |
| `andalus-execution-api` | `tech.kayys.andalus.execution.checkpoint.CheckpointStore` | Stores `ExecutionCheckpoint` records by checkpoint and execution ID |
| `andalus-state-api` | `tech.kayys.andalus.state.checkpoint.CheckpointStore` | Stores state-layer `Checkpoint` records |

The first two contracts publish the same fully qualified name from different Maven artifacts. They are not binary-compatible: one accepts `UUID` and `ExecutionSnapshot`; the other accepts `String` and `AgentContext`. This is an API ownership and classpath ambiguity that must be resolved independently of the execution-context collision documented in ADR-0001.

The runtime currently uses two recovery paths with different payloads and purposes: a runtime-SPI store persists semantic `AgentContext` snapshots, while `ExecutionCheckpointStore` persists execution checkpoint records through `DefaultExecutionStateStore`. These paths must not be collapsed until their recovery guarantees, retention semantics and consumers are understood.

## Decision proposed

1. **Execution checkpoint records:** Treat `andalus-execution-api`'s `tech.kayys.andalus.execution.checkpoint.CheckpointStore` as the preferred framework-facing port for durable execution checkpoint records. It should own checkpoint identity, lookup, per-execution history and latest-checkpoint retrieval.
2. **Generic state checkpoints:** Keep `andalus-state-api`'s `tech.kayys.andalus.state.checkpoint.CheckpointStore` scoped to state-layer snapshots. It is not an alias for the execution checkpoint port; state checkpoints may have different identity, consistency and lifecycle requirements.
3. **Engine snapshot contract:** The engine must not publish a second `tech.kayys.andalus.execution.CheckpointStore`. The engine-local port is now proposed as `tech.kayys.andalus.engine.snapshot.EngineSnapshotStore`, preserving the distinct `ExecutionSnapshot` payload without colliding with Runtime-SPI. A later design decision may replace it with an adapter over `ExecutionCheckpoint` only after proving a lossless mapping.
4. **AgentContext recovery:** The runtime-SPI contract must move out of the colliding `tech.kayys.andalus.execution` package and receive a name that states its payload and scope (for example, `AgentContextSnapshotStore` in a runtime-owned package). It may remain as a compatibility adapter while the runtime migrates to the canonical execution checkpoint flow.
5. **No payload conflation:** Do not assume `ExecutionSnapshot`, `AgentContext`, `ExecutionCheckpoint` and state `Checkpoint` are interchangeable. Define explicit mapping/serialization boundaries and document which data each recovery path guarantees.
6. **No same-FQN compatibility alias:** A deprecated alias with the colliding `tech.kayys.andalus.execution.CheckpointStore` FQN is not an acceptable migration strategy. Any compatibility bridge must use a distinct package and type name.
7. **Migration is coordinated:** Update framework implementations, runtime adapters, dependency declarations, tests, examples and extension points together. Treat public binary compatibility as an explicit versioning decision.

## Alternatives considered

### Merge all checkpoint contracts into one interface

Rejected. Engine snapshots, semantic agent context, execution checkpoint envelopes and generic state snapshots may have different consistency, retention, serialization and recovery requirements. A single broad interface would couple unrelated modules and obscure those guarantees.

### Keep duplicate FQNs and rely on Maven exclusions

Rejected as a durable solution. Consumers that legitimately depend on both artifacts remain exposed to ambiguous class definitions, and exclusions can silently remove required functionality.

### Retain parallel runtime recovery paths indefinitely

Rejected as a default architecture. Parallel paths create uncertainty about which snapshot is authoritative during pause, completion and resume. A temporary coexistence period is acceptable only with documented ownership, ordering and reconciliation behavior.

## Required investigation before implementation

- [ ] Map every declaration, implementation, injection point and call site for all four contracts across both repositories.
- [ ] Inspect all checkpoint models, serializers, storage adapters and schema/versioning behavior.
- [ ] Document exactly which runtime events write each store and which resume path reads it.
- [ ] Establish whether engine `ExecutionSnapshot` can be represented by `ExecutionCheckpoint` without losing graph-specific recovery data.
- [ ] Define checkpoint ordering, idempotency, uniqueness, retention, deletion and concurrency guarantees for each port.
- [ ] Decide whether `AgentContextSnapshotStore` is temporary compatibility infrastructure or a separately supported runtime capability.
- [ ] Add contract tests for save/load round trips, latest ordering, concurrent writers, duplicate IDs, deletion and schema evolution.
- [ ] Add dependency/classpath verification proving no duplicate public FQNs remain in resolved runtime artifacts.
- [ ] Run clean framework and runtime Maven builds and relevant module/integration tests.
- [ ] Publish a migration and compatibility guide before removing or changing public contracts.

## Consequences

### Positive

- Each checkpoint port has an explicit owner and payload boundary.
- Engine and runtime modules can evolve without accidentally sharing incompatible public types.
- The runtime can converge on one authoritative execution-recovery flow where the semantics genuinely overlap.
- State-layer persistence remains independent where its guarantees differ.

### Costs and risks

- A coordinated API migration is required, potentially across a major version boundary.
- Existing adapters may need explicit conversion code and temporary compatibility bridges.
- The canonical execution checkpoint model may need additional fields or versioning support after the model audit.
- Until the runtime write/read paths are fully mapped, removing either existing recovery path could cause data loss or break resume behavior.

## Current implementation status

The engine's duplicate `tech.kayys.andalus.execution.CheckpointStore` declaration has been removed in the current migration proposal. The engine-local snapshot port is represented by the distinct `tech.kayys.andalus.engine.snapshot.EngineSnapshotStore`, whose latest lookup returns `Optional<ExecutionSnapshot>`; no same-FQN compatibility alias is retained.

The source audit found no production import, implementation, construction or call site for the old engine-local `CheckpointStore` within this Framework repository. An organization-wide public code search for the exact FQN found only Framework audit documents, not downstream product repositories. This is useful evidence, but it does not establish that no external consumer has ever compiled against or published the old engine API.

The change is therefore proposed as a removal of an unused, conflicting pre-1.0 API declaration, not as a proven zero-impact binary change. Before merge, review published package/release history and external consumer expectations. If the artifact has been consumed externally, document the versioning decision and migration note rather than reintroducing the same FQN as an alias.

The Runtime-SPI `CheckpointStore` remains untouched because the Runtime execution-recovery path has a confirmed consumer. The new `EngineSnapshotStore` currently has no production consumer or implementation found in the Framework source search; retain it only as the explicitly owned engine snapshot extension point, and revisit whether it is needed if no concrete engine persistence use-case emerges. Packaged-artifact/classpath verification and clean Framework/Runtime builds remain required before this ADR can be marked implemented.


### Runtime consumer confirmation (2026-11-30)

The Runtime Core POM directly depends on both `andalus-runtime-spi` and `andalus-engine`. The latter dependency must not be removed wholesale: Runtime's `DefaultExecutionEngine` implements the Framework-owned `tech.kayys.andalus.execution.ExecutionEngine` contract and uses the associated `ExecutionResult`/execution model types from that artifact. The correction is narrowly scoped to deleting the stale, unused `tech.kayys.andalus.execution.CheckpointStore` declaration from `andalus-engine`.

The Runtime-SPI checkpoint contract remains live: Runtime's `AgentExecutionService` injects `CheckpointStore`, and Runtime's `InMemoryCheckpointStore` implements its `String executionId ↔ AgentContext` semantics. The Runtime-local `ExecutionCheckpointStore` remains a separate lifecycle persistence model. The engine-local `EngineSnapshotStore` has no production consumer found in the current source map; it is retained for now as a distinct engine snapshot port, not treated as the Runtime recovery store.


### Validation note (2026-11-30)

The lease-observability characterization test now waits for the structured `RENEWAL_SUCCEEDED` observation, not merely for the fake lease manager's renewal method to begin. The latter signalled before the handler emitted the observation and allowed the task to finish/cancel the scheduler first, making the assertion race-dependent. This is a test synchronization correction; production lease behavior is unchanged.
This ADR records a proposed ownership model and investigation checklist. The engine now contains the new `EngineSnapshotStore` declaration with an `Optional` latest lookup, but the old engine-local `tech.kayys.andalus.execution.CheckpointStore` source declaration still exists. Therefore the FQN migration is **not complete**: the old engine declaration still collides with Runtime-SPI's incompatible `tech.kayys.andalus.execution.CheckpointStore`, and Runtime Core declares direct dependencies on both artifacts. The stale declaration must not be treated as removed or the collision as resolved. Complete external consumer/release compatibility review, remove the old engine declaration without adding a same-FQN alias, and verify packaged artifacts/classpaths before considering this ADR implemented. The broader Runtime AgentContext recovery migration remains separately blocked on payload/serialization comparison, recovery-flow tests and clean Framework/Runtime builds.

### Runtime recovery precedence verified (2026-12-10)

The current Runtime AgentExecutionService.resume path has now been traced and characterized:

1. It loads the latest lifecycle checkpoint from Runtime's ExecutionCheckpointStore.
2. If a lifecycle checkpoint exists, its embedded AgentContext is authoritative.
3. Only when no lifecycle checkpoint exists does Runtime consult the legacy Runtime-SPI CheckpointStore.
4. The legacy store is therefore a migration/read fallback, not a peer source of truth. A lifecycle checkpoint load/decode error is not silently masked by loading an older legacy context.
5. Runtime checkpoint creation still writes the lifecycle checkpoint first and then writes the legacy context snapshot. These writes are sequential, not atomic. The legacy write preserves fallback availability for executions that have no lifecycle checkpoint, but can fail after the authoritative lifecycle checkpoint has committed.

Runtime is adding executable tests for lifecycle precedence, legacy-only fallback, and the both-missing case. This narrows the migration contract but does not complete the migration: the legacy write path still needs an explicit deprecation/removal policy, and durable restart/rollback behavior remains unproven.

**Migration rule:** never read the legacy snapshot in preference to an existing lifecycle checkpoint. Do not remove the legacy write or fallback until supported deployments have a documented migration window and the canonical lifecycle store has proven durable recovery.