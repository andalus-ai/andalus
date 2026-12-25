# Execution Recovery and Lifecycle Consumer Map

- **Status:** Source inventory in progress; build/runtime verification pending.
- **Audit date:** 2026-11-30
- **Current-source correction:** Section 11 supersedes conflicting statements in the earlier source snapshot.
- **Repositories:** `andalus-ai/andalus-framework` and `andalus-ai/andalus`
- **Related decisions:** [ADR-0002 — Checkpoint contract ownership](ADR-0002-checkpoint-contract-ownership.md), [ADR-0003 — Execution lifecycle, cancellation and resume](ADR-0003-execution-lifecycle-cancellation-resume.md), [M0 foundation audit](M0-FOUNDATION-AUDIT.md)
- **Purpose:** Map the current checkpoint, lifecycle and cancellation types to their source-level consumers before choosing a migration path. This document is an evidence map, not an implementation approval.

## 1. Executive findings

The current repositories contain several distinct models. They must not be collapsed merely because they use similar names.

1. **The current Runtime resume entry point prefers the Runtime-local `ExecutionCheckpointStore`.** It restores `AgentContext` from the latest Runtime `ExecutionCheckpoint.context()` when present and falls back to the Framework Runtime-SPI store only when no lifecycle checkpoint exists.
2. **During live ReAct execution, Runtime writes two checkpoint paths.** The lifecycle path writes a Runtime-local `ExecutionCheckpoint`; the ReAct bridge then writes the semantic `AgentContext` to the Framework Runtime-SPI store. These writes are sequential and are not one transaction.
3. **The newer Runtime checkpoint record carries both lifecycle metadata and `AgentContext`.** It is used for resume context restoration, ownership metadata validation and initial status hydration.
4. **Both current Runtime checkpoint implementations are in-memory.** The legacy store also keeps cache-entry references in a separate map. The inspected code does not provide process-restart durability or an atomic context-plus-cache-reference record.
5. **Framework already contains multiple lifecycle/cancellation systems:** invocation-level `ExecutionContext` + `CancellationToken`; an execution API lifecycle state machine; and a harness durable lifecycle coordinator/cancellation controller. These have different packages and scopes. This map has not established that they are all wired into Runtime's ReAct execution path.
6. **Runtime cancellation is wired through its tool `CancellationToken`, not Framework's invocation `ExecutionContext` token.** `cancel()` signals that token and completes the active future exceptionally. `pause()` checkpoints and changes status but does not suspend the active operation; `resume()` changes status but does not restart the ReAct loop.
7. **Framework's portable execution checkpoint API is a promising persistence port, not yet a drop-in replacement.** Runtime's `ExecutionCheckpoint` stores a live `AgentContext` object and runtime-specific status/phase fields; Framework's record stores immutable payload bytes, attempt identity, sequence and integrity manifest. An explicit versioned codec/adapter is required.

No source code was changed by this audit. No Maven build, tests, dependency resolution, runtime restart test or serialization round-trip test was run.

## 2. Repository revisions inspected

| Repository | Default branch revision inspected | Evidence |
|---|---|---|
| `andalus-ai/andalus-framework` | `8e2a2a430b4038fd7266ed46853961682750ef2f` | Recursive Git tree and targeted source fetches |
| `andalus-ai/andalus` | `ef7237d85a7825fb4121f8ed0ac341cfc810ac1b` | Recursive Git tree and targeted source fetches |

The revisions above identify the source snapshots inspected for this map. They are not claims that builds or tests pass.

## 3. Runtime checkpoint contracts and live call graph

### 3.1 Contract inventory

| Contract/model | Source | Payload / semantics | Current role |
|---|---|---|---|
| Framework Runtime-SPI `CheckpointStore` | Framework: `framework/andalus-runtime-spi/src/main/java/tech/kayys/andalus/execution/CheckpointStore.java` | `String executionId` ↔ `AgentContext`; save/load/history/delete | Legacy semantic context snapshot port; injected by Runtime |
| Runtime legacy implementation | Runtime: `runtime/andalus-runtime-core/src/main/java/tech/kayys/andalus/execution/InMemoryCheckpointStore.java` | In-memory ordered AgentContext references plus a separate cache-reference map | Implements the Framework Runtime-SPI port |
| Runtime `ExecutionCheckpoint` | Runtime: `runtime/andalus-runtime-core/src/main/java/tech/kayys/andalus/execution/ExecutionCheckpoint.java` | Checkpoint ID, execution ID, Runtime status/phase, attempt, iteration, direct `AgentContext` reference, timestamp and metadata | Runtime-specific lifecycle checkpoint record |
| Runtime `ExecutionCheckpointStore` | Runtime: `runtime/andalus-runtime-core/src/main/java/tech/kayys/andalus/execution/ExecutionCheckpointStore.java` | Save/load latest or by ID/history/delete Runtime checkpoint records | Newer Runtime lifecycle checkpoint port |
| Runtime in-memory implementation | Runtime: `runtime/andalus-runtime-core/src/main/java/tech/kayys/andalus/execution/InMemoryExecutionCheckpointStore.java` | Process-local lists of Runtime checkpoint objects | Default fallback when no CDI store is injected |
| Framework execution checkpoint API | Framework: `framework/andalus-execution-api/src/main/java/tech/kayys/andalus/execution/checkpoint/CheckpointStore.java` | Atomic append, lookup by ID, latest by execution, ordered history | Preferred portable execution checkpoint persistence port in ADR-0002 |
| Framework execution checkpoint record | Framework: `framework/andalus-execution-api/src/main/java/tech/kayys/andalus/execution/checkpoint/ExecutionCheckpoint.java` | Immutable payload bytes, attempt ID, sequence, manifest and integrity metadata | Versionable transport/storage envelope |
| Framework execution checkpoint in-memory adapter | Framework: `framework/andalus-execution-core/src/main/java/tech/kayys/andalus/execution/core/checkpoint/InMemoryExecutionCheckpointStore.java` | In-memory implementation of the Framework execution checkpoint API | Framework recovery/mobility tests and local use |
| Framework state checkpoint API | Framework: `framework/andalus-state-api/src/main/java/tech/kayys/andalus/state/checkpoint/CheckpointStore.java` | State-layer `Checkpoint` records | Separate state/provenance abstraction; not an alias for execution checkpoint records |
| Framework engine snapshot port | Framework: `framework/andalus-engine/src/main/java/tech/kayys/andalus/execution/CheckpointStore.java` | Engine `ExecutionSnapshot` values | Same-FQN collision with Runtime-SPI store; no implementation/call site confirmed in targeted search |

The two contracts with FQN `tech.kayys.andalus.execution.CheckpointStore` are incompatible and belong to different Maven artifacts. Do not add a compatibility alias under that same FQN.

### 3.2 Live Runtime write path

The inspected source establishes this sequence:

```text
AgentExecutionService.create(...)
  ├─ CDI injects Framework runtime-SPI CheckpointStore
  ├─ optionally resolves Runtime ExecutionCheckpointStore
  └─ constructs DefaultAgentExecution(...)
       ├─ uses injected Runtime store, or creates InMemoryExecutionCheckpointStore
       └─ constructs DefaultExecutionStateStore(legacyStore, eventLedger, runtimeStore)

DefaultAgentExecution.runAgentLoop(...)
  └─ ReActAgent CheckpointBridge(execId, AgentContext)
       ├─ DefaultExecutionStateStore.checkpoint(...)
       │    ├─ creates Runtime ExecutionCheckpoint
       │    ├─ saves it to Runtime ExecutionCheckpointStore
       │    ├─ updates in-memory AgentExecutionState checkpoint ID
       │    └─ appends CHECKPOINT_CREATED to EventLedger when configured
       └─ Framework runtime-SPI CheckpointStore.save(execId, AgentContext)
            └─ InMemoryCheckpointStore stores AgentContext reference
                 └─ optionally records cache IDs separately
```

Source locations:

- `runtime/andalus-runtime-core/src/main/java/tech/kayys/andalus/execution/AgentExecutionService.java`
- `runtime/andalus-runtime-core/src/main/java/tech/kayys/andalus/execution/DefaultAgentExecution.java`
- `runtime/andalus-runtime-core/src/main/java/tech/kayys/andalus/execution/DefaultExecutionStateStore.java`
- `runtime/andalus-runtime-core/src/main/java/tech/kayys/andalus/execution/InMemoryCheckpointStore.java`
- `runtime/andalus-runtime-core/src/main/java/tech/kayys/andalus/execution/InMemoryExecutionCheckpointStore.java`

The ReAct bridge is configured before the agent is built. It is invoked at model-step checkpoint boundaries by the ReAct integration. The inspected `onDone` and stub-completion paths also explicitly write to both stores. The exact number and timing of ReAct bridge invocations should be confirmed with a focused runtime test.

**Consistency issue:** the lifecycle checkpoint write occurs before the legacy AgentContext save. If the second write fails, the stores disagree. If the first write fails, the legacy store is not reached. The EventLedger append occurs after the Runtime checkpoint save and in-memory state update, so it is another separately failing operation.

### 3.3 Live Runtime resume path

The current `AgentExecutionService.resume(executionId, caller)` does this:

1. Resolves the Runtime `ExecutionCheckpointStore` and loads the latest lifecycle checkpoint when a store is available.
2. Uses that checkpoint's `context()` as the restored `AgentContext` when present.
3. Falls back to the Framework Runtime-SPI `CheckpointStore.load(executionId)` only when no Runtime lifecycle checkpoint exists.
4. Uses lifecycle checkpoint metadata to verify tenant, user, agent and principal identity. The legacy context-only fallback has no equivalent metadata and remains restricted by the existing anonymous compatibility rule.
5. Constructs a new `DefaultAgentExecution`; its constructor hydrates status from the Runtime checkpoint when present.
6. Calls `execution.resume()` and returns the reconstructed execution.

Thus, current context restoration is lifecycle-checkpoint-first, with the Framework Runtime-SPI store retained as a compatibility fallback. The two stores can still disagree because they are written sequentially and have no cross-store reconciliation transaction.

The inspected `DefaultAgentExecution.resume()` changes PAUSED to RUNNING but does not restart the ReAct loop. The service reconstructs the execution and calls that status transition; it does not call `execute()` as part of resume. This remains a functional recovery gap even though the preferred context source is now the lifecycle checkpoint.

This is a source-level call-graph finding, not a claim about all possible external callers.

### 3.4 Storage and cache-reference behavior

- `InMemoryCheckpointStore` stores `AgentContext` object references in a `CopyOnWriteArrayList`; it does not serialize a stable payload.
- Cache IDs are held in a separate `cacheRefs` map keyed only by execution ID. A new non-empty list replaces the previous value; an empty list does not clear an older value.
- The context history and cache reference snapshot are not one atomic record or versioned together.
- `InMemoryExecutionCheckpointStore` stores Runtime checkpoint objects in process-local `CopyOnWriteArrayList` values. It rejects duplicate checkpoint IDs within one execution (added in Runtime PR #220), but the Runtime record has no sequence field and the store has no persistence/restart guarantee.
- Both implementations are annotated as CDI application-scoped in the inspected source, but application scope does not make them durable across process restart.

The current default Runtime code therefore supports in-process snapshots, not crash-safe recovery. Runtime checkpoint IDs are unique per execution after PR #220, but the Runtime-local model still has no monotonic sequence or durable idempotency contract.

## 4. Runtime lifecycle and cancellation consumers

| Type | Source | Observed behavior / consumers |
|---|---|---|
| `AgentExecutionService` | Runtime: `.../execution/AgentExecutionService.java` | Creates and reconstructs `DefaultAgentExecution`; resume prefers lifecycle checkpoint context and falls back to legacy AgentContext store |
| `DefaultAgentExecution` | Runtime: `.../execution/DefaultAgentExecution.java` | Drives ReAct asynchronously; owns public pause/resume/cancel methods; callback completion/failure updates status |
| `ExecutionStateStore` | Runtime: `.../execution/ExecutionStateStore.java` | Runtime state API for phase, status, checkpoint, completion and failure |
| `DefaultExecutionStateStore` | Runtime: `.../execution/DefaultExecutionStateStore.java` | In-memory state map; transitionStatus and fail validate lifecycle transitions; changeStatus remains an unchecked hydration/restore mutation |
| `ExecutionLifecycleRules` | Runtime: `.../execution/ExecutionLifecycleRules.java` | Runtime-specific transition table; notably permits FAILED/ERROR/TIMEOUT → RUNNING, so those states are retryable rather than terminal in this model |
| `AgentExecutionState` | Runtime: `.../execution/AgentExecutionState.java` | In-memory projection of status, phase, attempt, iteration, checkpoint ID, timestamps, deadline and idempotency metadata |

### Observed lifecycle gaps

- `DefaultExecutionStateStore.fail` now routes live failure through `ExecutionLifecycleRules.requireTransition`; duplicate failure callbacks are idempotent.
- `changeStatus` writes an arbitrary status and should remain restricted to explicit hydration/restore paths rather than being used as a general live-transition API.
- `DefaultAgentExecution.pause` transitions RUNNING → PAUSED and checkpoints, but does not suspend or interrupt an in-flight ReAct/model/tool operation at a cooperative safe point.
- `resume` changes PAUSED → RUNNING but does not restart the suspended/reconstructed ReAct loop.
- `cancel` transitions to CANCELLED, signals the Runtime `tech.kayys.andalus.tool.CancellationToken` wired into the ReAct agent, and completes the active future exceptionally. This is distinct from Framework's invocation-level cancellation token; provider/tool-specific interruption still needs conformance tests.
- Completion/failure callbacks now preserve an already committed CANCELLED or COMPLETED state. Race behavior still needs focused tests for cancel-vs-complete, cancel-vs-tool-return and duplicate callbacks.
- The execution budget contains a maximum duration, but the inspected ReAct bridge does not connect it to a Framework invocation deadline/cancellation contract.

These observations identify implementation paths to test; they do not establish behavior for every provider implementation.

## 5. Framework lifecycle and cancellation inventory

Framework already contains several concepts with overlapping vocabulary. They have distinct package scopes and should be evaluated before adding new contracts.

| Contract/implementation | Source | Scope and observed role |
|---|---|---|
| Invocation `ExecutionContext` | `framework/andalus-execution-api/.../execution/ExecutionContext.java` | Invocation metadata, cancellation token, security snapshot and invocation lifecycle |
| `CancellationToken` | `framework/andalus-execution-api/.../execution/CancellationToken.java` | Thread-safe cancellation signal contract with idempotent cancel and callback registration |
| `DefaultCancellationToken` | `framework/andalus-execution-core/.../execution/core/DefaultCancellationToken.java` | Default token implementation |
| `ExecutionLifecycle` + transitions | `framework/andalus-execution-api/.../execution/ExecutionLifecycle.java`; `framework/andalus-execution-core/.../execution/core/ExecutionLifecycleTransitions.java` | Invocation lifecycle: CREATED/AUTHORIZING/AUTHORIZED/WAITING_OBLIGATION/RUNNING/SUSPENDED/RESUMING/COMPLETED/FAILED/CANCELLED |
| `ExecutionStateMachine` | `framework/andalus-execution-api/.../execution/lifecycle/ExecutionStateMachine.java` | Separate state-machine abstraction; requires consumer mapping |
| `ExecutionLifecycleState` | `framework/andalus-execution-api/.../execution/control/ExecutionLifecycleState.java` | Richer control-plane lifecycle states including PAUSING, CHECKPOINTING, MIGRATING and RECOVERING |
| `CancellationScope` | `framework/andalus-execution-api/.../execution/control/CancellationScope.java` | Cancellation scope and child-cascade metadata |
| Harness `ExecutionLifecycleCoordinator` | `framework/andalus-harness/.../execution/lifecycle/DefaultExecutionLifecycleCoordinator.java` | Persists harness durable state before updating an in-process lifecycle projection |
| Harness `DurableCancellationController` | `framework/andalus-harness/.../scheduling/cancellation/DurableCancellationController.java` | Delegates cancellation to harness `DurableExecutionControl` |
| Tool `CancellationToken` | `framework/andalus-tool/.../tool/CancellationToken.java` | Tool-scoped cancellation abstraction; relationship to execution token needs adapter/consumer mapping |
| Engine `ReasoningExecutionContext` | `framework/andalus-engine/.../reasoner/ReasoningExecutionContext.java` | Reasoning-scoped cancellation/deadline checks; distinct from Runtime ReAct execution |

### Important boundary

The invocation-level execution API, harness durable execution coordinator, Runtime `ExecutionStatus` state, tool cancellation API and reasoning context are not one state machine. The source tree shows their existence, but this audit has not established an end-to-end adapter path from Runtime's `DefaultAgentExecution` to all Framework cancellation facilities.

Do not add another cancellation token or lifecycle enum until the current contracts' public consumers and adapters are mapped. Prefer explicit adapters and conformance tests where scopes genuinely differ.

## 6. Framework checkpoint consumers

| API | Implementation / consumers identified | Notes |
|---|---|---|
| `andalus-execution-api` checkpoint `CheckpointStore` | `andalus-execution-core/.../InMemoryExecutionCheckpointStore.java`; `DefaultRecoveryManager`, `DefaultExecutionMobility`, `DefaultMigrationCoordinator` | Has sequence, payload, manifest/integrity and atomic-append requirements; in-memory implementation is not durable |
| `andalus-state-api` checkpoint `CheckpointStore` | `andalus-state-core/.../InMemoryCheckpointStore.java` | State-layer checkpoint contract; keep separate unless consumer semantics prove overlap |
| Engine snapshot port | `andalus-engine/.../engine/snapshot/EngineSnapshotStore.java` | Distinct engine-local `ExecutionSnapshot` port; no production implementation/call site confirmed in the inspected map |
| Runtime-SPI `CheckpointStore` | Implemented in Runtime by `InMemoryCheckpointStore` | Runtime's legacy AgentContext recovery path; distinct FQN from the engine-local `EngineSnapshotStore` |

Framework execution recovery tests identified in the tree include:

- `framework/andalus-execution-core/src/test/java/tech/kayys/andalus/execution/core/ExecutionCheckpointTest.java`
- `framework/andalus-execution-core/src/test/java/tech/kayys/andalus/execution/core/ExecutionRecoveryTest.java`
- `framework/andalus-execution-core/src/test/java/tech/kayys/andalus/execution/core/CheckpointRestorationTest.java`
- `framework/andalus-execution-core/src/test/java/tech/kayys/andalus/execution/core/RecoveryReconciliationTest.java`
- `framework/andalus-execution-core/src/test/java/tech/kayys/andalus/execution/core/CancellationTokenTest.java`
- `framework/andalus-execution-core/src/test/java/tech/kayys/andalus/execution/core/ExecutionLifecycleTransitionsTest.java`
- `framework/andalus-execution-core/src/test/java/tech/kayys/andalus/execution/core/ExecutionStateMachineTest.java`

The existence of these tests does not prove that they pass or that Runtime's ReAct execution path uses the tested components.

## 7. Serialization, persistence and compatibility gaps

The following items remain unverified and block a safe migration:

1. **AgentContext codec:** Runtime already has `AgentContextCheckpointCodec` (schema version 1, allow-listed value algebra, bounded history) and `ExecutionCheckpointEnvelopeCodec`. The remaining gap is verifying that the authoritative durable writer/reader path actually uses these codecs and maps their payload into the Framework execution checkpoint envelope; do not build a second codec.
2. **Payload schema:** define which request, message history, tool results, pending approvals, model/provider identity, tool idempotency keys, cache references and other state must survive resume.
3. **Framework envelope mapping:** map Runtime status/phase/attempt/iteration and AgentContext into a versioned payload plus Framework manifest/attempt/sequence metadata.
4. **Attempt identity:** Runtime's current checkpoint record has integer attempt but no Framework `AttemptId`; define stable mapping.
5. **Sequence:** Runtime's checkpoint record has no sequence field; do not infer ordering solely from wall-clock timestamps or list insertion once a durable multi-writer adapter exists.
6. **Cache recovery:** define whether cache entries are required for correctness, optional performance hints, or derived artifacts. Persist references with the checkpoint version if needed.
7. **Event ledger:** define whether events are authoritative, replayable, or diagnostic projections. The current checkpoint/event writes are not atomic.
8. **External consumers:** search downstream modules, extension examples, published artifacts and third-party consumers before renaming/removing Runtime-SPI contracts.
9. **Failure model:** specify whether durable means process crash, host crash, storage-node failure or multi-region loss; the adapter's claim must match its guarantees.

## 8. Proposed ownership and migration direction

This map supports the direction proposed by ADR-0002 and ADR-0003, subject to completing the unresolved inventory:

- **Framework execution API:** own the portable execution checkpoint envelope and its conformance requirements.
- **Framework state API:** remain a separate state/provenance checkpoint capability.
- **Framework Runtime-SPI legacy AgentContext store:** the historical FQN collision is resolved; retain its existing FQN during the compatibility window, map all consumers, and deprecate only through an approved source/binary/serialized compatibility plan.
- **Runtime:** own live execution lifecycle arbitration, AgentContext codec/versioning, concrete durable store adapters, provider/tool cancellation wiring and resume orchestration.
- **Runtime checkpoint model:** replace or adapt the Runtime-local record only after its fields are mapped to the Framework envelope and no recovery information is lost.
- **Harness lifecycle/cancellation:** determine whether it is a separate durable harness/control-plane path or should coordinate with Runtime execution. Do not silently merge it with the ReAct lifecycle.
- **Engine snapshot store:** `EngineSnapshotStore` already has a distinct FQN. Confirm whether a real graph-snapshot consumer exists; retain or remove it only with consumer evidence, without reintroducing the old `CheckpointStore` FQN.

### Migration sequence

1. Complete unresolved writer/reader/serializer/consumer inventory.
2. Add Runtime characterization tests for checkpoint order, pause, cancel, resume and callback races.
3. Reuse and verify the existing versioned `AgentContextCheckpointCodec` and `ExecutionCheckpointEnvelopeCodec`; add only missing compatibility, corruption, bounds and persistence tests.
4. Implement a Runtime adapter to the Framework execution checkpoint API; initially preserve the legacy read path.
5. Establish one authoritative checkpoint writer and a reconciliation/compatibility strategy.
6. Make resume load and validate the authoritative checkpoint and continue from a documented safe point.
7. Propagate cancellation/deadline through ReAct, provider streaming and tool execution.
8. Remove status-only pause behavior; report unsupported pause where safe suspension is not available.
9. Deprecate and remove legacy/duplicate contracts only after external consumer and binary compatibility checks.

## 9. Required next verification work

- [ ] Reconfirm all Framework and Runtime imports, implementations, injection points and method references to the remaining checkpoint contracts; the former engine/Runtime-SPI same-FQN declaration has been removed from current Framework source.
- [ ] Trace registration and production use of `AgentContextCheckpointCodec` and `ExecutionCheckpointEnvelopeCodec` through the authoritative writer, durable adapter and resume reader; verify schema/version/error handling.
- [ ] Map ReAct checkpoint callback invocation frequency and the exact AgentContext instance passed at each checkpoint.
- [ ] Trace execution cache reads/writes and whether `loadCacheRefs` is consumed by resume in current source.
- [ ] Trace EventLedger implementations, persistence guarantees and resume/replay consumers.
- [ ] Map all model provider streaming APIs and tool executor paths to determine available interruption/cancellation hooks.
- [ ] Map Runtime's use (or non-use) of Framework `ExecutionContext`, `CancellationToken`, harness `DurableExecutionControl` and tool `CancellationToken`.
- [ ] Add characterization tests for two-store partial failure and latest-checkpoint disagreement.
- [ ] Add a process-restart test using a durable adapter before claiming crash-safe resume.
- [ ] Run clean Framework and Runtime builds/tests against pinned revisions and record exact results.

## 10. Exit criteria

The consumer map is implementation-ready only when all checkpoint and lifecycle contracts have:

- A complete declaration → implementation → writer → reader → serializer → test → external consumer map.
- A documented payload/schema and durability contract.
- An approved owner and migration/deprecation plan.
- Characterization and conformance tests that run successfully in both repositories.

Until then, this map is a targeted source-level inventory. It intentionally does not authorize deleting or renaming public APIs.


## 8. Checkpoint FQN remediation and retained engine dependency (2026-11-30)

The Runtime Core POM directly depends on both Framework artifacts: `andalus-runtime-spi` and `andalus-engine`.

- Runtime's `AgentExecutionService` injects the Runtime-SPI `tech.kayys.andalus.execution.CheckpointStore`; Runtime's `InMemoryCheckpointStore` implements its `String executionId ↔ AgentContext` contract.
- Runtime's `DefaultExecutionEngine` implements the Framework engine's `tech.kayys.andalus.execution.ExecutionEngine` and consumes its execution result/status model. Therefore the `andalus-engine` artifact remains a valid direct dependency.
- The engine artifact's separate `tech.kayys.andalus.execution.CheckpointStore` declaration, whose methods use `UUID` and `ExecutionSnapshot`, has no production implementation or call site in the inspected Framework/Runtime source. Draft PR #299 removes only this stale declaration and adds a packaged-JAR guard; it does not remove the `andalus-engine` artifact or the Runtime-SPI checkpoint contract.
- The distinct `EngineSnapshotStore` is retained but has no production consumer found in the current map. Its future value should be revisited separately rather than conflated with the live Runtime-SPI resume path.

The removal remains subject to external artifact-consumer/version compatibility review and a successful full Framework build plus packaged-artifact check.


## 9. Runtime checkpoint codec implementation evidence (2026-11-30)

The Runtime repository already contains a versioned, allow-listed codec stack; the earlier statement that a codec is required should not be read as a recommendation to build another one:

- `AgentContextCheckpointCodec` encodes the AgentContext aggregate using explicit component codecs and a restricted value algebra. It declares schema version 1, bounded recursive history, and rejects restoration when history was truncated.
- `ExecutionCheckpointEnvelopeCodec` encodes lifecycle position, context, timestamps and ownership metadata into a versioned `ExecutionCheckpointValue`.
- `EncodedExecutionCheckpointStore` adapts the Runtime-local `ExecutionCheckpointStore` to an `ExecutionCheckpointValueStore`, keeping live AgentContext object graphs out of the persistence-facing repository.
- Focused tests cover context/envelope round-trip, unknown schema rejection, and encoded-value persistence.

This is meaningful existing implementation and should be reused. The remaining gap is integration: `AgentExecutionService.resume` still loads AgentContext directly from the legacy Framework Runtime-SPI `CheckpointStore`; the encoded Runtime store is a separate lifecycle path, and no adapter from the Runtime's encoded envelope to Framework `andalus-execution-api`'s immutable byte-payload checkpoint contract has been confirmed. The current map therefore recommends an explicit adapter/migration with a compatibility window, not a second codec implementation or an immediate deletion of the legacy resume contract.
## 11. Current-source correction — 2026-11-30

This section supersedes earlier statements in this document where the source has since changed or was previously misread. Current revisions inspected:

- Runtime: `andalus-ai/andalus` main at `ecdd3801c11e6bd6ccd20408fec8df9cbc8a15b1`.
- Framework: `andalus-ai/andalus-framework` main at `73b63ba5feb398bd56e061aab866a158c3ce6763`.

### Confirmed current resume precedence

`AgentExecutionService.resume(executionId, caller)` now:

1. Resolves the Runtime `ExecutionCheckpointStore` and loads its latest checkpoint.
2. Uses `ExecutionCheckpoint.context()` when that record exists.
3. Falls back to the Framework Runtime-SPI `CheckpointStore.load(executionId)` only when no Runtime lifecycle checkpoint exists.
4. Uses lifecycle checkpoint metadata for tenant/user/agent/principal ownership verification. A legacy context-only fallback has no such metadata and remains restricted by the existing anonymous compatibility rule.
5. Constructs `DefaultAgentExecution`, whose constructor hydrates status from the Runtime checkpoint when present.

This means the Runtime lifecycle checkpoint is the preferred context-restoration record today. The legacy AgentContext store is still written for compatibility and fallback, but it is no longer the first-choice resume source.

### Current write ordering and failure boundary

The ReAct checkpoint bridge first calls `DefaultExecutionStateStore.checkpoint`, which saves the Runtime lifecycle checkpoint, updates in-memory state, and records the checkpoint event when configured. It then writes the same context to the legacy Framework Runtime-SPI store. These are sequential operations, not one transaction.

During `pause()`, Runtime transitions RUNNING → PAUSED before writing the lifecycle checkpoint and legacy context snapshot. A failed checkpoint write can therefore leave in-memory status PAUSED without a corresponding durable record. A failure in the second legacy write leaves the lifecycle checkpoint available but the compatibility copy stale. No cross-store reconciliation transaction is present.

### Current pause, resume and cancellation semantics

- `pause()` is checkpoint-plus-status transition; it does not suspend or interrupt an in-flight ReAct/model/tool operation at a cooperative safe point.
- `resume()` changes PAUSED → RUNNING. `AgentExecutionService.resume` reconstructs the execution and calls this status transition, but the inspected service does not restart the ReAct loop or call `execute()` as part of resume.
- `cancel()` transitions the state to CANCELLED, calls the Runtime `tech.kayys.andalus.tool.CancellationToken`, and completes the active future exceptionally. The token is passed into the ReAct agent. This is not evidence that Framework's invocation-level `ExecutionContext` cancellation token is wired through the entire runtime/provider stack; provider/tool-specific interruption still needs conformance tests.
- `DefaultExecutionStateStore.fail` now uses the lifecycle transition validator. `changeStatus` remains an unchecked state mutation used for hydration/restore and should not become a general live-transition API.
- Completion/failure callbacks now preserve an already committed CANCELLED or COMPLETED state. Focused race tests are still required for cancel-vs-complete, cancel-vs-tool-return and duplicate callbacks.

### Current Runtime in-memory checkpoint guarantees

Runtime PR #220 added per-execution duplicate checkpoint-ID rejection with synchronized check-and-add. The Runtime checkpoint model still has no sequence field, so the store cannot enforce the Framework API's monotonic sequence contract. Its latest lookup remains append-order based and the adapter remains process-local.

### Checkpoint FQN collision remains unresolved

Runtime Core's POM directly depends on both `andalus-runtime-spi` and `andalus-engine`. Both artifacts still declare `tech.kayys.andalus.execution.CheckpointStore` with incompatible method shapes (`String/AgentContext` versus `UUID/ExecutionSnapshot`). `EngineSnapshotStore` now exists under `tech.kayys.andalus.engine.snapshot`, but the old engine declaration file remains in source. This confirms dependency-level exposure to the duplicate FQN; resolved dependency-tree/JAR inspection is still required before choosing the compatibility migration.

### Remaining safe migration prerequisites

- Build and test the Runtime checkpoint codec against a versioned DTO; do not serialize arbitrary `AgentContext` object graphs using unrestricted Jackson default typing or Java serialization.
- Add characterization tests for lifecycle-first resume, legacy fallback, dual-write partial failure, PAUSED-without-checkpoint, cancellation races and restart behavior.
- Map artifact/resource references, request/response polymorphism, arbitrary context values, history normalization and cache references before implementing the codec.
- Keep the Framework execution checkpoint envelope and Runtime AgentContext codec responsibilities separate. Do not collapse the state checkpoint API or harness journal snapshots into the same store without evidence.
- Resolve the duplicate `CheckpointStore` FQN with explicit artifact/JAR and downstream consumer evidence; do not rely on classpath order or add a same-FQN compatibility alias.


## 12. R1 contract reconciliation — no new Framework recovery SPI

**Status:** source-level contract reconciliation; implementation and conformance verification remain pending.  
**Audit date:** 2026-12-17

R1 reviewed the existing Framework contracts against the Runtime agent-recovery requirements. The decision is to reuse the existing portable checkpoint envelope and avoid introducing another generic recovery/checkpoint API. The existing types do not, by themselves, provide an agent-specific durable continuation protocol.

### 12.1 Contract disposition

| Existing contract | Current semantics evidenced in source | R1 disposition |
|---|---|---|
| `execution.checkpoint.ExecutionCheckpoint` + `CheckpointStore` | Immutable opaque payload bytes, `AttemptId`, monotonic sequence, integrity manifest, atomic append/latest/history port. | Canonical portable checkpoint envelope and store port. Runtime owns a deterministic, versioned payload DTO and codec. |
| `CheckpointRestorer` + `CheckpointRestorationRequest` | Generic runtime adapter restores from an `ExecutionCheckpoint` plus `ExecutionDurableState` and target worker ID. | Reusable generic restoration seam, but not sufficient for ReAct recovery. Do not fabricate a workflow cursor or mobility state to call it. Extend only if a concrete multi-consumer gap is demonstrated. |
| `ExecutionDurableState` + `ExecutionCursor` | Generic execution mobility/workflow cursor; identity is workflow/agent oriented, cursor has workflow/node/attempt/phase/offset. | Do not treat as the ReAct continuation cursor or duplicate the checkpoint payload. It may be referenced/adapted only where the owning workflow runtime can prove a lossless mapping. |
| `ExecutionLifecycleState` | Control-plane state enum includes PAUSING, PAUSED, CHECKPOINTING, CHECKPOINTED, MIGRATING, RESUMING and RECOVERING. | Candidate control-plane lifecycle vocabulary; map Runtime states and actual consumers before adopting it as the canonical persisted state. |
| `ExecutionLifecycle` | Invocation lifecycle: authorization, obligation wait, running, suspended/resuming and terminal outcomes. | Keep invocation semantics distinct from worker/control-plane lifecycle. |
| `ExecutionState` + `ExecutionStateMachine` | Generic durable state machine with CREATED/ADMITTED/STARTING/RUNNING/CHECKPOINTING/PAUSED/RESUMING/RECOVERABLE and other states. | Separate abstraction with an incomplete consumer map; do not assume it is interchangeable with `ExecutionLifecycleState`. |
| `ExecutionStatus` | Mobility-oriented status values including SUSPENDED, MIGRATING and RECOVERING. | Keep mobility semantics distinct until its consumers and mapping are documented. |
| `ResourceLease` | Time-bounded lease for a physical `ResourceId`. | Not an execution lease/fencing token. Runtime must own execution lease generation/CAS unless an existing execution-specific contract is found. |
| `ModelRegistry` / `ModelDeploymentRegistry` | Model catalog and currently available deployment registry; `ModelDeployment` contains a live provider instance and runtime config. | Useful for current dispatch only. Not a historical immutable provider/model configuration snapshot; do not serialize live provider objects or infer a prior revision. |
| `ToolResolver` / `ResolvedTool` | Resolves an invocation to current `Tool`, `ToolExecutor` and provider ID. | Current dispatch resolution only. Does not provide a durable tool version manifest, idempotency contract, side-effect reconciliation or invocation ledger. |
| `core.AgentDefinition` | Definition object with identity, metadata, tools, skills, model reference and configuration. | Not a revision repository. A host-owned revision-aware resolver/content store is required for historical reconstruction; metadata version alone is not proof of immutable content identity. |

### 12.2 R1 architecture decisions

1. **No new generic checkpoint API.** The Framework `ExecutionCheckpoint`/`CheckpointStore` remains the portable persistence contract. Runtime-specific payload and persistence adapter work remains in Runtime.
2. **No generic mobility-state reuse as a shortcut.** The Framework has multiple lifecycle/state abstractions with different scopes. Complete their consumer map and select explicit adapters before changing public state types or persisted values.
3. **No generic provider/tool history claim.** Existing model and tool registries resolve current deployments and current tools. Immutable revision identity, provider configuration snapshots, tool schemas/versions and side-effect semantics must be supplied by host/runtime-owned versioned records.
4. **No execution-fencing claim from ResourceLease.** Physical resource leases do not establish single-worker ownership of an agent execution. Execution lease/CAS/fencing belongs in Runtime unless a truly execution-scoped contract with matching semantics is found.
5. **Definition revision is host-owned.** Framework `AgentDefinition` remains a portable value. Runtime must depend on a narrow revision resolver port supplied by the host integration; do not couple Runtime Core to the REST module or turn Framework into an agent-definition database.
6. **Security is re-evaluated.** Persist owner and immutable execution provenance for audit, but re-authenticate and re-authorize every resumed action. Never restore privileges from a checkpoint.

### 12.3 Required Runtime implementation inputs

Before Runtime R2 adds source code, the host integration must identify:

- The authoritative tenant-scoped agent-definition repository and immutable revision/digest semantics.
- Provider/model configuration revision and secret-reference resolution semantics.
- Stable tool IDs, schema/version identity, current authorization and idempotency/reconciliation support.
- The exact ReAct conversation/iteration state and provider result references needed for deterministic continuation.
- Transaction boundaries for checkpoint append, cursor advance and invocation intent/outcome records.
- An execution-scoped lease/CAS/fencing store and its failure/expiry semantics.

No Framework source API is added or changed by this R1 reconciliation.
