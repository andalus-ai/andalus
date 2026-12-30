# Durable Agent Execution Recovery — M1 Design

- **Status:** Proposed implementation contract; documentation only.
- **Date:** 2026-12-19
- **Owners:** Andalus Framework and Runtime maintainers
- **Related:** Framework ADR-0002, ADR-0003, ADR-0004; Framework `EXECUTION-RECOVERY-CONSUMER-MAP.md`; Runtime `FOUNDATION_CONSOLIDATION_AUDIT.md`.
- **Scope:** ReAct-style agent execution recovery in Andalus Runtime, using existing Framework checkpoint contracts.
- **Non-goal:** Replacing Gamelan, creating a second workflow engine, or introducing a second generic checkpoint/recovery SPI.

## 1. Outcome

A resumed execution must continue useful agent work from a validated safe point. Changing a status from PAUSED to RUNNING is not resume.

The M1 implementation is complete only when a process can:
1. Start an agent execution with a stable, recoverable execution plan.
2. Reach a documented cooperative safe point.
3. Commit a complete checkpoint before reporting PAUSED.
4. Terminate the process.
5. Start a new Runtime process and resolve the exact compatible execution dependencies.
6. Restore the checkpoint and continue from the recorded cursor.
7. Avoid silently repeating non-idempotent external side effects.
8. Reject stale, corrupt, unsupported, unauthorized or incomplete recovery attempts with typed failures.

Durability claims must name the supported failure model. An in-memory store is process-local and must never be represented as crash-resumable.

## 2. Current source facts and blockers

The source audit at the current Runtime main snapshot confirms:

- `AgentExecutionService.resume(...)` loads the Runtime lifecycle checkpoint (falling back to the legacy Framework Runtime-SPI AgentContext store only when no lifecycle checkpoint exists), verifies owner metadata, constructs `DefaultAgentExecution` with a null `AgentDefinition` and an empty provider list, then calls `resume()`.
- `DefaultAgentExecution.resume()` only transitions PAUSED to RUNNING.
- `DefaultAgentExecution.execute()` expects PENDING to RUNNING. It is not a continuation entry point after resume has already transitioned the execution to RUNNING.
- The inspected resume path does not restart the ReAct loop.
- `pause()` transitions the live status before persisting the checkpoint and legacy context copy. It does not first quiesce in-flight model/tool work at a safe point.
- The Runtime currently has a versioned, allow-listed `AgentContextCheckpointCodec` and `ExecutionCheckpointEnvelopeCodec`. Reuse them; do not create another generic object-graph serializer.
- The Runtime-local lifecycle checkpoint record/store and the Framework execution checkpoint API are distinct. No lossless adapter from the Runtime envelope to Framework's opaque-byte `andalus-execution-api` checkpoint contract has been confirmed.
- Runtime checkpoint writes and legacy AgentContext writes are sequential, not one transaction. They can diverge.
- The Runtime's generic `AgentRegistry` and Framework `AgentDefinition` value do not establish immutable historical definition revisions.
- Current model registries and tool resolvers resolve live/current resources; they do not prove that historical provider/model/tool configuration can be reconstructed.
- A physical `ResourceLease` is not an execution-worker lease or fencing token.

These are source-level findings. The full Runtime CI baseline is currently failing for separate build/classpath issues; no production recovery behavior is certified by this design.

## 3. Contract ownership — reuse before extending

### Framework

Reuse the existing portable contract in `andalus-execution-api`:

- `tech.kayys.andalus.execution.checkpoint.ExecutionCheckpoint`
- `tech.kayys.andalus.execution.checkpoint.CheckpointStore`
- `CheckpointManifest` and `CheckpointIntegrity`
- `AttemptId` and the existing sequenced append semantics

The Framework envelope already provides immutable payload bytes, attempt identity, monotonic sequence, integrity metadata and an atomic append port. It is the canonical checkpoint envelope/persistence port.

Do not add:
- another generic `CheckpointStore`;
- another generic `RecoveryCoordinator` or `CheckpointRestorer` API;
- a fabricated `ExecutionCursor`/workflow cursor for a ReAct loop;
- a new Framework lifecycle enum before mapping existing lifecycle contracts and consumers.

The generic Framework `CheckpointRestorer` is not a complete ReAct continuation API. The Framework's `ExecutionDurableState`/`ExecutionCursor` are not interchangeable with a ReAct conversation/tool continuation cursor.

### Runtime

Runtime owns:
- ReAct execution orchestration and safe-point policy;
- the versioned agent-continuation payload DTO and codec;
- adaptation to the Framework checkpoint envelope/store;
- persistence schema and concrete database adapters;
- definition/provider/tool revision resolution;
- worker lease and fencing;
- tool invocation ledger and side-effect reconciliation;
- authorization revalidation and operational recovery workers.

A Runtime extension port for host-owned immutable agent-definition revisions may be needed. Before adding it, confirm the actual definition source/registry consumers. If required, keep it narrow, Runtime-local and optional for embedded deployments; record it in the API-surface inventory as a candidate adapter SPI. Do not promote `AgentDefinition` itself into a persistence repository.

## 4. Recovery record model

The Runtime payload is an explicit, versioned DTO encoded into Framework `ExecutionCheckpoint.payload()`. It is not a serialized live Java object graph.

The payload must describe these groups:

| Group | Required information | Rules |
|---|---|---|
| Identity | execution ID, tenant ID, owner subject, principal type, session/correlation IDs | Ownership metadata is audit context, never an authorization grant. |
| Definition | stable agent identity, immutable content revision/digest, compatibility identifier | A metadata version string is insufficient unless the host proves immutability. |
| Invocation | normalized request snapshot, execution budget/deadline policy, caller-visible options | Apply explicit size limits and sensitive-data policy. |
| Agent context | existing AgentContext codec payload, schema version and referenced artifacts | Reuse allow-listed codecs; fail on unsupported values. |
| Continuation | execution phase, ReAct turn/iteration, safe-point kind, loop cursor, pending operation reference | Must be a real continuation point emitted by the execution loop, not inferred from status. |
| Inference | requested and resolved provider/model IDs, immutable configuration revision/digest, routing mode | Never persist provider instances, credentials, API keys or secret values. Re-resolve secrets at recovery. |
| Tools | tool identity/version/schema digest, invocation ID, idempotency key and outcome reference | Do not replay an uncertain side effect without idempotency or reconciliation. |
| Resources | artifact/cache/memory/document references needed for correctness | Separate required resources from optional performance caches. |
| Lifecycle | status, phase, attempt ID, checkpoint sequence, timestamps, deadline and cancellation reason | Framework envelope owns AttemptId, sequence, timestamp and payload integrity. |
| Compatibility | payload schema ID/version, producer Runtime version, Framework contract compatibility range | Unknown future/unsupported versions fail closed or use an explicit migration. |

The DTO must distinguish:
- required state from rebuildable hints;
- absent from empty values;
- pending operation from completed operation;
- a known failed tool call from an unknown/indeterminate outcome;
- a complete context from a truncated context.

No secrets or authorization grants are restored from checkpoint contents.

## 5. Safe-point and pause protocol

Pause is cooperative suspension, not a status mutation.

1. Validate caller ownership and current execution state.
2. Atomically request PAUSING (or an equivalent internal pause-request state).
3. Stop scheduling new model calls and tool invocations.
4. Let the active operation reach a supported safe point within a bounded deadline.
5. Capture the continuation cursor and all state required to continue.
6. Persist the authoritative checkpoint and its required resource references.
7. Confirm the worker is quiescent and its lease/fencing generation is relinquished or transferred.
8. Commit PAUSED and publish the pause result only after the authoritative checkpoint is committed.

If a provider/tool cannot reach a safe point, the operation must return a typed unsupported/timeout/failure result. It must not claim PAUSED while background work can still mutate the execution.

Initial M1 scope should support safe points between model/tool operations. Suspending an in-flight HTTP request, provider stream or arbitrary tool process is a separate capability and must be explicitly advertised by that adapter.

## 6. Resume and worker recovery protocol

1. Authenticate the new caller and re-authorize access to the execution under current tenant policy.
2. Acquire an execution-scoped lease with a monotonically increasing fencing generation. Do not reuse physical ResourceLease without proving identical semantics.
3. Load the latest authoritative Framework checkpoint and validate ID, sequence, checksum, manifest, payload schema and referenced resources.
4. Resolve the exact immutable agent-definition revision. If it is unavailable, incompatible or revoked, fail with a typed recovery error; never silently use the latest definition.
5. Resolve provider/model and tool descriptors against persisted stable IDs/revisions and current policy. Re-resolve secret references from the configured secret facility.
6. Revalidate current authorization, tool permissions, tenant boundaries, budgets and deadline. A checkpoint does not grant permissions.
7. Reconcile every tool invocation whose outcome is pending or unknown.
8. Restore AgentContext using the existing allow-listed codec and restore the actual ReAct continuation cursor.
9. Restore attempt identity and advance fencing generation. Reject stale workers and stale writes.
10. Transition RECOVERING to RUNNING through the single lifecycle arbiter, then schedule continuation from the cursor.
11. Persist subsequent checkpoints with strictly increasing sequence and idempotent append semantics.

If any required state is absent, corrupt, truncated, incompatible or no longer authorized, fail explicitly. Do not manufacture a new agent execution from a partial AgentContext.

## 7. Tool side-effect semantics

Exactly-once execution of arbitrary external side effects cannot be promised by checkpointing alone.

Before dispatching a tool:
- persist an invocation identity and idempotency key;
- record the tool revision/schema digest and a safe reference to the validated input;
- record dispatch intent before the external side effect.

After dispatch:
- persist the result reference and terminal invocation state;
- use the tool's idempotency/reconciliation capability after uncertain failure;
- if outcome is indeterminate and the tool cannot reconcile, stop automatic replay and surface an operator/application decision.

The initial implementation may provide at-least-once delivery only for explicitly idempotent/reconcilable tools. Non-idempotent tools without reconciliation must block automatic recovery across an uncertain dispatch boundary.

Do not store full sensitive tool inputs/outputs in the checkpoint by default. Use protected payload storage and references with retention controls.

## 8. One authoritative checkpoint path

The Framework execution checkpoint store is the target authority.

Migration sequence:
1. Keep the current Runtime and legacy stores readable.
2. Add a lossless Runtime payload-to-Framework-envelope adapter with deterministic encoding and manifest generation.
3. Add compatibility tests that prove old Runtime checkpoints can be read/migrated without loss.
4. Switch new writes to the canonical Framework store only after adapter conformance and durable integration tests pass.
5. Use an outbox/reconciliation record if event ledger or audit projections cannot share the checkpoint transaction.
6. Retain the legacy AgentContext store as a read fallback for a documented compatibility window.
7. Remove legacy writes only after all supported readers and rollback procedures no longer depend on them.

Do not dual-write two equal authorities indefinitely. Do not mark PAUSED before the authoritative checkpoint commit.

## 9. Lifecycle arbitration and fencing

All live lifecycle transitions (start, pause request, pause completion, resume, cancel, complete, fail) must pass through one per-execution arbiter with compare-and-set/transaction semantics.

The arbiter must:
- reject illegal transitions;
- guarantee one terminal outcome wins;
- make duplicate/late callbacks idempotent;
- separate checkpoint hydration from live transitions;
- reject writes from a stale fencing generation;
- preserve a stable outcome for the caller even when callbacks race.

A persisted checkpoint restore is not a live transition and must use a restricted hydration path.

## 10. Implementation slices

| Slice | Scope | Exit evidence |
|---|---|---|
| M1.0 | Characterize current execution, checkpoint writers/readers, ReAct loop callback and safe points | Source call graph, characterization tests, explicit unsupported cases |
| M1.1 | Runtime recovery DTO and deterministic codec, reusing existing codec stack | Round-trip, compatibility, corruption, bounds and schema tests |
| M1.2 | Runtime encoded checkpoint-store integration using the current Runtime envelope/codecs (completed as a test slice; not a Framework-store adapter) | Runtime envelope/store round-trip and execution-identity consistency test; Framework adapter remains open |
| M1.3 | Immutable definition/provider/tool revision resolution | Restart test resolves same revisions or fails closed |
| M1.4 | Safe pause and continuation cursor | Pause test proves no further work occurs after PAUSED |
| M1.5 | Tool invocation ledger and reconciliation | Crash-before-dispatch, crash-after-dispatch, duplicate delivery and unknown-outcome tests |
| M1.6 | Worker lease/fencing and restart recovery | Two-worker race test; stale worker cannot write or invoke tools |
| M1.7 | Process-restart and deployment verification | Kill/restart test using configured durable store and documented failure model |

Do not implement all slices in one class or one PR. Keep codecs, resolvers, lifecycle arbitration, persistence adapters, tool ledger and recovery worker separate and composable.

## 11. Required tests

### Characterization and state
- Public service resume must continue the same logical run, not merely return RUNNING.
- Calling normal `execute()` after resume must not be used as a workaround.
- Pause request racing with model completion.
- Pause request racing with tool dispatch/return.
- Cancel racing with completion/failure.
- Duplicate and late callbacks preserve the winning terminal state.
- Failed checkpoint persistence never reports PAUSED.

### Serialization and compatibility
- Full AgentContext round-trip through the existing codecs.
- Stable definition revision, attempt ID, sequence, model/tool references and continuation cursor round-trip.
- Unknown schema, unknown tagged value, checksum mismatch, missing artifact and truncated history fail deterministically.
- Bounded payload size, history depth and artifact references.

### Side effects and concurrency
- Crash before tool dispatch.
- Crash after dispatch but before outcome persistence.
- Replay with same idempotency key.
- Unknown side-effect outcome blocks unsafe automatic replay.
- Two workers race to recover; only current fencing generation can mutate state or dispatch work.
- Stale checkpoint sequence and duplicate checkpoint ID are rejected.

### Integration
- Database restart test using the configured durable adapter.
- Re-authorize a resumed execution under changed permissions.
- Missing/revoked agent revision fails closed.
- Missing provider/model revision fails closed or uses an explicitly approved migration policy.
- Tenant A cannot load/resume Tenant B execution.
- Clean Framework and Runtime reactor builds against pinned commits.

## 12. M1 completion criteria

M1 is not complete until all of the following are evidenced:

- A single documented authoritative checkpoint envelope/store path.
- Real ReAct continuation cursor and tested safe-point semantics.
- Stable immutable definition and dependency resolution.
- Durable checkpoint integrity, sequence and schema compatibility.
- No status-only pause/resume behavior advertised as durable recovery.
- No unsafe replay of uncertain non-idempotent side effects.
- Execution lease/fencing prevents concurrent active recovery.
- Current authorization is re-evaluated on resume.
- Process termination/restart test passes against the declared durable storage configuration.
- Runtime and Framework CI/builds pass on pinned revisions.

Until then, advertise the capability accurately: lifecycle status restoration and context checkpointing are not equivalent to durable agent continuation.


## 13. M1.0 lifecycle characterization baseline

The Runtime test suite now characterizes three failure boundaries in `DurableAgentLifecycleTest` without changing production behavior:

1. **Resume is not continuation:** a reconstructed PAUSED execution can transition its in-memory state projection to RUNNING, but it does not persist a new lifecycle checkpoint. The durable store therefore remains PAUSED. Invoking the normal `execute()` entry point then fails its PENDING → RUNNING precondition. This makes both the unpersisted status transition and the missing ReAct continuation explicit.
2. **Sequential checkpoint stores can diverge:** pause first commits the lifecycle checkpoint, then writes the legacy AgentContext store. If the legacy write fails, pause reports the failure while the lifecycle store already contains PAUSED and the legacy store has no corresponding snapshot. This is a characterized partial commit, not an atomic dual-store protocol.
3. **Pause CAS race leaves a stale local projection:** when a competing terminal transition wins before pause's RUNNING → PAUSED compare-and-set, pause throws and the authoritative state is CANCELLED while the execution object's local status remains RUNNING. The test records this defect so a later fix can intentionally change the expected outcome.

These are characterization tests, not acceptance tests for desired recovery semantics. The follow-up implementation should replace the assertions that describe known defects with assertions for safe continuation, a single authoritative checkpoint commit, and reconciled lifecycle state. Do not remove the tests without preserving equivalent regression coverage.

**Validation status:** source and test changes have been prepared for CI; no local Maven execution was available in this step. The PR's CI result is the authority for compile/test status. The known gRPC full-reactor facade blocker remains separate; a focused `andalus-runtime-core` test job is required to validate M1.0 independently.


## 14. M1.1 Runtime continuation snapshot contract

The first M1.1 implementation slice adds `AgentContinuationSnapshot` as a Runtime-owned immutable value object. It is intentionally stored under the reserved `andalus.runtime.agent-continuation` checkpoint metadata key and encoded by the existing allow-listed `CheckpointValueCodec`. It does not add a second checkpoint envelope, serializer, persistence SPI, or Framework API.

The snapshot captures:
- execution, tenant, owner-subject and principal-type identity;
- stable agent ID, immutable revision identifier and SHA-256 definition digest;
- invocation ID and a normalized, credential-screened invocation map;
- effective iteration/token/deadline budget;
- an explicitly typed ReAct safe-point cursor and optional pending-operation reference;
- provider/model identity plus immutable configuration revision and digest;
- tool IDs, immutable revisions and schema digests.

Credential-like invocation keys are rejected recursively. Values are restricted to the existing checkpoint value algebra (null, strings, booleans, finite numbers, integers/decimals, instants, lists and string-keyed maps). Floating-point inputs are normalized to decimal values so encode/decode does not depend on Java floating-point representation. Definition, provider configuration and tool schema digests must be lowercase SHA-256 hex strings.

**Important boundary:** this DTO is not yet wired into `AgentExecutionService.resume`, `DefaultAgentExecution`, or the ReAct loop. In particular, the safe-point enum is a persisted contract vocabulary, not evidence that the current execution loop can emit or restore those safe points. Do not advertise durable continuation or activate automatic resume based on this DTO alone. M1.1 remains incomplete until the real loop produces the cursor, a consumer validates it against the current execution state, and round-trip tests run through the actual checkpoint envelope/store.

The current codec's schema-v2 envelope and nested metadata mechanism are reused unchanged. Unknown snapshot schema versions fail closed. Existing checkpoints without this metadata remain readable and are not silently upgraded to continuation-capable checkpoints.

**M1.1 validation status:** focused snapshot tests were added for allow-listed value-algebra round trips, decimal normalization, credential-like field rejection, digest validation, cursor bounds and schema rejection. They have not yet been executed locally. The merged M1.0 PR's CI failure is currently attributable to the all-module build reaching `andalus-api-grpc`, where the compiler cannot resolve the legacy `AndalusClient`, `AndalusCommandApi` and `WorkbenchCommandQuery` symbols; the same build also reports `AndalusServe` calling `GrpcSdkService` without its required `ModelCatalogReader` constructor argument. The focused Runtime Core tests therefore still need an independently runnable CI job or a corrected full-reactor build.


## 15. M1.2 encoded checkpoint-store integration

M1.2 adds an integration-level test through the existing `EncodedExecutionCheckpointStore` path. The test constructs an `ExecutionCheckpoint` with the continuation payload under `AgentContinuationSnapshot.METADATA_KEY`, saves it through the encoded store, reloads it from the value repository, and verifies the complete continuation snapshot is reconstructed. This exercises both the existing `ExecutionCheckpointEnvelopeCodec` metadata encoding and the store adapter; it does not introduce a new persistence mechanism.

The snapshot now also exposes `validateAgainst(ExecutionCheckpoint)`, which rejects a payload whose embedded execution ID differs from the lifecycle checkpoint carrying it. This is a consistency guard only. It does not replace tenant/owner authorization, principal revalidation, immutable revision resolution, or worker fencing during resume.

The integration test covers nested invocation values and decimal normalization in addition to execution identity, paused lifecycle status, provider/model revision, tool revision, budget and cursor. A separate negative test verifies that a snapshot cannot be associated with a different execution ID.

**M1.2 validation status:** merged as PR #359. The added tests were not run locally. CI run `50459495177` failed in the all-module build at `andalus-api-grpc` because legacy `AndalusPlatformApi`, `AndalusClient`, `AndalusCommandApi` and `WorkbenchCommandQuery` symbols cannot be resolved. The workflow's bootstrap and focused shadow-worker verification steps passed, but this is not evidence that the Runtime Core continuation tests ran or passed. A focused Runtime Core test job is still required.

**Scope correction:** M1.2 proves persistence through Runtime `EncodedExecutionCheckpointStore` → `ExecutionCheckpointEnvelopeCodec` → `CheckpointValueCodec` → `ExecutionCheckpointValueStore`. It does **not** implement or validate the Runtime-to-Framework `andalus-execution-api` checkpoint adapter described in section 8. That adapter remains a separate open migration item and must not be marked complete by PR #359.


## 16. M1.3 revision-resolution audit and readiness gate

M1.3 is defined as immutable definition/provider/tool revision resolution. The source audit of the current main snapshots found that the DTO vocabulary exists, but the runtime resolution contracts needed to honor it do not yet exist end to end.

### Agent definition

Framework AgentDefinition is a logical composition value. Its base Definition constructor assigns a generated ResourceId.AgentId; the definition does not expose a historical revision lookup API. Its descriptor derives a display version from Metadata.version() (defaulting to 1.0.0), but a semantic metadata version is not proof that an immutable content revision can be retrieved. Runtime's generic AgentRegistry is a specialization of GenericRegistry<AgentDefinition>, not a demonstrated revision-history store.

### Provider/model

Framework ModelRegistry exposes listModels(), findModel(modelId) and registerModel(spec). The default implementation is an in-memory map keyed by model ID and replaces the current entry on registration. It does not resolve a historical provider configuration revision or configuration digest. The Runtime resume path also currently constructs the resumed execution with an empty provider list.

### Tools

The current ToolRegistry contract and InMemoryToolRegistry resolve tools by current name and expose a current list. Registering a tool replaces the entry under its name. No revision-addressable tool/schema history or resolver was found in the audited path.

### Resume-path consequence

AgentExecutionService.resume(...) currently reads the lifecycle checkpoint, verifies the caller identity, resolves an AgentContext, constructs DefaultAgentExecution with a null AgentDefinition and empty provider list, and invokes the status-only resume() method. It does not parse AgentContinuationSnapshot or resolve any persisted revision references. Consequently, the snapshot's revision fields are currently descriptive metadata, not operationally enforced pins.

### M1.3 implementation gate

Do not synthesize immutable revisions from generated resource IDs, mutable registry keys, metadata display versions, current provider instances or current tool names. Do not silently fall back to the latest dependency when a requested historical revision is missing.

Before wiring recovery, the implementation must establish:

1. **Definition source of truth:** identify the authoritative host-owned definition store and its tenant-scoped immutable revision/read-by-revision contract. Preserve Framework's definition value semantics; do not turn AgentDefinition into a persistence repository.
2. **Provider/model pinning:** persist the resolved provider ID, model ID, provider configuration revision and digest. Define how provider configuration revisions are retained and how secret references are re-resolved without checkpointing credentials.
3. **Tool pinning:** persist stable tool identity, immutable implementation revision and schema digest. Define retention/revocation and a typed unavailable-revision result.
4. **Resolution boundary:** use the existing host/registry integration points where they can prove historical resolution. Add a narrow Runtime-local adapter contract only after the source-of-truth ownership is decided; do not add parallel generic registries or duplicate Framework SPIs.
5. **Tenant and policy checks:** resolve only within the checkpoint tenant and re-evaluate current permission, tool allow-list and revocation policy before any resumed operation.
6. **Failure semantics:** missing, revoked, incompatible or digest-mismatched revisions must fail closed with a typed recovery error. No automatic migration to latest is allowed unless an explicit, audited migration policy is selected.

### Exit tests

- Definition revision A is checkpointed; revision B becomes current; recovery resolves A, not B.
- Missing or revoked definition revision fails closed.
- Provider configuration revision A is checkpointed; a current configuration B cannot be substituted.
- Tool implementation/schema revision A is checkpointed; current revision B cannot be substituted.
- Digest mismatch, tenant mismatch and revoked permission fail before model/tool execution.
- The resolved immutable dependency set is recorded in the continuation context and remains stable for the lifetime of the recovered attempt.

**M1.3 status:** audit complete; implementation is blocked on identifying the authoritative immutable revision sources. No resolver SPI or production resume wiring is added in this slice. This is an intentional safety boundary, not a completed revision-resolution capability.

**Next:** decide the host-owned revision source for agent definitions and the provider/tool retention model; then implement the smallest adapter-backed resolution slice with restart tests. The Framework checkpoint-store adapter and lifecycle-store consistency work remain separately tracked and must not be conflated with M1.3.


## 17. M1.3 ownership decision — host-owned immutable definition history

### Decision

Agent definition history is owned by the host product/application that authors and governs the definition. Andalus Runtime consumes an immutable, tenant-scoped revision through a host adapter; Runtime must not become a second agent-definition repository or assume every host uses Wayang's storage model.

This keeps the boundaries explicit:

- **Host product:** owns authoring, draft/publish lifecycle, tenant/project authorization, immutable revision retention and revocation policy.
- **Andalus Runtime:** records the exact host revision identity and content digest in the continuation snapshot; asks the host adapter to resolve that exact revision during recovery; validates identity/digest and current execution policy before use.
- **Andalus Framework:** continues to provide the logical AgentDefinition value and portable contracts; it does not become a persistence repository.

### Concrete Wayang evidence

Wayang already has a concrete host-owned versioned definition store:

- `DefinitionStore` exposes tenant-scoped `getVersion(tenant, kind, id, version)` and `getLatest(...)`; draft edits use optimistic revision checks and `publish(...)` freezes the current draft as the next published version.
- `StoredDefinition` distinguishes editable draft (`version == 0`) from published versions (`version >= 1`) and takes a deep immutable snapshot of its JSON document.
- `JdbcDefinitionStore` persists published versions separately from drafts and resolves a requested tenant/kind/id/version coordinate.
- `DefinitionKind.AGENT` identifies the agent definition document type.
- `AgentSpecMapper` translates a Wayang `AgentSpec` into an Andalus `AgentDefinition`, but currently does not carry the `StoredDefinition` tenant/version coordinate or a canonical content digest into the mapped value.

Therefore, for Wayang-authored agents, the natural immutable coordinate is `(tenantId, DefinitionKind.AGENT, definitionId, publishedVersion)`. A recovery adapter may load the exact `StoredDefinition` version and then map its document to `AgentSpec`/`AgentDefinition`. It must not call `getLatest` when the checkpoint names a particular version.

Relevant implementation locations in the Wayang repository:

- `wayang-api-core/.../definition/DefinitionStore.java`
- `wayang-api-core/.../definition/StoredDefinition.java`
- `wayang-store-jdbc/.../JdbcDefinitionStore.java`
- `wayang-adapter-andalus/.../AgentSpecMapper.java`

### Digest and identity requirements before adapter implementation

The Wayang version coordinate is immutable within the store, but the continuation payload also requires a content digest. The adapter must define one canonical representation of the published document and compute SHA-256 over those canonical bytes. Do not hash `Map.toString()`, depend on map iteration order, or use the mutable draft revision as the published version.

The resolved identity must bind at least:

- host/provider namespace (so two hosts cannot collide on tenant/id/version);
- tenant ID;
- definition type (`AGENT` for Wayang);
- stable definition ID;
- immutable published version;
- canonical document digest;
- mapping/adapter compatibility version where translation semantics can affect execution.

At recovery, the adapter must load only that exact coordinate, recompute and compare the digest, map the same published document, and reject missing, revoked, incompatible or digest-mismatched revisions. Tenant and current authorization checks remain mandatory; a stored tenant ID is not an authorization grant.

### Limits of this decision

Wayang's `DefinitionStore` is a valid source for Wayang-authored definitions, not a universal Andalus definition store. The Runtime's existing `AgentDefinitionResolver` is an initial-invocation API REST boundary and does not yet expose historical revision resolution. The current `AgentSpecMapper` is pure mapping and does not provide persistence, authorization or revision pinning. No production recovery adapter is implemented by this decision.

Provider configuration and tool implementation history remain separate ownership decisions. Wayang's agent document references model and tool names; those names alone do not identify immutable provider configuration or tool implementation revisions. M1.3 must not be marked complete until those dependencies also have exact revision resolution and fail-closed tests.

### Next implementation slice

Implement the first adapter-backed vertical slice for Wayang-authored agent definitions only:

1. Define a host-neutral Runtime-local revision reference/adapter contract without adding persistence to Framework `AgentDefinition`.
2. Have the Wayang adapter resolve `DefinitionStore.getVersion` for the exact tenant/AGENT/id/version coordinate; never resolve latest during recovery.
3. Define canonical JSON bytes and SHA-256 digest for the published document; persist the host namespace, coordinate, digest and mapping compatibility version in the continuation snapshot through a versioned schema change.
4. Map the exact published document through the existing `AgentSpecMapper` and validate that the mapped logical agent identity matches the requested definition ID.
5. Add tests for A-to-B publish progression (recovery still resolves A), tenant isolation, missing version, digest mismatch, unsupported mapping version and revoked definition.
6. Keep provider/model and tool revision resolution explicitly incomplete; do not start ReAct continuation until the full dependency set is pinned.

**Decision status:** host-owned immutable history is the selected architecture. Wayang's `DefinitionStore` is the first concrete implementation candidate. The adapter, canonical digest contract, snapshot schema extension and restart tests remain implementation work.


## M1.3 — Host definition revision in continuation snapshot (schema v2)

Runtime continuation metadata is now schema version 2. It can carry an optional `hostDefinitionRevision` object containing host namespace, tenant, definition kind, definition ID, published version, canonical document SHA-256, and mapper compatibility version. The value is part of the existing `andalus.runtime.agent-continuation` metadata entry and continues to use the existing allow-listed checkpoint value codec; no new envelope or persistence SPI is introduced.

Schema version 1 remains readable and is not silently upgraded. A schema-v1 snapshot cannot claim a host revision. Schema-v2 snapshots without a host revision remain valid for non-Wayang hosts; Wayang-backed recovery must require the reference and resolve the exact published version through its host adapter before execution. Snapshot construction cross-checks tenant, agent ID, and definition digest between the generic continuation identity and the host revision coordinate.

Tests cover schema-v2 checkpoint-value round-trip with the Wayang revision coordinate and schema-v1 compatibility. This remains a persistence-contract slice only: no Wayang runtime adapter is injected into Andalus, no resume path consumes the new field, and authorization/revocation, provider/model, tool, and skill pinning remain prerequisites. Do not enable automatic continuation from the presence of this metadata alone.


## M1.3 provider/model and tool revision ownership audit (2026-12-24)

### Provider/model metadata is not provider configuration history

The current Framework contracts distinguish model metadata from provider execution configuration:

- `ModelSpec` describes model identity, capabilities, modalities, limits, pricing and locality. It has no immutable provider configuration revision or secret-reference revision.
- `ModelRegistry` exposes `listModels()`, `findModel(modelId)` and `registerModel(spec)`. `DefaultModelRegistry` stores entries in a mutable in-memory map keyed by model ID; registration replaces the current value.
- `ModelDescriptor` has an optional `revision`, but this is provider/model metadata supplied by a descriptor source. It is not defined as the revision of the provider's endpoint, credentials reference, routing policy, tenant binding, or plugin configuration.
- `ModelCatalogSnapshot` is an immutable point-in-time metadata view with a generation and capture time. Its generation identifies catalog publication, not an immutable provider configuration artifact. The catalog explicitly does not retain provider instances or define invocation handles.
- Runtime `ModelCatalogManager` atomically publishes metadata snapshots from descriptor sources and retains last-known-good descriptor batches. It does not retain the provider configuration that produced a model declaration.

Therefore neither `ModelSpec`, `ModelDescriptor.revision`, the model catalog generation, nor a mutable registry key is sufficient to resume a provider invocation reproducibly.

### Ownership decision

The host/application that configures and deploys an inference provider owns immutable provider configuration history. Andalus Runtime owns the checkpoint reference and recovery-time validation, not the provider's secret material or configuration database.

A provider configuration revision must identify the effective, non-secret configuration that changes invocation semantics, including as applicable: provider implementation identity and artifact/version, endpoint or deployment target, tenant/region routing, model alias resolution policy, request compatibility settings, and secret-reference identity/version. The checkpoint must never contain secret values, access tokens, API keys, or credential payloads.

The reference should be host-namespaced and tenant-scoped, and bind:
- provider ID and provider implementation identity;
- immutable provider configuration revision ID;
- canonical non-secret configuration digest;
- secret reference identifiers and version policy (not secret values);
- provider adapter compatibility version.

Recovery must resolve that exact configuration revision. If a secret manager cannot provide the same authorized secret version, the host must apply an explicit rotation compatibility policy or fail closed; silently resolving the latest secret is not deterministic recovery.

The host must also define retention and revocation semantics. Deleting a revision required by an active checkpoint must either be blocked by a retention reference/lease or make that checkpoint explicitly unrecoverable with a typed reason. A checkpoint reference itself never bypasses current authorization or emergency revocation.

### Tool implementation ownership

Tool identity/revision is owned by the host/plugin distribution system that installs and governs the tool implementation. A tool name, current registry entry, schema digest alone, or a mutable plugin registration is insufficient. The durable reference must bind tool ID, implementation artifact/version (or immutable deployment revision), schema digest, adapter compatibility version, and any required sandbox/runtime contract. Tool invocation IDs, idempotency keys and outcome ledger references remain separate execution facts.

The current recovery work must not create a second tool registry. The Runtime should resolve through the authoritative host/plugin lifecycle and existing tool contracts, but only after that lifecycle can address immutable implementation revisions and retention. Where it cannot, recovery must reject the dependency rather than use the current tool with the same name.

### Consequences for the continuation payload

The existing schema-v2 `providerModel` and `tools` records are reference-shaped fields, not proof of resolvability. In particular, `ProviderModelReference.configurationRevision` must be backed by a host-owned revision source before it is accepted for recovery. The current snapshot schema can carry identifiers and digests, but it does not yet encode secret-reference version policy or implementation artifact identity. Those fields must be designed from the actual host contracts before a further schema bump; do not overload `ModelDescriptor.revision` or `ModelCatalogSnapshot.generation`.

### Required implementation gates

1. Define the host-owned provider configuration revision record and exact-read API; include tenant and host namespace.
2. Define secret-reference pinning/rotation policy without persisting secret values.
3. Define provider artifact and adapter compatibility identity.
4. Define tool implementation revision and retention using the authoritative plugin/tool lifecycle.
5. Implement fail-closed exact resolution and current authorization/revocation checks before model/tool dispatch.
6. Add tests for configuration A checkpointed then B published, missing/revoked A, tenant isolation, digest mismatch, secret rotation policy, provider artifact mismatch, and tool implementation A versus B.
7. Only after all dependencies resolve should Runtime wire snapshot decoding into the actual ReAct continuation entry point.

**Status:** ownership boundary selected; current Framework model metadata and catalog contracts do not provide provider configuration history. Provider/tool resolver implementation remains open. This is an audit and design decision, not a claim that recovery is operational.

### PR #369 validation record

PR #369 is merged. Its CI run completed with failure in the full Maven reactor. The Runtime Core dependency-closure verification step succeeded and reported 33 shadow-worker tests passing; that output does not include `AgentContinuationSnapshotTest`, so the new snapshot tests are not confirmed as executed by that step. The full reactor later failed in unrelated agent-registration connection lifecycle, group, PostgreSQL and supervisor tests. Track those failures separately; do not attribute them to the snapshot change or mark the full CI green.


## 18. M1.4 safe-pause and continuation-cursor source audit (2026-12-25)

### Current execution behavior

The current DefaultAgentExecution source does not implement a cooperative pause protocol:

- execute() starts runAgentLoop(...) on the shared virtual-thread executor, stores the caller-facing activeFuture, and drives the ReAct agent until its listener reports completion or failure.
- pause() checks the local status, immediately transitions RUNNING -> PAUSED, updates the local status, writes the lifecycle checkpoint, and then writes the legacy AgentContext checkpoint. It does not request a pause from the running loop, wait for an active model stream/tool call, or wait for activeFuture to quiesce.
- The ReAct loop checks the cancellation token at selected boundaries. There is no corresponding pause-request signal or pause gate in the inspected loop.
- The checkpoint bridge persists AgentContext around model steps, but it does not expose a pause handshake, prove that no tool/model operation is active, or capture a resumable ReAct cursor.
- resume() only changes PAUSED -> RUNNING; it does not restart the loop or schedule continuation from a cursor.
- cancel() has a separate cooperative cancellation token. Cancellation semantics must not be reused as pause semantics because cancellation terminates the execution rather than suspending it.

Consequently, the current method can report PAUSED while the original ReAct loop is still active. The checkpoint may race with subsequent model/tool mutations, and a later resume still does not continue the original loop. This is a correctness blocker, not merely missing observability.

### Required Runtime-owned pause protocol

M1.4 must remain Runtime-owned and additive; do not introduce a second generic Framework lifecycle or workflow engine API.

1. Request: validate the authoritative lifecycle state and atomically record a pause request for the execution. The request must be visible to the loop and tool-dispatch boundary.
2. Admission stop: prevent new model/tool operations from being scheduled after the request is observed. A tool call already admitted must be tracked as in-flight.
3. Safe point: allow the active operation to finish only at an adapter-supported boundary. Initial scope should be between provider/tool operations. Do not claim that an arbitrary active provider stream or external tool process can be suspended.
4. Quiescence: wait for all admitted work to finish or return a typed timeout/unsupported result. Do not report PAUSED while callbacks or side effects can still mutate the execution.
5. Snapshot: capture the actual ReAct turn/step cursor and context at that safe point. The cursor must be emitted by the loop and validated by the continuation consumer; the current enum alone is not evidence.
6. Commit: persist the authoritative checkpoint before committing PAUSED. If persistence fails, keep the execution non-PAUSED and reconcile local state from the authoritative store.
7. Resume: reauthorize and resolve pinned dependencies, restore the cursor, and start a continuation entry point distinct from normal PENDING execution. A status transition alone is not resume.

A pause deadline must have explicit semantics. If a provider/tool cannot reach a supported safe point within that deadline, return a typed failure and leave the execution in a recoverable non-PAUSED state. Do not silently cancel an operation and call it paused.

### M1.4 acceptance tests

- Pause requested while idle between operations prevents the next operation from being scheduled.
- Pause requested during a provider stream does not report PAUSED until the stream reaches a supported boundary; timeout/unsupported behavior is typed.
- Pause requested during a tool call waits for completion and records its outcome before checkpointing.
- A tool/model callback arriving after PAUSED is rejected or reconciled; it cannot mutate the paused continuation.
- Checkpoint failure never reports PAUSED.
- Concurrent pause/resume/cancel/complete requests have one authoritative lifecycle winner and a reconciled local status.
- Resume restores the same loop cursor and continues exactly at the next safe operation; it does not call the normal PENDING-only execute entry point.
- A process restart test proves the behavior against the configured durable checkpoint store.

**M1.4 status (updated 2026-12-26):** the first cooperative safe-pause slice is implemented on branch `feat/m1-4-cooperative-react-pause-20261226`: Runtime-owned admission gating, deferred ReAct completion until provider-stream quiescence, tool callback completion before pause, a PAUSED checkpoint committed before lifecycle publication, and fail-closed `resume()` while continuation restoration is unavailable. Framework and coordinator unit tests were added. This is not yet durable process-restart recovery: the stored `completedModelSteps` value is a safe-point marker, not a complete ReAct continuation cursor; provider/tool revision resolution and restoration remain unimplemented. Crash durability depends on a configured durable `ExecutionCheckpointStore`; the default in-memory store is process-local. Do not claim resumability or enable automatic continuation until the remaining M1 gates and restart tests pass.

## 19. M1.5 tool invocation ledger and side-effect reconciliation source audit (2026-12-25)

### Existing contracts are not a recovery ledger

The Framework ToolExecutionLedger is an append-only audit port with a single record(ToolExecution) method. Its ToolExecution record contains execution/tenant/user/tool identity, normalized input, duration, cache-hit flag and timestamp. It has no stable per-call invocation ID, idempotency key, implementation revision, dispatch-intent state, result/outcome reference, lookup, conditional transition, lease/fencing token or reconciliation operation. The contract's “durable” comment does not establish a durable implementation or crash-recovery semantics.

Runtime DefaultAgentToolExecutor invokes recordToolExecution(...) after a cache hit or after a successful tool completion. It records a hash of normalized arguments and duration; it does not persist intent before dispatch. The optional ledger may be absent, and the execution path does not use it to decide whether a call may be replayed. Failure audit events are separate and do not provide an authoritative per-invocation state machine.

The MCP tool-call history is also not suitable for recovery:

- McpToolCallHistoryStore exposes append/list/count/statistics/prune/clear operations, not conditional invocation-state transitions or reconciliation.
- The current InMemoryMcpToolCallHistoryStore is process-local, bounded and retention-pruned.
- MCPToolExecutor calls the external MCP client first, records history afterward, and recovers history-write failure by returning the tool result. This intentionally makes history best-effort; it cannot prove whether a side effect occurred after a crash.
- The legacy tool-runtime ToolInvocationRecorder records a random UUID and request/result after execution. It is an audit record, not a stable pre-dispatch idempotency identity or replay guard.

Do not repurpose any of these audit/history contracts as the authoritative recovery ledger, and do not change their existing semantics as a shortcut.

### Required invocation state model

The recovery ledger must be separate from ordinary tool history and must support an atomic, tenant-scoped state machine. The eventual Runtime-owned contract should be designed only after the authoritative persistence/transaction boundary is selected.

Minimum record identity and immutable binding:

- stable invocation ID derived from the owning execution and the ReAct-emitted tool-call identity (not a random ID created after dispatch);
- tenant and execution identity;
- exact tool ID, implementation/deployment revision, schema digest and adapter compatibility version;
- stable idempotency key passed unchanged to the adapter;
- canonical argument digest and protected input reference (never a credential-bearing raw payload in general-purpose logs/checkpoints);
- attempt/lease/fencing generation and timestamps;
- terminal result/outcome reference with retention and access policy.

Required transitions:

- PREPARED: validated invocation identity and intent durably committed before external dispatch;
- DISPATCHING: dispatch admitted under the current execution fencing generation;
- SUCCEEDED / FAILED: known terminal result committed with a protected outcome reference;
- UNKNOWN: dispatch may have crossed the external side-effect boundary but no authoritative result was committed.

A stale worker must not transition an invocation after a newer fencing generation owns the execution. Reusing an invocation ID with a different tenant, tool revision or argument digest must fail closed.

### Recovery semantics

- If the durable state proves dispatch never began, the same prepared invocation may be dispatched.
- If the adapter supports idempotency, retry only with the exact same key and pinned tool revision.
- If the adapter supports lookup/reconciliation, query the external system before deciding whether to retry.
- If the side effect may have occurred and the adapter cannot prove the outcome or deduplicate the request, retain UNKNOWN, block automatic replay, and surface an operator/application decision.
- A recorded success is returned/reused; it is never executed again merely because the agent process restarted.
- “Exactly once” must not be claimed for arbitrary external tools. The supported guarantee is adapter-specific idempotency/reconciliation plus fail-closed handling of indeterminate outcomes.

### M1.5 exit tests

- Intent is durable before the adapter is called.
- Crash before dispatch is safely recoverable.
- Crash after external success but before result commit becomes UNKNOWN and is never blindly replayed.
- Completed invocation is reused without a second external call.
- Same idempotency key is reused across retry/recovery for the same invocation.
- Argument digest, tenant, tool revision or schema mismatch is rejected.
- Concurrent workers cannot dispatch or commit under stale fencing generations.
- Non-idempotent, non-reconcilable tools fail closed when recovery encounters an uncertain dispatch boundary.
- Ledger persistence failure prevents dispatch; audit/history persistence failure remains separately observable and must not be confused with the authoritative ledger.

**M1.5 status:** source audit complete; no recovery-grade invocation ledger or end-to-end reconciliation path was found in the inspected Runtime/Framework execution path. Existing Framework ToolExecutionLedger, MCP history and legacy ToolInvocationRecorder remain audit-oriented. Do not add a duplicate generic Framework ledger SPI until Runtime persistence ownership and adapter contracts are reviewed; do not wire automatic replay.


## 20. M1.4 cooperative safe-pause implementation slice (2026-12-26)

The first code slice introduces a Runtime-owned pause admission gate and a Framework bridge without adding a second generic Framework lifecycle API.

### Implemented behavior

- `BaseReActAgent.PauseBridge` lets Runtime decide whether a new provider operation may be admitted and receive a safe-point callback.
- `ReActAgent` now defers `onDone` until the provider stream has completed. Tool execution and result-history updates remain within the callback, but the next model step is scheduled only after the enclosing provider stream has quiesced.
- A pause request that wins before provider admission prevents that provider operation from starting.
- A pause request during a provider stream is observed after stream completion. A tool callback already in progress is allowed to finish, its result is appended/checkpointed, and the next model operation is not scheduled.
- If the provider stream has already produced a final `MessageStop` without a tool continuation, normal completion wins over a late pause request; the final response is not discarded to manufacture a pause point.
- Runtime persists an intended `PAUSED` checkpoint before publishing the live `RUNNING -> PAUSED` transition. A best-effort state-store checkpoint-pointer refresh and legacy AgentContext checkpoint follow; failure of either secondary write does not erase the already committed PAUSED checkpoint.
- Cancellation withdraws a pending pause request and remains a distinct terminating signal.
- `resume()` now fails closed with `UnsupportedOperationException` rather than falsely changing PAUSED to RUNNING without restoring the ReAct loop.

### Deliberate limits

- The checkpoint currently records `completedModelSteps` and the `BETWEEN_PROVIDER_OPERATIONS` boundary. It is not the typed ReAct cursor required for continuation and must not be used to restart the loop.
- The active `CompletionStage` remains pending while the execution is paused. Cancellation remains available; continuation scheduling is a separate future slice.
- The pause wait has a 30-second bound. If no safe point is reached and commit has not started, the request is withdrawn and the execution continues. If commit has started, the caller waits for that commit to resolve.
- Provider adapters must honor the stream completion contract: completion must not resolve while callbacks can still mutate the agent. Adapter-specific stream cancellation/suspension is not implied.
- An in-memory checkpoint store is not crash durable. Restart recovery requires a configured durable store and a separate continuation restoration implementation.

### Added tests

- Framework ReAct tests cover pause requested during a stream and pause requested before provider admission.
- Runtime coordinator tests cover admission closure, one-time safe-point commit, commit failure/retry and request withdrawal.

### Remaining M1.4 exit gates

- Capture a typed ReAct cursor including pending tool-call identity and exact conversation position, not only a model-step count.
- Persist/restore the cursor with a versioned codec and validate it against the restored AgentContext.
- Add an explicit continuation entry point that starts from the cursor without replaying the original user prompt or completed tool calls.
- Add Runtime integration tests proving checkpoint-before-status ordering, tool completion before pause, timeout behavior and cancel/pause races.
- Run the Framework and Runtime module test suites and process-restart tests against the configured durable store.

**Status:** cooperative safe-point barrier merged in PR #394; continuation restoration remains blocked. `resume()` intentionally remains disabled until that contract exists.


## 21. M1.4 ReAct continuation cursor source audit (2026-12-26)

This audit inspects the current Framework message/memory contracts and the merged cooperative-pause implementation before introducing a cursor codec. It is a source audit, not an executable continuation implementation.

### Current conversation state is separate from AgentContext

- `Agent` exposes `Memory<ChatMessage>`; the SPI supports only `addMessage`, `getHistory` and `clear`. The current history is the actual ordered input consumed by `ReActAgent.executeLoop`.
- `AgentContext` has variables, attributes, artifacts and context history, but no typed field for the active `Memory<ChatMessage>` transcript. Saving AgentContext alone therefore does not prove that the ReAct conversation can be reconstructed.
- `DefaultAgentExecution.commitPauseAtSafePoint` currently checkpoints AgentContext plus a model-step marker. It does not serialize `agent.getMemory().getHistory()`. A PAUSED checkpoint can consequently lack the exact provider message history required to continue.

### Message payload is richer than the existing checkpoint value algebra

- `ChatMessage` is a final class with `Role.USER/ASSISTANT` and a list of `ContentPart`; it is not itself an allow-listed checkpoint value.
- `ContentPart` is sealed and currently includes `Text`, `Image(Artifact)`, `ToolUse(id,name,input)` and `ToolResult(toolUseId,content,isError)`, each with metadata.
- The existing `CheckpointValueCodec` accepts primitives, numbers, strings, instants, UUIDs, bytes, lists and string-key maps. It rejects arbitrary record/object instances such as ChatMessage, ContentPart and Artifact. Do not serialize these objects by Java serialization or reflective field walking.
- A future cursor codec must explicitly map message roles and each supported content variant into a versioned primitive/map/list representation. Image content must use a durable, tenant-authorized artifact reference; if no such reference exists, checkpoint creation must fail closed rather than drop or inline an arbitrary Artifact object.

### Tool-call transcript and identity gaps

- This was the source-audit state before the transcript-capture implementation merged in PR #402. The current loop now records assistant `ToolUse` before dispatch and matching `ToolResult` after the known outcome (see section 23). The active tool-name correlation still needs to be keyed by provider-emitted call ID rather than a single mutable callback-local slot; see section 24.
- `buildInvocation` creates an anonymous `ToolInvocation` whose default `invocationId()` is based on `System.nanoTime()`; this is not a stable recovery identity. The provider's `toolEnd.id()` is the stable tool-call identity available at this boundary and must be preserved explicitly.
- The current safe point is reached after the provider stream and nested tool callback complete. The cursor must represent the exact post-tool-result history and next model-step position; it must not replay the original user prompt, a completed tool, or a result append.

### Required additive implementation sequence

1. Define a Framework-owned, provider-neutral conversation snapshot DTO (or equivalent existing contract if found) with explicit variants for text, tool-use, tool-result and durable artifact references. Keep Runtime-specific checkpoint metadata and codec orchestration in Runtime.
2. Add a ReAct loop snapshot/restore seam that captures the exact ordered memory history, turn index, model-step index, last completed provider operation, and pending operation identity (empty at the current between-provider-operations safe point). Do not infer the cursor solely from `completedModelSteps`.
3. Record the assistant tool-use event in the conversation history before its result, using the provider-emitted tool-call ID. Preserve existing history semantics and add compatibility tests for provider adapters.
4. Encode only the explicit DTO algebra through `CheckpointValueCodec`; version the cursor independently or through a documented continuation schema migration. Validate tenant/execution binding, history ordering, tool-call/result pairing, content limits, artifact authorization and dependency revisions on restore.
5. Restore the memory before entering a dedicated continuation method. That method must resume from the saved cursor and must not call `send(originalUserInput)` or normal PENDING-only execution.
6. Add round-trip, legacy schema, tool-use/result pairing, image artifact reference, malformed/oversized transcript, no-replay and process-restart tests before enabling `resume()`.

Do not make the cursor codec silently flatten unsupported content to text, discard metadata, or substitute a current artifact/provider/tool revision. Keep `resume()` fail-closed until the complete restore path is tested.

### PR #394 validation record

PR #394 is merged. Its CI run failed at the separately checked-out Aljabr dependency task `:aljabr:plugins:ml:aljabr-tensor:compileJava` with unresolved symbols; the workflow skipped the Framework/Runtime reactor build and produced no Surefire reports. The failure does not establish a regression in the pause code, but it also does not validate the newly added pause tests. Track dependency-build repair separately and rerun targeted Framework and Runtime tests before treating this slice as validated.

**M1.4 cursor status:** source audit complete; no typed conversation cursor or continuation restoration implemented. The next code change should begin with the explicit message snapshot contract and history fidelity, not a guessed cursor field added to Runtime metadata.


## 22. M1.4 versioned conversation snapshot contract (2026-12-26)

The first additive Framework contract is implemented on branch `feat/m1-4-conversation-snapshot-contract-20261226` in `andalus-provider` as `ConversationSnapshot` (schema v1).

### Contract behavior

- Captures ordered USER/ASSISTANT messages and ordered content variants: text, image, tool-use and tool-result. It retains per-part metadata and tool input values.
- Converts to/from an explicit primitive/map/list representation accepted by Runtime `CheckpointValueCodec`; it does not use Java serialization or reflective object traversal.
- Rejects unknown schema versions, unknown content variants, missing/extra fields, unsupported metadata object types, cyclic metadata, non-finite numeric metadata, and configured message/part/text/depth overflows.
- Image payload bytes and Artifact objects are never embedded. Image capture requires a host-supplied resolver that returns a tenant-scoped artifact ID, SHA-256 digest and media type. Restore requires a host-supplied resolver; that host must enforce tenant authorization and verify the referenced immutable artifact.
- The snapshot constructor and parser are explicit schema-v1 contracts. Any future change to the encoded field names or variant shapes requires a schema migration; do not silently reinterpret schema v1.

### Deliberate limits

- This is a transcript value contract only. It is not yet written into `ExecutionCheckpoint`, wired to `DefaultAgentExecution`, or attached to the ReAct pause callback.
- ReAct history fidelity is addressed by the follow-up implementation recorded in section 23: the assistant ToolUse is appended before tool dispatch, followed by its matching ToolResult when the outcome is known. This remains dependent on the provider emitting a valid ToolUseStart/ToolUseEnd pair.
- It is not a loop cursor: it has no step/turn position, pending-operation identity, pinned dependencies, execution/tenant binding or restore entry point.
- The Framework module tests were added but have not yet been run in CI. PR #394's earlier workflow failed before Framework/Runtime tests because the external Aljabr dependency did not compile.
- Do not enable `resume()` or claim process-restart recovery based on this contract alone.

### Tests added

- Ordered text/tool-use/tool-result transcript round-trip through the primitive value algebra.
- Tenant-scoped artifact reference round-trip and explicit host resolver behavior.
- Rejection of image capture without a durable reference resolver.
- Rejection of unsupported metadata and unknown schema/content variants.
- Numeric metadata preservation.

**M1.4 status:** schema-v1 transcript DTO and codec boundary implemented; ReAct history fidelity is addressed by section 23. Runtime checkpoint integration, typed loop cursor, continuation restoration, dependency resolution and durable restart verification remain open.


## 23. M1.4 ReAct tool transcript fidelity (2026-12-26)

The additive ReAct history slice is implemented on branch `fix/react-tool-transcript-fidelity-20261226`.

### Behavior

- Track tool names by provider-emitted call ID rather than one callback-wide “current tool” slot. This prevents an interleaved or multi-call stream from accidentally associating a ToolUseEnd with the most recently started, unrelated tool.
- When a valid ToolUseEnd is received and the tool is resolved, append an assistant message containing `ContentPart.ToolUse` with the exact provider call ID, tool name and parsed input before dispatching the tool.
- Append the existing user-role ToolResult message only after the tool returns a known result. Its `toolUseId` is the same provider-emitted ID.
- If dispatch throws or is cancelled before an outcome is known, retain the ToolUse without fabricating a result. This is intentionally an unresolved invocation, not evidence of a failed external side effect.
- Preserve existing ToolResult role and payload behavior; no provider adapter, Memory SPI, or public DTO contract is changed.

### Validation added

- Framework ReAct test exercises a provider tool-call cycle, verifies assistant ToolUse precedes the matching ToolResult, verifies exact ID/name/input preservation, and checks the next provider request receives that complete history.
- The test has been added but has not yet been executed. Existing external Aljabr build failures have prevented reliable Framework/Runtime CI validation in the preceding recovery slices.

### Limits

This repairs transcript fidelity for the existing synchronous tool-dispatch path. It does not add a durable invocation ledger, guarantee exactly-once side effects, model parallel tool execution as one grouped assistant message, or enable resume. The typed cursor, dependency pinning, authoritative durable checkpoint adapter and restart tests remain required.
**M1.4 status:** schema-v1 transcript DTO and codec boundary implemented; ReAct history fidelity, Runtime checkpoint integration, typed loop cursor, continuation restoration, dependency resolution and durable restart verification remain open.


## 23. M1.4 conversation snapshot credential-field guard (2026-12-26)

The schema-v1 snapshot now rejects credential-like field names recursively in every map copied into the snapshot value algebra, including tool inputs and per-content metadata.

- Key matching normalizes case and separators, then rejects password/passphrase, secret, credential, authorization, private-key, API-key, access-key, access-token, refresh-token, ID-token, bearer-token, session-cookie, signing-key and encryption-key field names.
- Ordinary accounting fields such as `max_tokens` and `token_count` remain valid; a generic `token` substring is not treated as a credential.
- The same recursive validator is used when constructing snapshot part records, capturing live messages and decoding the persisted value representation, so a malicious persisted value cannot bypass the guard.
- Tests cover nested tool input, nested metadata, and non-credential token accounting fields.

This is a structural field-name guard only. It is not secret detection or redaction of free-form message text, tool-result content, or secrets embedded in arbitrary strings. Hosts must classify/redact transcript content before checkpointing according to their data-handling policy. Do not claim that the snapshot contract guarantees all secrets are removed.
## 23. M1.4 Runtime transcript capture at the cooperative pause barrier (2026-12-26)

The Runtime integration slice is implemented on branch `feat/m1-4-runtime-persist-conversation-on-pause-20261226`.

### Implemented behavior

- Added Framework `InMemoryChatMessageMemory`, a synchronized per-execution `Memory<ChatMessage>` implementation that preserves ordered history and never silently windows or evicts old messages.
- Runtime now supplies this memory to the ReAct agent it builds. Previously the builder left memory unset, so the agent retained no ordered transcript across provider/tool turns.
- ReAct now appends assistant text output to memory after provider-stream quiescence. Before dispatching a tool, it appends the assistant message containing any preceding text and the provider-emitted `ToolUse(id,name,input)`; the matching `ToolResult(toolUseId,...)` remains appended after tool completion.
- At the cooperative safe point, Runtime captures the exact current `Memory<ChatMessage>` history using Framework `ConversationSnapshot` and stores its primitive value representation under `andalus.runtime.conversation-snapshot` in the authoritative PAUSED `ExecutionCheckpoint`.
- Snapshot capture happens before the PAUSED checkpoint is saved and before the live RUNNING-to-PAUSED lifecycle transition. If capture fails, the PAUSED checkpoint is not published.

### Deliberate limits

- Runtime currently supplies no image-artifact resolver. If the transcript contains image content, `ConversationSnapshot.capture(..., null)` rejects it and the pause commit fails closed; it does not drop the image or store artifact bytes.
- The transcript is captured from per-execution in-memory history. It is not a replacement for the configured durable `ExecutionCheckpointStore`; the configured store must persist the checkpoint metadata.
- The new memory implementation is not an eviction/windowing policy. Very long conversations may exceed the snapshot contract's configured bounds and then pause fails rather than truncating history.
- The snapshot is stored as a separate checkpoint metadata value. It is not yet folded into `AgentContinuationSnapshot` schema evolution, and it does not include a typed ReAct turn/step cursor or exact pinned dependency handles.
- `resume()` remains fail-closed. No continuation restore entry point, side-effect reconciliation, or process-restart resume test is implemented by this slice.

### Tests added

- Framework memory preserves order and does not evict history.
- ReAct stores assistant text and the assistant ToolUse event before its matching ToolResult.
- Runtime integration pauses an active execution and verifies that the authoritative PAUSED checkpoint contains the exact ordered user/assistant transcript while the active execution future remains pending.

**M1.4 status:** the transcript is now present in the pause checkpoint for supported text/tool content. Image artifact resolution, schema integration with the broader continuation snapshot, typed cursor capture/restore, dependency resolution, tool invocation reconciliation, and durable process-restart recovery remain open.


### CI dependency blocker observed before this slice

The merged PR #398 workflow run `51904304887` failed before the Runtime Core module was reached. Maven stopped in `andalus-inference-provider-bridge-quarkus` because `AndalusInferenceRuntimeProducer` passes the `InferenceRuntime` interface where `DefaultInferenceRuntime` is required (source lines 47 and 68 in that run); Runtime Core and its tests were skipped. This is an existing reactor compile blocker outside the transcript changes. Do not interpret that workflow as validating or rejecting this slice; rerun targeted Framework Agent and Runtime Core tests after the bridge compilation issue is corrected.


## 24. M1.4 provider tool-call ID correlation hardening (2026-12-27)

The transcript-capture implementation in PR #402 preserves the provider-emitted ID in each assistant `ToolUse` and corresponding `ToolResult`. A follow-up source review found a separate interleaving defect: `ReActAgent` retained only one mutable current tool name while consuming provider events. If a provider emits multiple `ToolUseStart` events before their corresponding `ToolUseEnd` events, an earlier end event could be dispatched using the most recently observed tool name.

The correction associates each start event's tool name with its exact provider call ID and removes that mapping when the matching end event arrives. A regression test emits two starts before either end and verifies that both ToolUse names, tool dispatches and ToolResult IDs remain paired.

This hardening is not a durable tool invocation ledger and does not establish exactly-once execution. It also does not implement grouped parallel tool-call message semantics: the current callback path still handles each completed tool event synchronously. The typed continuation cursor, pending-call semantics, side-effect reconciliation and resume gates remain unchanged.


## 25. M1.4 transcript append uniqueness correction (2026-12-27)

A follow-up review of the merged transcript work found two competing assistant `ToolUse` append paths in `ReActAgent.handleToolEnd`. The first path already combines any preceding streamed assistant text and the exact provider `ToolUse(id,name,input)` in one assistant message. The second path appended the same tool request again and redeclared the local arguments variable, making the method uncompilable.

The correction retains the combined single append path and removes the duplicate declaration/append. Regression coverage now drives one complete ReAct execution and verifies the exact four-message sequence: user request, one assistant message containing text plus one ToolUse, the matching ToolResult, and the final assistant text. A second test covers interleaved provider call IDs. Tests must compile and execute in CI before this correction is considered validated.

This does not change the cursor or recovery contract. It is a transcript integrity and compilation correction only.


## 25. Group provider tool calls into protocol-faithful transcript turns

A single provider response may contain multiple tool-use blocks. Runtime transcript history must preserve the provider protocol shape:

- Append one assistant message containing the response text (when present) and every tool-use part from that provider response.
- Append one following user message containing the corresponding tool-result parts, preserving provider call IDs and result order.
- Do not split parallel tool-use blocks into separate assistant messages interleaved with tool-result messages. Such a transcript no longer represents the original assistant turn and may be rejected or misinterpreted by provider adapters on the next request.
- Publish the grouped messages only after the provider stream and its tool callbacks have quiesced. Save the post-tool checkpoint after the grouped result message is appended, not once per individual tool.
- Preserve the existing fail-closed behavior for incomplete tool dispatch/cancellation. Do not fabricate a successful tool result when no outcome is known.

The ReAct conversation-history regression test now exercises two interleaved provider call IDs and asserts the grouped assistant/tool-result message shape. This test is added but must be executed by CI before this behavior is considered validated.



## 26. M1.4 typed ReAct cursor capture (2026-12-27)

The pause checkpoint now stores a versioned, typed ReAct cursor under `andalus.runtime.react-cursor`, alongside the exact Framework `ConversationSnapshot`.

The cursor records:
- `turnIndex`: the number of conversation messages captured at the quiesced checkpoint boundary;
- `stepIndex`: the completed provider-step count reported by the ReAct safe-point callback;
- `safePoint`: `BETWEEN_PROVIDER_OPERATIONS`, meaning the provider stream and nested tool callbacks have quiesced and the next loop action would be a model operation;
- `pendingOperationId`: null at this supported safe point. A non-null value is reserved for a future explicitly modeled pending operation and is never inferred.

The cursor has its own schema version and strict decoder. Unknown cursor versions and unsupported safe-point names fail closed. The cursor is stored separately from `AgentContinuationSnapshot` because the latter still requires immutable agent, provider/model and tool revision references that the current live execution path cannot yet prove.

This is an incremental continuation-position contract, not a complete recovery payload. It does not prove that dependencies can be resolved after restart, authorize replay, reconcile tool side effects, or restore the ReAct loop. `resume()` remains fail-closed.

A Runtime integration regression test asserts the cursor's transcript boundary, completed-step count, safe-point kind and absence of a pending operation in the PAUSED checkpoint.



## M1.5 continuation-to-checkpoint identity binding (2026-12-27)

`AgentContinuationSnapshot.validateAgainst` now checks more than execution ID. It requires the lifecycle checkpoint to carry matching tenant ID, agent ID, principal type and principal subject metadata, and requires its separately persisted typed ReAct cursor to exactly equal the continuation snapshot cursor.

This is an integrity/binding check, not an authorization decision. A future resume path must still re-authorize the current principal, verify current tenant access, resolve immutable host/agent/provider/tool revisions, and reconcile side effects. Missing identity or cursor evidence fails closed; the method does not fill gaps from defaults or infer identity from the serialized transcript.

Regression tests cover matching identity, a different principal, a different cursor, and missing checkpoint identity evidence. Legacy continuation schemas remain decodable; they cannot pass this stricter lifecycle binding check unless the corresponding checkpoint evidence exists.

## M1.6 immutable dependency identity source audit (2026-12-27)

The next implementation gate is an evidence-based dependency pinning contract. A source audit of the current Runtime/Framework execution path found that the continuation value object can represent revisions, but the normal AgentExecutionService -> DefaultAgentExecution path does not yet supply enough authoritative revision evidence to populate it safely.

### Agent definition identity

- AgentExecutionService.createToolExecutionContext currently records agent.id().value().asString() as the execution's agentId. AgentDefinition separately exposes AgentIdentity.id(), whose contract describes a stable logical identity.
- AgentDefinition is constructed with a generated ResourceId.AgentId(Id.random()). That resource instance ID is not a safe substitute for the stable logical identity across definition reconstruction or process restart.
- AgentDefinition.descriptor() exposes metadata version, but a semantic version alone is not an immutable content identity. The continuation requires an agent revision and definition SHA-256; neither should be synthesized from a generated resource ID or display metadata.
- The existing HostDefinitionRevision value can carry a tenant-scoped published host definition version, document digest and mapper compatibility version. The normal Runtime creation path does not currently resolve and attach that host-owned revision.

### Provider/model identity

- The live path selects a Provider and model through ModelRouter / InferencePlan. The provider contract supplies Provider.id(); the selected model is available from the plan.
- ProviderInvocationContext already models an optional modelRevision, but its current contract explicitly permits that value to be unknown. The execution builder currently supplies the selected model ID, not a proven immutable model revision or provider configuration revision/digest.
- Provider IDs and model names identify routing targets; they do not prove that credentials-free provider configuration or model behavior can be reconstructed identically after restart.

### Tool identity

- Runtime obtains callable tools from AgentToolExecutor.ToolAware.availableTools(), filtered by the agent allow-list.
- ToolDescriptor exposes a tool name/ID, version and input schema. Its default tool ID is derived from the name. Those fields can identify a declared contract, but do not by themselves pin the exact implementation artifact/build or prove that the same implementation will be loaded after restart.
- The current execution path has no durable, authoritative per-tool implementation revision plus schema digest resolution step. Do not infer implementation identity from Java class name, package, CDI bean name or current registry contents.

### Required boundary and decision

- Keep ownership with the existing systems: the host (including Wayang) owns published agent-definition revisions; provider/configuration owners supply provider and model revision evidence; the authoritative tool/plugin installation catalog supplies tool implementation identity.
- Runtime should consume immutable references and verify them. It must not become a second agent-definition, provider-configuration or tool/plugin registry.
- A continuation snapshot may be created only when every required reference is present, tenant-bound where applicable, digest-verified and resolvable by its owning system. Missing or unknown revision evidence is a hard recovery blocker, not a value to fill with a mutable current version.
- Before implementing the resolver, reconcile the Runtime's current agentId use of generated AgentDefinition.id() with the stable AgentIdentity.id() contract. This is a compatibility-sensitive identity correction: audit existing persistence, policy, workspace, telemetry and API consumers before changing it.
- Resume remains fail-closed. No resolver SPI, generic registry, guessed revision, or fallback-to-latest behavior is approved by this audit.

**M1.6 status:** source audit complete; no new runtime API or resolver is introduced. The next implementation must be a narrow adapter over the existing host/provider/plugin ownership boundaries, after stable agent identity compatibility is resolved.

## M1.7 agent logical identity compatibility audit (2026-12-27)

The M1.6 identity warning has been traced through the current definition, REST selection, Runtime context and workspace boundary. The result is not a safe one-line substitution: the code currently mixes three different identifiers.

### Identifier roles observed

1. **Logical agent identity** — `AgentDefinition.identity().id()` is the stable agent identifier. `AgentIdentity` explicitly defines it independently of tenant, deployment, process and runtime. `RuntimeAgentClient` resolves a requested API `agentId` and rejects a definition whose logical identity does not exactly match that request.
2. **Definition resource instance ID** — `AgentDefinition` calls `super(new ResourceId.AgentId(Id.random()), ...)`, so every newly constructed definition receives a fresh resource ID. `AgentDefinition.descriptor()` currently exports this generated resource ID as `descriptorId`; it is therefore not stable across reconstruction.
3. **Execution identity** — `ExecutionIdentity.executionId()` is the per-run identity and is already distinct. It must not be conflated with either agent identifier.

### Compatibility consumers confirmed

- REST agent selection uses the logical ID: `RuntimeAgentClient.execute(..., agentId)` calls the tenant-aware `AgentDefinitionResolver` and verifies `agentId.equals(resolved.identity().id())` before execution.
- Runtime tool context currently defaults `agentId` from the generated `AgentDefinition.id()` resource ID. That value is passed into `WorkspaceRequest` and therefore becomes an input to application-owned workspace mapping. This differs from the logical ID used by REST selection.
- `AgentExecutionService.createToolExecutionContext(..., String agentId, ...)` also has an explicit logical-ID-capable overload. Existing workspace resolver tests use this overload with a caller-supplied stable string, so changing the default overload would alter behavior for applications that key workspace mapping on the old generated resource ID.
- `AgentDefinition.descriptor()` currently uses the generated resource ID. Consumers of descriptor IDs may consequently be relying on an instance identifier, even though API-level agent selection uses the logical ID.
- `AgentDefinitionTest` asserts logical identity but does not assert resource-ID stability or descriptor-ID semantics. No migration compatibility test currently covers reconstruction of the same logical agent definition.

### Decision: do not silently substitute IDs

- Keep `AgentDefinition.id()` as the existing generated resource/resource-instance ID for now; changing the base `Definition` identity is out of scope.
- Treat `AgentDefinition.identity().id()` as the canonical logical agent key for API selection, tenant-scoped host lookup and future continuation identity.
- Before changing the Runtime default workspace key or descriptor ID, introduce an explicit, documented compatibility path. Do not silently reinterpret an existing `agentId` field that application resolvers may persist or use for isolation.
- For recovery, persist both logical agent ID and definition resource ID only if the latter is actually needed for diagnostics/reference. Bind the logical ID to the immutable host-owned revision; never use a freshly generated resource ID as the revision or as a restart lookup key.
- Add migration tests for two reconstructed definitions with the same `AgentIdentity` but different generated resource IDs, plus tests proving resolver/workspace and descriptor behavior across the compatibility transition.
- The host resolver remains responsible for tenant-scoped resolution and authorization. A globally stable logical ID is not itself a tenant boundary or authorization grant.

**M1.7 status:** compatibility audit complete; no runtime ID behavior changed. The next implementation slice should make logical and resource identity explicit in continuation metadata and tests, then migrate only consumers whose contract is confirmed. Do not change workspace resolver semantics or public descriptor IDs until a compatibility strategy is agreed and covered by tests.


## M1.8 explicit logical and resource identity checkpoint evidence (2026-12-27)

The Runtime pause and ordinary lifecycle checkpoint writers now persist two additional, separately named metadata values sourced directly from the active `AgentDefinition`:

- `andalus.runtime.logical-agent-id` — `AgentDefinition.identity().id()`, the stable logical agent key.
- `andalus.runtime.agent-definition-resource-id` — `AgentDefinition.id().value().asString()`, the generated definition resource instance ID.

The existing `agentId` metadata remains sourced from `AgentToolExecutionContext.agentId()` and is not reinterpreted or replaced. This preserves application-owned workspace resolver compatibility. The new resource ID is diagnostic/reference evidence only; it is not a restart-stable key, immutable revision, or authorization grant.

A focused pause-checkpoint test verifies all three values remain distinct by meaning and that the existing `agentId` contract is unchanged. This is metadata groundwork only: pause still does not construct a complete `AgentContinuationSnapshot`, and resume remains fail-closed until exact dependency resolution, authorization and side-effect reconciliation are implemented.

**M1.8 status:** explicit identity evidence is written to lifecycle checkpoints; no public API, descriptor ID, workspace resolver input, or resume behavior changes.


## M1.9 continuation snapshot schema 3 identity binding (2026-12-28)

Continuation schema 3 now carries three distinct agent identifiers:

- `agentId`: the existing workspace-facing/lifecycle identity, retained unchanged for compatibility.
- `logicalAgentId`: the stable `AgentDefinition.identity().id()` used for tenant-scoped host definition resolution.
- `definitionResourceId`: the generated `AgentDefinition.id()` resource instance ID, retained only as diagnostic/reference evidence.

Schema 3 requires both new identity fields. Serialization emits them explicitly; decoding schema 1 and 2 leaves them absent rather than inventing values. Schema 1/2 constructor and decoding compatibility is retained. When a schema 3 snapshot is bound to a lifecycle checkpoint, validation requires exact matches for the legacy `agentId`, logical-agent metadata and definition-resource metadata, in addition to execution, tenant, principal and typed cursor evidence.

For a schema 3 snapshot with a host-owned definition revision, `HostDefinitionRevision.definitionId` must match `logicalAgentId`, not the legacy workspace-facing `agentId`. This aligns revision coordinates with the host's stable logical key without changing old schema semantics.

Schema 3 is a data-contract improvement only. It does not resolve a published immutable revision, authorize a caller, or make the current pause path fully resumable. Resume remains fail-closed.


## M1.10 host-owned immutable agent revision boundary audit (2026-12-30)

### Source evidence

The repository audit now includes the active Wayang host adapter, not only the Andalus Runtime repository:

- Wayang's `wayang-adapter-andalus/AgentDefinitionRevisionResolver` already captures a revision reference from a published `StoredDefinition`, not a draft.
- Its reference contains host namespace, tenant, AGENT kind, logical definition ID, published version, canonical document SHA-256 and mapper-compatibility version.
- Resolution uses `DefinitionStore.getVersion(tenant, kind, id, version)`; it does not use `getLatest`. It verifies the stored tenant/kind/id/version, recomputes the canonical digest, checks mapper compatibility, maps through the existing `AgentSpecLoader`/`AgentSpecMapper`, and verifies the resulting logical Andalus identity.
- Wayang tests cover historical revision A after B is published, tenant isolation, missing version, digest mismatch, unsupported mapper compatibility and canonical object-key ordering.
- Wayang's architecture note explicitly says this adapter is not yet wired into Andalus checkpoint creation or `AgentExecutionService.resume`; provider/model and tool implementation revisions remain unpinned, and skill references are not yet revision-pinned.
- Andalus's `AgentDefinitionResolver` in the REST API resolves a tenant-authorized executable `AgentDefinition` for a new request. Its contract returns only `Optional<AgentDefinition>`; it does not return a host revision coordinate. `RuntimeAgentClient` passes only that mapped definition into `AgentExecutionService.create`.
- Andalus Runtime's `AgentContinuationSnapshot.HostDefinitionRevision` already models the needed host coordinate, but current normal execution creation does not receive or capture one. The current resume path explicitly fails closed before reconstructing an execution.

### Architectural decision

The authoritative revision store and resolver remain in Wayang. Andalus should consume only a portable immutable revision value and a host-supplied resolution capability. The Wayang adapter must remain the only component that understands `DefinitionStore`, `StoredDefinition`, `AgentSpec` and mapper details.

The missing boundary is not another registry. It is the propagation contract between the host's already-authorized initial resolution and the Runtime execution:

1. The host resolves the requested logical agent and captures its exact published revision in the same tenant-scoped operation.
2. The host passes both the mapped `AgentDefinition` and the immutable revision coordinate into the Runtime execution creation boundary. Passing only the definition is insufficient; Runtime must not infer a published version or digest from it.
3. Runtime persists that exact coordinate in schema-3 continuation metadata and validates its tenant, logical agent ID and digest against the snapshot.
4. On recovery, the host adapter resolves that exact coordinate from its historical store, verifies digest and mapper compatibility, and returns the mapped definition. It must not select latest.
5. Current caller authorization and host revocation policy are evaluated independently before any provider/tool action.

The revision coordinate is an identity/integrity claim, not an authorization token. Wayang's current DefinitionStore contract does not expose an explicit historical-revision revocation query; the integration must define and enforce current policy rather than imply that content immutability proves continued permission.

### Implementation boundary and sequencing

- Add a minimal portable Runtime contract for a host revision coordinate and host-side exact resolution only where it is needed. Keep it independent of Wayang, CDI transport APIs and Wayang persistence types.
- Preserve the existing `AgentDefinitionResolver` source contract and the legacy `agentId` semantics. Do not silently change its return type or overload workspace identifiers.
- Introduce an explicit revision-aware creation handoff (or equivalent host-owned execution adapter) so the captured revision travels with the resolved definition. A plain `AgentDefinition` cannot supply this evidence.
- Keep the Wayang adapter responsible for translating its `RevisionReference` to/from the portable Runtime value. Do not duplicate canonicalization, historical lookup or mapping logic in Andalus.
- Test that a newer published version does not change a captured execution; a cross-tenant reference, missing version, digest mismatch or unsupported mapper version fails closed.
- Do not enable resume from this slice alone. Provider/model configuration, tool implementation and skill revisions, authorization/revocation, durable checkpoint authority, fencing and side-effect reconciliation remain separate prerequisites.

**M1.10 status:** source ownership and the existing Wayang revision resolver are now verified. The revision coordinate is not yet propagated through Andalus execution creation or persisted by the live checkpoint writer. This audit does not claim M1.3 complete and does not enable resume.


## M1.11 portable host revision handoff (2026-12-30)

### Implemented in this slice

- Added `AgentDefinitionRevision` to `andalus-runtime-spi` as a portable immutable coordinate. It carries host namespace, tenant, definition kind, logical definition ID, published version, canonical document SHA-256 and mapper-compatibility version. Its checkpoint representation contains only these allow-listed values.
- Added an additive `AgentExecutionService.create(..., AgentCallerContext, AgentDefinitionRevision)` overload. The existing overload remains source-compatible and delegates with no host revision.
- Runtime rejects a supplied revision unless its tenant equals the trusted caller tenant and its definition ID equals the mapped `AgentDefinition.identity().id()`. It does not derive revision values from the definition.
- `DefaultAgentExecution` accepts the captured value through an additive constructor overload and writes the exact coordinate to lifecycle checkpoint metadata at pause safe points under `andalus.runtime.host-definition-revision`. Existing constructor overloads remain available.
- Wayang's resolver now exposes conversion from its `RevisionReference` to the portable Runtime value, and `ResolvedAgentDefinition.runtimeRevision()` provides the handoff value. The adapter declares the Runtime SPI dependency directly.

### Deliberate boundary still outstanding

This is a handoff and checkpoint-evidence slice, not complete end-to-end integration:

- Andalus REST `RuntimeAgentClient` still uses the legacy `AgentDefinitionResolver` result and does not yet receive/pass a revision. The existing resolver interface was intentionally not changed.
- Wayang's generic `AndalusAgentInvoker` still calls the generic workflow `ExecutionService`; it does not yet use `AgentDefinitionRevisionResolver` or pass the revision to `AgentExecutionService`.
- The revision is persisted as a typed top-level lifecycle metadata value at pause; it is not yet assembled into a complete `AgentContinuationSnapshot`. Schema-3 snapshot creation and checkpoint binding remain subsequent work.
- No exact-revision re-resolution, current authorization/revocation decision, provider/model/tool/skill pinning, fencing or side-effect reconciliation is implemented here.

**M1.11 status:** portable revision contract, explicit creation overload, identity/tenant validation and pause-checkpoint persistence are implemented. Wayang can convert its captured coordinate without leaking Wayang types into Runtime. Neither REST nor the generic workflow invoker is yet wired end to end. Resume remains fail-closed.


## M1.12 REST revision-aware resolution handoff (2026-12-30)

The REST-to-Runtime path now has an optional, source-compatible revision-aware resolver capability:

- The existing `AgentDefinitionResolver` remains a functional interface with its original `Optional<AgentDefinition>` contract. Existing lambdas and implementations continue to use the legacy path.
- Hosts that capture an immutable revision during the same tenant-authorized resolution may implement `RevisionAwareAgentDefinitionResolver`. Its result contains the mapped `AgentDefinition` and the portable `AgentDefinitionRevision`.
- `RuntimeAgentClient` uses the revision-aware result when the configured resolver implements that capability and passes the exact captured coordinate to the additive five-argument `AgentExecutionService.create(..., caller, revision)` overload.
- Legacy resolvers continue through the existing four-argument creation overload. REST still checks that the requested logical agent ID exactly matches `AgentDefinition.identity().id()`; missing/unauthorized definitions remain indistinguishable as not-found.

This contract does not make a resolver revision-aware automatically. A host integration must implement the capability and capture the revision in the same authorized lookup; resolving a definition first and reading a mutable latest revision later is not equivalent. Wayang's generic workflow invoker remains a separate, outstanding integration path. Snapshot assembly, exact-revision resume resolution and all other recovery prerequisites remain outstanding. Resume remains fail-closed.

**M1.12 status:** the REST transport can now carry a host-owned immutable revision without changing the legacy resolver API. A focused unit test verifies exact object propagation into Runtime creation. This does not claim that Wayang's REST resolver is already registered or that end-to-end recovery is enabled.


## M1.13 host revision digest-domain and checkpoint binding correction (2026-12-30)

The schema-3 snapshot previously required the host's canonical published-document SHA-256 to equal `agentDefinitionSha256`. That equality is invalid: the host digest identifies the canonical published Wayang document, while the Runtime digest identifies the mapped Andalus agent definition. Mapping and normalization can legitimately produce different bytes. Neither digest is a substitute for the other.

The snapshot now validates host revision tenant and logical definition ID independently from the Runtime definition digest. It retains both digests in their own fields and serializes the host coordinate through one allow-listed `HostDefinitionRevision.toMetadataValue()` representation.

`validateAgainst(ExecutionCheckpoint)` now binds the complete host revision coordinate to the lifecycle checkpoint's `andalus.runtime.host-definition-revision` metadata:
- A snapshot with a host revision requires matching checkpoint evidence.
- A missing or changed host coordinate fails closed.
- A checkpoint containing a host coordinate when the snapshot has none is rejected as unbound evidence.
- Equality covers host namespace, tenant, kind, logical definition ID, published version, canonical host-document digest and mapper-compatibility version.

Tests cover distinct host/runtime digests, exact coordinate binding, missing evidence and mismatched coordinates. Schema-1/2 decoding and the existing workspace-facing `agentId` semantics remain unchanged.

This is checkpoint-integrity validation only. It does not resolve the historical revision, establish authorization/revocation, pin provider/tool/skill implementations, or enable continuation. Resume remains fail-closed.



## M1.14 pause-time continuation snapshot field provenance (2026-12-30)

### Finding

The schema-3 DTO and its strict decoder exist, but the live pause writer does not construct or persist an `AgentContinuationSnapshot` under `AgentContinuationSnapshot.METADATA_KEY`. At the ReAct safe point, `DefaultAgentExecution.commitPauseAtSafePoint(...)` currently persists the conversation transcript, a typed cursor, lifecycle identity metadata and (when supplied) the host-owned definition revision. The safe-point marker still declares `continuationRestorationAvailable=false`. `AgentExecutionService.requireContinuationSnapshot(...)` therefore correctly rejects this checkpoint before dependency reconstruction.

Do not turn this marker on or write a partial schema-3 object merely to make the preflight pass. The schema requires immutable values whose authoritative owners and capture points are not all connected to the execution lifecycle.

### Field provenance and implementation gate

| Snapshot field | Current authoritative source / capture point | Status at pause | Required next integration |
|---|---|---|---|
| `executionId`, tenant and principal identity | Execution identity plus trusted `AgentCallerContext` / `AgentToolExecutionContext`; lifecycle checkpoint metadata | Captured and checkpoint-bound | Reuse the exact lifecycle values; do not reconstruct caller identity from request payloads. |
| `agentId` | Existing workspace-facing `AgentToolExecutionContext.agentId()` | Captured; retain legacy meaning | Keep separate from logical and resource IDs. |
| `logicalAgentId`, `definitionResourceId` | Resolved `AgentDefinition.identity().id()` and generated `AgentDefinition.id()` | Captured in lifecycle metadata | Bind exactly as schema 3 already requires. |
| `hostDefinitionRevision` | Host-owned published revision captured by the adapter and passed through `AgentExecutionService.create(..., hostRevision)` | Optional; persisted when supplied | Keep host namespace/version/document digest/mapper version separate from Runtime mapped-definition digest. |
| `agentRevision`, `agentDefinitionSha256` | No immutable mapped-definition revision/digest is currently resolved by the normal Runtime creation path | Missing | Add only when the authoritative definition owner supplies a stable revision and canonical mapped-document digest; do not derive them from descriptor version, generated resource ID or host document digest. |
| `invocationId` | No independent durable invocation identity is currently propagated into `DefaultAgentExecution` | Missing | Introduce/propagate an invocation identity only from the owning request/execution boundary. Do not alias it to execution ID without an explicit contract. |
| `normalizedInvocation` | `AgentContext` retains the request, but no canonical, versioned normalization contract is wired into pause | Not proven checkpoint-safe | Define normalization, size limits and sensitive-field policy at the request boundary; do not serialize arbitrary request objects or assume key-name filtering alone removes secrets. |
| `budget` | Effective `ExecutionBudget` is captured by `AgentExecutionService` and held by `DefaultAgentExecution` | Available in memory; not yet projected into the snapshot | Map only the actual configured limits/deadline with explicit units and null semantics; test round-trip and deadline expiry behavior. |
| `cursor` | ReAct safe-point callback plus captured `ConversationSnapshot` | Captured and separately checkpoint-bound | Keep descriptive cursor separate from an executable restoration capability; transcript and cursor must be restored together. |
| `providerModel` | Provider selection occurs in the inference path; execution creation only receives the available provider set | No immutable selected provider/model configuration revision and digest are bound to pause | Capture the actual selected invocation and its authoritative immutable configuration revision/digest; never use provider/model routing IDs as revisions. |
| `tools` | Tool descriptors and dispatch are owned by tool/catalog and invocation paths | No durable implementation revision, schema digest and invocation outcome ledger are assembled | Capture only catalog-pinned implementation/schema identities and reconcile pending/unknown side effects; an empty list is valid only when the execution proves no tool dependencies were used. |

### Required sequence

1. Keep the existing pause checkpoint descriptive and keep `continuationRestorationAvailable=false`.
2. Wire authoritative capture for the missing definition, invocation, normalized request, selected provider/model and tool dependency data at their owning boundaries.
3. Introduce a small Runtime-owned assembly component only after those immutable values can be supplied without reaching into host persistence or live provider/tool instances. It must reject missing required evidence rather than invent defaults.
4. Assemble schema 3 from those captured values at the quiescent pause safe point; persist it in the existing allow-listed checkpoint metadata codec and validate it against the same lifecycle checkpoint.
5. Only after an actual continuation entry point restores the transcript/cursor and exact dependencies, change the safe-point capability marker and add restart/negative tests.

This slice is a source-provenance audit and implementation gate, not a claim that continuation has been implemented. The existing `AgentContinuationSnapshot` remains a data contract only. Resume remains fail-closed.



## M1.15 provider-call identity is not the continuation invocation identity (2026-12-30)

A focused trace of the current provider invocation path establishes the following facts:

- `BaseReActAgent.streamChatCancellable(...)` creates a fresh `ProviderInvocationContext` for every provider stream, including follow-up model calls in a ReAct execution.
- Its `invocationId` is a random UUID generated at the provider-call boundary. Its `executionId` is the owning execution ID.
- It passes the selected `modelId` into the context, but currently supplies `Optional.empty()` for `modelRevision` on every call.
- The context exists only as a local variable in the provider-call method. No invocation-context observer or lifecycle callback currently forwards it to `DefaultAgentExecution` or the pause checkpoint writer.
- The `Provider` compatibility overload validates the provider ID and delegates to the older streaming API. It does not supply an immutable provider configuration revision or configuration digest.
- `AgentRequest` has its own generated-or-caller-supplied `id`, plus content, metadata, artifacts and parameters. That request ID is not the provider-call UUID, and the current source does not define it as the continuation snapshot's top-level `invocationId`.

Therefore the earlier field-provenance matrix needs a sharper distinction:

| Identity/value | Current meaning | Can populate snapshot `invocationId`? |
|---|---|---|
| Lifecycle `executionId` | One agent execution, shared across ReAct model/tool rounds | No; different scope. |
| `AgentRequest.id` | One inbound agent request | Not without an explicit contract defining snapshot invocation identity as request identity and preserving it through all entry points. |
| `ProviderInvocationContext.invocationId` | One actual provider stream call; a new UUID per ReAct model round | No; it identifies a child operation, not the enclosing agent invocation. It is also not currently persisted or observed by Runtime. |
| `AgentContext.id()` | Context resource identity | No; it is a separate resource identifier. |

The provider-model field is also not ready to populate: the current call site knows the selected provider and selected model ID, but explicitly supplies no model revision. There is no immutable provider configuration revision or SHA-256 in this path. Provider ID and model ID are routing coordinates, not configuration pins.

### Correct next integration

1. Define the continuation-level invocation identity at the Runtime request boundary. Decide explicitly whether it is a dedicated ID or the inbound `AgentRequest.id`; do not silently conflate it with execution or provider-call IDs.
2. Add a narrow, additive provider-invocation observation bridge from `BaseReActAgent` to the owning execution. It should report the exact immutable `ProviderInvocationContext` for each provider call and preserve existing provider implementations and streaming overloads.
3. Keep provider-call records as child operations in an execution-owned collection/ledger. Do not overwrite one provider invocation with the next; a ReAct execution can have several.
4. Resolve provider/model configuration pins from the authoritative provider/configuration owner. Until that owner can provide an immutable revision and canonical configuration digest, the continuation provider-model reference remains unavailable and snapshot assembly must fail closed.
5. Add tests proving distinct provider-call IDs across rounds, correct execution association, observer behavior on stream success/failure/cancellation, and no accidental persistence of credentials or mutable provider objects.

This audit does not add a provider revision registry or make provider configuration reconstructible. It identifies the exact capture seam and identity semantics needed before that implementation can be safe. Resume remains fail-closed.



## M1.16 capture provider-call identities at the pause safe point (2026-12-30)

The first narrow implementation slice now connects the existing provider-call identity to the Runtime lifecycle without changing the Provider streaming contract:

- `BaseReActAgent` exposes an optional `Consumer<ProviderInvocationContext>` observer. Existing users that do not register an observer retain the same behavior.
- The observer receives the exact immutable context created for each provider stream, immediately before dispatch. It receives no provider instance, request body, prompt, credentials or response content.
- `DefaultAgentExecution` registers an execution-scoped thread-safe collector and writes all observed calls into the paused lifecycle checkpoint under `andalus.runtime.provider-invocations`.
- The allow-listed metadata envelope has schema version 1 and stores provider ID, model ID, explicitly optional model revision, execution ID, provider-call invocation UUID and start timestamp. Missing optional model revision is represented as an empty string, not guessed.
- The checkpoint is written only at the existing quiescent pause safe point, after the active provider operation and its tool callback have ended. All provider rounds observed before that boundary are retained; later ReAct rounds do not overwrite earlier records.

A focused pause-checkpoint test now verifies the envelope, provider/execution association, nonblank provider-call UUID/model ID, and explicit unknown model revision.

### Scope and remaining gaps

This is a durable record of provider-call identities, not an executable provider dependency pin:
- The observer fires immediately before dispatch, so it records a provider-call attempt. The pause boundary proves the active call has quiesced, but the record does not yet contain a per-call terminal outcome.
- The current ReAct call site still supplies no model revision.
- Provider configuration revision and canonical configuration digest are still not available from the authoritative provider/configuration owner.
- The records do not authorize replay, reconstruct credentials, or prove that a provider configuration remains available.
- The top-level continuation `invocationId` remains distinct and unresolved; these child provider-call UUIDs must not be substituted for it.
- The safe-point capability remains `continuationRestorationAvailable=false`; no `AgentContinuationSnapshot` is assembled and resume remains fail-closed.

Next, add a separately modeled terminal outcome to provider-call observations and capture immutable provider/model configuration coordinates from the configuration owner. Do not mark the snapshot provider dependency complete until both are bound and tested.


## M1.17 provider-call lifecycle outcomes (2026-12-30)

The provider observation seam now records terminal lifecycle state in addition to child-call identity. BaseReActAgent retains the original Consumer observer and adds a separate optional lifecycle observer; Provider streaming signatures remain unchanged. A normal ProviderStreamHandle.completion() is the only source of COMPLETED. Synchronous dispatch failures and exceptional stream completion become FAILED; cancellation-token cancellation, provider cancellation and thread interruption become CANCELLED. The observer receives terminal timestamps and, for failures, only the exception class name. Observer failures are isolated from provider execution. Runtime stores one ordered record per provider-call UUID in schema version 2, including start/finish timestamps, outcome and safe failure type. No prompt, response, credential, provider object, exception message or stack trace is persisted.

The pause checkpoint test asserts successful completion, finish timestamp and absence of sensitive payload fields. Dedicated failure/cancellation/interruption tests remain outstanding. Provider/model configuration revision and canonical digest remain unavailable from the authoritative configuration owner. No provider dependency pin is complete, no schema-3 continuation snapshot is assembled, and continuationRestorationAvailable remains false. Resume remains fail-closed.


## M1.18 wire lifecycle outcomes through the active ReAct execution path (2026-12-30)

A follow-up source trace found that the production `ReActAgent.executeLoop(...)` path invokes `Provider.streamChatCancellable(...)` directly; it does not call the protected convenience method on `BaseReActAgent`. The lifecycle observer introduced in M1.17 was therefore not reached by ordinary ReAct provider calls, despite the Runtime registration and metadata writer being present. The pause-checkpoint assertion alone was not sufficient evidence that every active execution path reported outcomes.

The active ReAct path now emits lifecycle callbacks around its provider handle:

- `STARTED` is emitted before provider dispatch, so synchronous dispatch exceptions are recorded as `FAILED`.
- `COMPLETED` is emitted only after the completion stage returns normally and the execution has not requested cancellation.
- Cooperative cancellation, provider cancellation and interruption are classified as `CANCELLED`.
- I/O and runtime dispatch/stream failures are classified as `FAILED`; the persisted failure field remains the exception class name only.
- The BaseReActAgent notification methods are protected final so concrete ReAct implementations share observer isolation and timestamp behavior.

Focused tests cover normal completion, synchronous dispatch failure, exceptional stream completion, cooperative cancellation and interruption. The independent embedding source scanner also classifies references discovered in resource roots as resource/configuration evidence rather than Java textual references; its regression fixture asserts this distinction explicitly.

The provider configuration revision/digest remains unavailable. The continuation restoration capability remains false and resume remains fail-closed.
