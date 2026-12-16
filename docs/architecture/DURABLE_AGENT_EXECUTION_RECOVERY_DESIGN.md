# Durable Agent Execution Recovery Design

**Status:** design baseline; implementation not yet complete  
**Scope:** Runtime execution recovery, coordinated with Framework lifecycle/checkpoint contracts  
**Priority:** P0 correctness work  
**Decision:** Do not implement resume by changing a persisted status from `PAUSED` to `RUNNING`. Recovery must reconstruct a validated execution plan and continue from a durable safe point.

## 1. Current source facts

The current Runtime implementation establishes the following:

- `AgentExecutionService.create(...)` receives an `AgentDefinition`, request, budget and trusted caller; it resolves the CDI `Provider` list and constructs `DefaultAgentExecution`.
- `AgentExecutionService.resume(...)` loads the lifecycle checkpoint (with a legacy `AgentContext` fallback), verifies caller ownership, then constructs `DefaultAgentExecution` with a null agent definition and an empty provider list.
- `DefaultAgentExecution.execute()` starts only through a `PENDING → RUNNING` transition and schedules the ReAct loop.
- `DefaultAgentExecution.resume()` currently performs only `PAUSED → RUNNING`; it does not schedule or continue the loop.
- `DefaultAgentExecution.pause()` transitions to `PAUSED` and writes snapshots without first reaching a cooperative safe point in the worker.
- The lifecycle checkpoint envelope is versioned (schema v2 persists attempt identity), but its metadata currently contains owner/agent identifiers rather than a complete immutable execution plan and continuation cursor.
- The REST `AgentResource` currently exposes run/stream, not a public resume operation.
- `RuntimeAgentClient` resolves definitions through CDI `AgentDefinitionResolver` for a new run. The repository source inventory found the resolver interface in the REST module but no in-repository implementation or versioned persistent `AgentDefinition` store in Runtime.
- The separate `runtime/andalus-runtime/AgentRegistry` is a legacy generic registry over `tech.kayys.andalus.definition.AgentDefinition`; it is not the `tech.kayys.andalus.core.AgentDefinition` used by the execution service and must not be assumed to provide recovery revisions.
- `AgentExecutionService.create()` gathers the current CDI `Provider` beans for each execution. No provider-configuration revision or immutable provider set is recorded in the lifecycle checkpoint. The tool executor is injected separately, and its currently available tool set is not persisted as a versioned execution manifest.

These facts mean checkpoint persistence and state restoration are not equivalent to executable recovery.

## 2. Recovery invariants

1. **Reconstructability:** every recoverable execution has a durable, versioned execution descriptor that resolves to the exact agent definition revision and compatible runtime capabilities used for that execution.
2. **No privilege restoration:** checkpoint metadata is never an authorization grant. Resume authenticates the current caller, rechecks tenant ownership and re-evaluates current permissions before any tool or provider action.
3. **No secret persistence:** persist secret references and configuration revision identifiers only. Resolve credentials from the host's secret facility at recovery time.
4. **Safe continuation:** resume begins at a committed continuation cursor. It must not repeat completed model/tool steps merely because the process restarted.
5. **Ambiguous side effects fail closed:** if a tool may have executed but its outcome was not durably recorded, mark the step for reconciliation. Do not blindly invoke it again.
6. **Single active owner:** at most one worker may advance an execution attempt. Lease acquisition and checkpoint writes must be fenced by a monotonically increasing fencing generation.
7. **Cooperative pause:** PAUSED means the worker has reached a defined safe point and persisted the continuation cursor. A pause request is not itself proof that execution stopped.
8. **Atomic lifecycle evidence:** status, phase, cursor, attempt/fencing identity and checkpoint payload must represent one consistent committed state.
9. **Bounded recovery:** deadlines, budgets, retry limits and cancellation intent survive restart. Recovery must not reset elapsed execution time or grant a fresh budget.
10. **Versioned compatibility:** unknown or unsupported execution-plan/checkpoint versions are rejected or routed to an explicit migration path; never partially deserialize and continue.

## 3. Durable execution descriptor

Introduce a versioned Runtime execution descriptor only after checking Framework's portable checkpoint contracts and the existing agent-definition persistence owner. It should be stored as part of the authoritative lifecycle checkpoint envelope (or as a content-addressed immutable record referenced by that envelope).

Required logical fields:

- Descriptor schema version and canonical digest.
- Agent identity plus immutable definition revision/version and content digest. An ID alone is insufficient because an agent can be edited after the original run.
- Request snapshot/reference and normalized execution options. Keep prompt/content access-controlled and apply the existing data-retention policy.
- Effective execution budget, deadline/timeout policy and retry policy as values captured at start; do not replace them with today's defaults.
- Requested routing constraints and, once selected, exact provider/model identity and revision where authoritative. Never persist credentials.
- Tool capability manifest: stable tool IDs, versions/schema digests and the capability set admitted at start. This is descriptive, not an authorization grant.
- Runtime compatibility identifiers needed to reject an incompatible worker/codec.
- Trusted owner identity (tenant and principal identity/type) for lookup and audit. Do not restore roles/permissions from the descriptor.

Resolution on recovery must be deterministic. Resolve the exact agent revision and compatible tool/provider registrations. If the revision or required capability is unavailable, fail with a typed, operator-visible incompatibility state; do not silently substitute the latest agent or a different provider.

The existing `AgentDefinitionResolver` in the REST API is a transport-facing tenant/authorization seam, not automatically a suitable Runtime Core recovery dependency. The current source inventory did not find an in-repository implementation or durable revision store for the `core.AgentDefinition` used by execution. The legacy `runtime.AgentRegistry` uses a different `definition.AgentDefinition` type and is not a substitute. Do not introduce a dependency from Runtime Core back into the REST module or silently use the latest definition. The host integration must supply a revision-aware resolver/repository seam; first decide whether its portable contract belongs in Framework or remains a Runtime extension point, then provide an adapter in the owning module.

## 4. Continuation cursor and side-effect protocol

The checkpoint must identify the last fully committed execution boundary, not just a broad phase and iteration count.

Logical cursor contents:

- Current execution phase and ReAct iteration.
- Durable conversation/message state required to reproduce the next model input.
- Completed model invocation identity and normalized result reference, without storing provider secrets.
- Completed tool invocation IDs, idempotency keys, result references and terminal outcomes.
- Pending tool/model dispatch intent, including a unique invocation ID and dispatch state.
- Waiting reason (approval, external callback, retry delay, provider backoff) and its correlation token, when applicable.

For every external tool call, use a write-ahead sequence:

1. Persist an invocation intent with a unique idempotency key and the current fencing generation.
2. Dispatch through the governed tool executor, passing that key where the tool adapter supports idempotency.
3. Persist the terminal result (or an explicit unknown/ambiguous outcome) before advancing the cursor.
4. On recovery, return a recorded result for a completed invocation; reconcile an ambiguous invocation; dispatch only an intent proven not to have started.

Exactly-once execution cannot be guaranteed for arbitrary external systems that do not support idempotency or status reconciliation. The Runtime must state this limitation and fail closed rather than promise generic exactly-once tool execution.

## 5. Pause, cancellation and worker fencing

Use a cooperative protocol:

- A pause request records intent; it does not immediately publish PAUSED.
- The active loop checks control intent before provider dispatch, before tool dispatch, and after each awaited provider/tool operation.
- At a safe point, the worker stops scheduling new work, persists the complete cursor and transitions to PAUSED atomically.
- If a non-interruptible provider/tool operation is in flight, pause waits for its terminal outcome or a configured deadline. A timeout must produce an explicit recoverable/unknown outcome, not a false PAUSED claim.
- Cancellation remains terminal and wins over pause/resume races according to the state machine. Late callbacks from an old worker cannot overwrite terminal state.
- Every worker obtains a lease/fencing generation. Every state transition, checkpoint write and side-effect intent validates that generation. A stale worker is rejected even if it resumes after a network partition.

The current attempt ID is useful correlation identity, but it is not a substitute for a lease/fencing generation or compare-and-set ownership.

## 6. Resume algorithm

1. Authenticate the current caller at the transport boundary.
2. Load the authoritative lifecycle checkpoint and verify tenant/principal ownership. Legacy metadata-free checkpoints remain non-resumable for authenticated/tenant-scoped callers.
3. Acquire the execution lease with compare-and-set and receive a new fencing generation.
4. Validate envelope, descriptor and cursor schema versions and integrity/digest.
5. Resolve the exact agent definition revision, runtime compatibility, provider/model capability and tool manifest. Re-resolve secrets from the host.
6. Re-evaluate current authorization and policy. A removed permission or revoked tool must prevent that action from resuming.
7. Reconcile any in-flight invocation intents before advancing the cursor.
8. Reconstruct the execution object with the full plan, provider set, tool context, budget/deadline state, cursor and fencing token.
9. Resume the agent loop from the next uncommitted boundary; do not call the normal PENDING-only `execute()` path.
10. Persist each subsequent safe point and terminal outcome under the same fencing rules; release the lease on terminal completion or controlled suspension.

The Java service operation and any REST/gRPC endpoint must remain unavailable or explicitly fail closed until this algorithm is implemented. Do not expose a resume endpoint that only changes status.

## 7. Test and acceptance matrix

| Area | Required proof |
|---|---|
| Reconstruction | Restart with the same immutable agent revision, effective budget, provider/model selection and tool manifest; reject missing or changed required revisions. |
| Continuation | A deterministic fake provider produces a second model step after restart; completed prior steps are not invoked again. |
| Tool idempotency | Completed tool result is replayed from the ledger; ambiguous dispatch is reconciled, not blindly repeated. |
| Pause | Pause during model and tool work does not publish PAUSED until a safe point is persisted. |
| Cancellation | Cancellation during model/tool work prevents later dispatch; late callbacks cannot resurrect or overwrite terminal state. |
| Fencing | Two workers racing to resume cannot both advance; stale fencing generations cannot write checkpoints or dispatch tools. |
| Authorization | Cross-tenant, wrong-principal, revoked-role/permission and removed-tool cases fail closed using current claims/policy. |
| Durability | Process restart with PostgreSQL restores descriptor, cursor, lease and invocation ledger; in-memory tests are characterization only. |
| Compatibility | Schema v1/v2 fixtures remain readable as documented; unsupported descriptor versions fail deterministically. |
| Failure injection | Crash before intent, after intent/before dispatch, during dispatch, after external success/before result commit, and after result commit/before cursor advance. |

Minimum end-to-end acceptance: execute a multi-step agent with at least two provider turns and one tool invocation; pause at a safe point; terminate the process; construct a fresh Runtime service; resume as the same trusted owner; assert that the agent completes, completed tool side effects are not duplicated, and a second concurrent resume is fenced out.

## 8. R0 evidence map — findings and open decisions\n\n| Concern | Current source evidence | Required decision before implementation |\n|---|---|---|\n| Agent definition | REST `RuntimeAgentClient` calls CDI `AgentDefinitionResolver`; no implementation or versioned persistent `core.AgentDefinition` store was found in this Runtime repository. The separate generic `AgentRegistry` uses another package's definition type. | Host-owned immutable revision ID/digest and tenant-scoped resolver; reject missing historical revision.\n| Providers | `AgentExecutionService.create()` enumerates current CDI `Provider` beans for each execution. | Persist exact provider/model identity and configuration revision; resolve credentials afresh. Define behavior when a required provider revision is retired.\n| Tools | `AgentExecutionService` injects one `AgentToolExecutor`; the execution path derives available tools from the current executor and agent allowlist. | Capture stable tool IDs, versions/schema digests and invocation idempotency/reconciliation support; reauthorize on resume.\n| Request/budget | `AgentContext` carries the request snapshot; execution budget is passed to `DefaultAgentExecution`, but resume currently substitutes `ExecutionBudget.balanced()`. | Persist normalized request/options and effective budget/deadline/retry state at execution creation.\n| Continuation | Lifecycle envelope stores status/phase/attempt/iteration/context/metadata; no durable ReAct continuation cursor or invocation intent/outcome ledger was identified in the inspected path. | Add cursor and write-ahead invocation records with crash-window semantics.\n| Worker ownership | Current attempt identity is persisted in envelope schema v2; no execution-worker lease/fencing generation is wired into this path. | Add a monotonic fencing generation and CAS on every checkpoint/side-effect boundary.\n\nThe source evidence above is limited to the inspected Runtime tree and execution path; it is not proof that a host application has no external definition repository. The recovery contract must support such a host-owned repository without coupling Runtime Core to REST.\n\n## 9. R1 Framework contract reconciliation\n\nThe paired Framework source audit is recorded in `andalus-ai/andalus-framework` `docs/architecture/EXECUTION-RECOVERY-CONSUMER-MAP.md`, section 12 (R1 contract reconciliation). The Framework source inventory confirms that no additional generic checkpoint or recovery SPI is needed at this stage.\n\n| Existing Framework contract | Correct use in Runtime recovery | Not a substitute for |\n|---|---|---|\n| `execution.checkpoint.ExecutionCheckpoint` / `CheckpointStore` | Portable immutable checkpoint envelope and persistence port; Runtime owns the versioned agent-execution payload DTO/codec and concrete durable adapter. | Agent-specific ReAct continuation semantics or deployment-specific storage. |\n| `CheckpointRestorer` | Generic restoration adapter seam where its complete request contract is available. | An agent resume service; its request requires `ExecutionDurableState` and target worker ID. Do not fabricate mobility state to call it. |\n| `ExecutionDurableState` / `ExecutionCursor` | Workflow/mobility state where the owning workflow runtime can prove a lossless mapping. | ReAct conversation, provider invocation and tool side-effect cursor. |\n| `ExecutionLifecycleState`, `ExecutionLifecycle`, `ExecutionState`, `ExecutionStatus` | Distinct lifecycle scopes requiring explicit adapters and consumer mapping. | One another; do not add a fifth lifecycle enum or silently map persisted states. |\n| `ModelRegistry` / `ModelDeploymentRegistry` | Current model metadata and available deployment lookup. | Historical immutable provider/model configuration; do not persist live provider instances. |\n| `ToolResolver` / `ResolvedTool` | Current tool dispatch resolution. | Versioned tool manifest, idempotency, reconciliation or invocation ledger. |\n| `ResourceLease` | Physical resource reservation. | Execution-worker lease/CAS/fencing generation. |\n\n**R1 decision:** reuse the existing Framework checkpoint envelope; do not add a new Framework SPI. Keep agent-definition revision resolution, provider configuration snapshots, tool version/idempotency ledger, ReAct continuation cursor, execution lease/fencing and durable persistence in Runtime/host integration. Framework `AgentDefinition` is a value object, not a revision repository. The host must provide a tenant-scoped immutable revision resolver.\n\nThe Framework contains multiple lifecycle state abstractions with different scopes. `ExecutionLifecycleState` is a candidate control-plane vocabulary, but no public state-model consolidation is approved until consumers, persisted values and Runtime mappings are fully inventoried. `ResourceLease` is not execution fencing. Existing registries resolve current tools/deployments, not historical versions.\n\nThis R1 step is architecture/documentation only. No Runtime or Framework source API was changed.\n\n## 10. Implementation sequence

- **R0 — Evidence map:** identify agent-definition persistence/revision authority, provider configuration identity, tool registration/version identity, ReAct message-state ownership and current transaction boundaries.
- **R1 — Contract/ADR:** decide which portable lifecycle/cursor semantics belong in Framework and which descriptor/lease/side-effect implementation belongs in Runtime. Coordinate paired PRs only if a Framework contract is truly missing.
- **R2 — Durable descriptor:** add a versioned descriptor and exact revision resolution; retain compatibility readers and do not silently upgrade old checkpoints.
- **R3 — Safe-point execution:** add cooperative pause and a resumable loop entry point using the persisted cursor.
- **R4 — Invocation ledger and fencing:** add write-ahead tool intent/outcome records, idempotency/reconciliation and lease generation CAS.
- **R5 — Public recovery API:** expose resume only after service-level recovery is correct; bind caller identity from trusted transport claims, never request body fields.
- **R6 — End-to-end verification:** PostgreSQL restart, concurrency, crash-window, authorization and no-duplicate-side-effect tests; then update operational docs and release criteria.

Do not combine all phases into one broad rewrite. Each phase needs focused tests and a clear rollback/compatibility story.


## 11. R2 gate — host-owned agent-definition revision resolver

R1 established that Framework `AgentDefinition` is a definition value, not a historical revision repository. Runtime cannot safely resume from `agentId`, a display/version label, or the current CDI resolver result. Before writing the durable execution descriptor, the host must expose an immutable revision lookup seam.

### Required resolver semantics

The Runtime integration contract should provide two distinct operations:

- **Resolve current for a new execution:** resolve the current tenant-scoped definition revision and return the exact definition object that will be executed, its opaque immutable revision ID and canonical content digest. The resolution must be atomic with the choice of definition used to start the run; do not execute one object and record metadata for another.
- **Resolve exact for recovery:** resolve the exact `(tenantId, agentId, revisionId, contentDigest)` captured at execution creation. Never fall back to the latest revision. Return unavailable/incompatible when that revision has been deleted, revoked, or cannot be reconstructed.

The resolved value must contain, at minimum:

| Field | Requirement |
|---|---|
| `tenantId` | Authoritative owner namespace, checked against the trusted caller. |
| `agentId` | Stable logical agent identity. |
| `revisionId` | Opaque immutable repository revision identifier; not a mutable display version. |
| `contentDigest` | Canonical SHA-256 digest of the exact definition representation. |
| `definition` | Exact `core.AgentDefinition` used for the execution. |
| `sourceId` | Stable repository/provider identity for diagnostics and migration. |

The host adapter must guarantee that the returned definition corresponds to the revision ID and digest. The Runtime must validate tenant and agent identity and reject blank/mismatched revision metadata. The Runtime must not invent a digest by hashing `toString()`, serialize Java objects, or infer immutability from `Metadata.version()`.

### Placement and compatibility

- This is a Runtime integration extension point, not a Framework SPI. Its package/artifact placement must follow the Runtime public API inventory and downstream consumer review.
- The REST `AgentDefinitionResolver` remains a request/authorization boundary. Runtime Core must not depend on REST. The transport must pass trusted caller context into Runtime; it must not pass caller-controlled revision IDs as authorization evidence.
- Existing host implementations that only return `AgentDefinition` can continue ordinary non-durable execution during migration, but those executions must be explicitly marked non-resumable. Do not silently fabricate revision metadata.
- Recovery of legacy checkpoints without a complete revision descriptor must fail closed for tenant-scoped/authenticated execution. An anonymous compatibility fallback is not a production recovery guarantee.
- A host must re-authorize the current caller for the exact agent revision at resume. A previously authorized execution does not grant permanent permission.

### Separate provider and tool requirements

The agent-definition resolver does not solve provider/tool reconstruction:

- Provider configuration must have its own immutable revision/reference and exact resolver. A live CDI `Provider` bean or `ModelDeployment` object is not a persisted configuration snapshot.
- Tool manifests must record stable tool identity, version/schema digest and declared idempotency/reconciliation capability. The current `ToolResolver` remains a dispatch-time resolver; the invocation ledger is Runtime-owned.
- Credentials are represented only by host secret references and are resolved at recovery time.

### R2 implementation gate

Do not add a default resolver that reads mutable definitions or falls back to current state. Before implementation, identify the host-owned repository and its transaction/revision semantics. If the host cannot provide immutable historical revisions, disable durable resume for those executions and report that capability honestly.

R2 is not complete until a test proves: resolve current → execute exact returned definition → persist its revision/digest → restart → resolve that exact revision → reject a changed/deleted revision and a cross-tenant lookup.
