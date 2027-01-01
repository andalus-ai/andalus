# Andalus Runtime Execution Call-Path Audit — 2027-01-01

## Scope and evidence

This is a source-level call-path audit refreshed against `main` at commit
`fea5f0edbcb8fbd14f494887a4b84de9a843ce87`. It traces the primary REST agent
invocation, execution construction, agent loop, tool context, checkpoint
selection, lifecycle management, and the adjacent graph/workflow paths.

This document does not claim a successful Maven build, integration test run,
runtime deployment, or database-backed recovery test. Findings below are
limited to the source paths named in each section. Absence of a call in the
traced path is not proof that no indirect integration exists elsewhere.

## Executive assessment

The primary REST agent invocation path has several good production-oriented
properties: identity is derived from the authenticated security principal,
agent selection is explicit and delegated to a tenant-aware resolver, and each
runtime invocation builds a fresh ReAct agent with a distinct execution-scoped
tool identity and cancellation token.

The main remaining issue is not simply "too many execution abstractions." It is
that the repository currently exposes multiple lifecycle/control-plane models
without a demonstrated end-to-end authority bridge between them. The REST
agent execution path, graph execution API, runtime execution-state projection,
harness coordinator, and tenant-scoped recovery endpoints have different
state owners and persistence contracts. This makes it difficult to claim that
the status and recovery APIs operate on the same execution that actually ran.

The next engineering priority should be to establish one authoritative
execution identity and lifecycle record for a running agent invocation, then
make all API/control-plane projections delegate to it. Do not mechanically
delete the other contracts: retain distinct workflow scheduling, governance
journaling, and host-level recovery capabilities where their responsibilities
are proven and independently useful.

## 1. Primary REST agent invocation

Observed path:

1. `api/andalus-api-rest/.../AgentResource.java`
   - Requires an explicit `agentId`.
   - Builds a sanitized request and `AgentCallerContext` from
     `SecurityIdentity`.
   - For authenticated users, requires a non-blank trusted `tenantId`.
   - Derives user ID and roles from the authenticated principal.
   - Accepts permissions only as concrete strings; rejects wildcard claims.
   - Removes caller-controlled `tenantId`, `userId`, `roles`,
     `permissions`, `principalId`, and `principalType` from request context.
   - Passes the trusted caller and explicit agent ID to `AgentClient`.

2. `api/andalus-api-rest/.../RuntimeAgentClient.java`
   - Rejects null request/caller, missing agent ID, missing execution service,
     and missing definition resolver.
   - Resolves the definition with the trusted caller. A revision-aware resolver
     can return the exact host-owned definition revision from the same lookup.
   - Rejects absent, mismatched, or unauthorized definitions as not found.
   - Creates an execution with the trusted caller and deployment-bounded budget.
   - Cancels the execution if the Mutiny subscriber cancels.

3. `runtime/andalus-runtime-core/.../AgentExecutionService.java`
   - Creates a new execution ID and an `AgentContext` carrying the caller tenant.
   - Resolves providers and optional runtime services from CDI.
   - Creates a new immutable `AgentToolExecutionContext` with tenant, principal,
     roles, permissions, budget, constraints, and workspace resolution.
   - Workspace root is removed from agent-provided constraints and re-added only
     when the application-owned `WorkspaceResolver` grants a path.

4. `runtime/andalus-runtime-core/.../DefaultAgentExecution.java`
   - Creates an execution-owned cancellation token and tool context.
   - Builds a new ReAct agent inside the execution loop using
     `AgentBuilder.create("react")`; it does not reuse a mutable application
     scoped `Agent` instance in this path.
   - Supplies the selected model, policy tool bridge, cancellation token,
     checkpoint bridge, and pause bridge.
   - Provider invocation lifecycle callbacks are recorded per execution.
   - Tool calls are routed through the governed `ToolPolicyBridge`.

**Assessment:** this is the strongest and clearest path in the current runtime.
Keep it as the reference implementation for identity propagation and execution
construction.

## 2. Checkpoint durability is an explicit deployment choice

Observed configuration:

- `ExecutionCheckpointStoreProducer` produces the encoded PostgreSQL adapter
  only when `andalus.execution.checkpoint-store=postgres` is set.
- `InMemoryExecutionCheckpointStore` is an `@ApplicationScoped`,
  `@DefaultBean` implementation and documents that it is process-local and
  not crash durable.
- `AgentExecutionService.resolveExecutionCheckpointStore()` resolves the
  selected CDI bean.
- `DefaultAgentExecution` creates a `DefaultExecutionStateStore` for each
  execution. That state store owns local concurrent maps for lifecycle state,
  attempt IDs, and event sequence. It persists checkpoints through the
  selected `ExecutionCheckpointStore`, but the in-memory lifecycle projection
  itself is not a shared execution registry.
- If a store is not supplied to the `DefaultAgentExecution` constructor, it
  falls back to a new in-memory store.

**Assessment:** the code has a clear persistent checkpoint adapter and a
safe in-memory default for embedded/test usage. However, a deployment that
leaves the default configuration in place must not be described as crash
recoverable. Production profiles need an explicit, validated persistence
configuration and a startup/readiness signal that makes the durability mode
visible. The current source audit did not verify the complete PostgreSQL
repository, migration, or end-to-end restart path.

## 3. Runtime lifecycle and REST control-plane authority

The current REST control path now addresses the live runtime execution object
rather than a separate Framework `ExecutionStateMachine` projection:

- `AgentExecutionService.create(...)` registers the created `AgentExecution`
  under the trusted tenant and execution ID.
- `AgentExecutionService.findExecution(tenantId, executionId)` performs an
  exact tenant-keyed lookup in a process-local registry. The registry stores
  weak references and is explicitly not a durable or cross-replica catalogue.
- `ExecutionResource.getState` reads `execution.status()` from that live
  object. Its transition endpoint permits only cooperative `PAUSED` and
  `CANCELLED` controls and calls `execution.pause()` or
  `execution.cancel()` on that same object.
- The REST resource does not inject or mutate the Framework
  `ExecutionStateMachine` for these live controls.

**Resolved relative to the earlier audit:** the specific shadow-state mismatch
between REST status/control and the live `AgentExecution` object is no longer
present on this path.

**Remaining boundary:** the registry is process-local, weakly referenced and
not a durable execution directory. A request routed to another replica, or
made after the object is reclaimed/restarted, cannot use this lookup. REST
history returns an explicit `EXECUTION_HISTORY_UNAVAILABLE` response, and
recovery assessment/planning/execution return
`EXECUTION_RECOVERY_UNAVAILABLE` until their durable authorities are
connected. These are explicit unavailable states, not evidence of a complete
cross-instance control plane.

The Framework `ExecutionStateMachine` and recovery coordinator remain
separate contracts. Their existence alone does not make them authoritative for
the live ReAct execution; they should be integrated only through a proven
durable record/event boundary, not by reintroducing a second mutable state
projection.
## 4. Recovery is intentionally fail-closed, but continuation is not implemented

Observed in `AgentExecutionService.resume(executionId, caller)`:

- The lifecycle checkpoint is loaded using the caller's tenant namespace.
- Legacy tenantless `AgentContext` fallback is limited to anonymous callers
  without a tenant.
- Ownership metadata is checked against the current trusted caller.
- A lifecycle checkpoint must declare a versioned, executable continuation
  snapshot and a ReAct safe point.
- After those checks, the method still throws
  `UnsupportedOperationException`: exact agent/provider/model/tool revision
  resolution and ReAct cursor restoration are not implemented.

Approval also fails closed: `approve` validates the decision type and then
rejects because durable pending-tool suspension, authorization, audit, and
exactly-once resumption are not implemented.

**Assessment:** this is safer than pretending a transcript is an executable
checkpoint. Release claims must nevertheless distinguish checkpoint capture
and recovery assessment from actual execution continuation. Do not advertise
pause/resume/recovery or human approval as generally available until the
restoration and exactly-once semantics are implemented and integration-tested.

## 5. Graph execution caller and request-envelope propagation

The current source already resolves the earlier caller-identity concern:

- `DefaultAndalusRuntime.executeSyncWithCaller` creates the graph adapter with
  `SimpleGraphExecutionContext.fromRequestWithAgentCaller`.
- `SimpleGraphExecutionContext` keeps the immutable `AgentCallerContext`
  separately from graph variables.
- `DefaultExecutionEngine.executeAgent` forwards that exact caller snapshot
  to `AgentExecutionService.create(..., AgentCallerContext)`; it does not
  reconstruct authorization from request fields or use the legacy roles-only
  overload for this path.

The remaining gap at the reviewed baseline was request-envelope loss:
`SimpleGraphExecutionContext` retained only the prompt variable, and
`DefaultExecutionEngine.extractRequest` rebuilt a prompt-only
`AgentRequest`. Session ID, request ID, input type, metadata, artifacts,
parameters and timestamp were therefore not propagated into the runtime
execution.

**Merged PR #53 correction:** retain the original
`AgentRequest` in `SimpleGraphExecutionContext` and reconstruct the request
using the current prompt variable while preserving its non-identity envelope.
Tenant and user fields are populated from the trusted `AgentCallerContext`,
never copied from the request. Child graph contexts retain the original
envelope while maintaining their own variable-store copy.

This does not claim that request metadata or parameters are authorization
claims; authorization remains exclusively in the trusted caller snapshot.
Regression coverage verifies envelope retention and separation from trusted
caller identity.
## 6. Agent object lifecycle

The primary runtime path builds a new ReAct agent per execution, which avoids
the mutable-field sharing concern for that path. The generic
`framework/andalus-agent/.../AgentOrchestrator.java` remains a separate
lower-level API:

- It owns a virtual-thread executor without an exposed close lifecycle.
- Its mutable `LinkedHashMap` registry is not synchronized or frozen after
  registration.
- Parallel execution shares the registered `Agent` instances across tasks.

Do not infer that this is the path used by `RuntimeAgentClient`; it is not
called by the traced REST path. Treat it as a separate API hardening task:
define registration/thread-confinement semantics and executor ownership before
changing its public shape.

## 7. Workflow execution remains a separate backend boundary

`AgentWorkflowFacade` resolves tenant through `WorkflowTenantContext` and
delegates to `AgentWorkflowService`. The service uses the backend-neutral
`WorkflowBackend` SPI and requires tenant-scoped run operations. This is a
legitimate independent workflow-run abstraction when the backend owns durable
workflow scheduling, signals, and history; it should not be conflated with the
single-agent ReAct invocation lifecycle.

The facade/service path is not shown to be the implementation behind
`DefaultExecutionEngine.executeWorkflow` in every deployment. Keep the
workflow backend optional and make the adapter relationship explicit rather
than forcing all workflow semantics into the agent execution record.

## 8. Recommended implementation order

### P0 — make live execution authority durable and observable

1. The in-process live authority is already registered by
   `AgentExecutionService`; `ExecutionResource` status and cooperative
   controls address that same object.
2. Define a durable, tenant-scoped execution directory/record that can locate
   live or terminal executions across replicas and restarts. Preserve the
   current in-process lookup as an optimization, not the source of truth.
3. Connect event history to the tenant-scoped event ledger with an explicit
   durability mode and fail-closed behavior when tenant-aware reads are not
   supported.
4. Connect recovery assessment only after the durable execution record,
   checkpoint owner, continuation revision and fencing semantics are proven.
   Do not reintroduce a shadow mutable lifecycle state machine.

### P0 — preserve graph caller and request context

- Trusted caller propagation is already implemented through `AgentCallerContext` and the corresponding `AgentExecutionService.create` overload.
- Merged PR #53 preserves the original request envelope while overriding tenant/user fields from the trusted caller.
- Broader tests for user/service/anonymous principals, permissions, cancellation, and end-to-end graph invocation remain required.

### P1 — make durability mode operationally explicit

1. Define production profile requirements for PostgreSQL checkpoint storage.
2. Expose the selected durability mode through startup validation and readiness
   diagnostics.
3. Add an integration test that creates a checkpoint, restarts the runtime,
   reloads it under the same tenant, and rejects cross-tenant reads.
4. Keep in-memory mode supported for embedded/test deployments, but label it
   non-durable.

### P1 — finish continuation before claiming recovery

1. Resolve exact agent definition revision and provider/model/tool revisions.
2. Restore a versioned ReAct cursor and conversation/tool state.
3. Prove pending tool calls cannot execute twice across crash/retry.
4. Re-authenticate current roles/permissions at resume; never restore claims
   from checkpoint metadata.
5. Test restart, stale checkpoint, tenant mismatch, provider mismatch,
   tool idempotency, and cancellation races.

### P2 — harden standalone orchestration API

Give `AgentOrchestrator` explicit executor ownership/close semantics and a
safe registration model. Keep this independent from the P0 runtime authority
work unless a real production call path proves it is used by runtime requests.

## 9. Non-goals and preservation constraints

- Do not delete `andalus-harness`, `andalus-execution-api/core`,
  `andalus-engine`, `andalus-workflow`, or `andalus-orchestration` based
  solely on overlapping names.
- Do not collapse graph scheduling, tool governance/action journaling, workflow
  backend scheduling, and agent invocation into one god-service.
- Do not remove compatibility constructors or legacy overloads until
  deprecation and consumer evidence support doing so.
- Keep the current fail-closed behavior for tenantless persistence and
  unsupported resume/approval operations until replacements are verified.
- This audit adds no code changes and makes no claim that the identified fixes
  have already been implemented.
