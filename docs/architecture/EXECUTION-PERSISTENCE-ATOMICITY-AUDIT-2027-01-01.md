# Execution Persistence Atomicity Audit

**Date:** 2027-01-01  
**Audited revision:** `40cfa65ca56e696a3f211877539c50e192d13516`  
**Scope:** Runtime execution lifecycle transitions, PostgreSQL checkpoint persistence, PostgreSQL event persistence, transaction ownership, and crash consistency.  
**Method:** Static source and migration inspection. No Maven build, Quarkus test, PostgreSQL/Testcontainers run, or fault-injection test was executed.

## Executive finding

Andalus now has separate tenant-scoped PostgreSQL adapters for execution checkpoints and lifecycle events. Both adapters use explicit, store-owned JDBC transactions and per-execution PostgreSQL advisory locks. They do **not** share a transaction or commit boundary.

The runtime therefore does not provide atomic consistency across:

1. the process-local `AgentExecutionState` projection;
2. the persisted execution checkpoint;
3. the persisted lifecycle event.

This is not a defect that can safely be fixed by merely changing append order or suppressing exceptions. It is an ownership/transaction-boundary problem. Do not describe the current combination as a transactional event journal, transactional outbox, or crash-consistent lifecycle store.

The correct next engineering step is to define one narrow persistence operation that commits the authoritative transition record and its corresponding event (and, where required, checkpoint reference) in one database transaction. The in-memory state should become a projection of the committed result, not an independent authority. Preserve the existing public SPIs and adapters while introducing that capability additively.

## Verified source facts

### 1. The checkpoint adapter owns and commits its JDBC transaction

`PostgresExecutionCheckpointValueStore.save(tenantId, checkpoint)` obtains a connection from its configured `DataSource`, rejects a connection that is already non-auto-commit, starts its own transaction, obtains a transaction-scoped advisory lock, inserts the checkpoint, and commits.

The explicit rejection of a host-managed transaction is intentional: the adapter does not want to commit a transaction owned by another component. This also means it cannot currently participate in a transaction coordinated by the runtime state store.

### 2. The event-ledger adapter independently owns and commits its JDBC transaction

`PostgresEventLedger.record(tenantId, event)` follows the same ownership pattern with a connection obtained from its own configured `DataSource`: it rejects non-auto-commit connections, starts a local transaction, obtains an advisory lock, appends or validates an idempotent replay, and commits.

Although both adapters use transaction-scoped advisory locks derived from tenant and execution identity, each lock is released when that adapter's own transaction commits. The two store calls are not one transaction and cannot make each other's writes atomic.

### 3. Ordinary status transitions mutate process-local state before appending events

`DefaultExecutionStateStore.transitionStatus` changes the `states` map inside `ConcurrentHashMap.compute`, then calls `recordStatusChange` after the map mutation. The event append is outside the state mutation and outside a shared database transaction.

`complete` and `fail` similarly publish a new in-memory state and then append the lifecycle event. A process crash between these operations can leave the process-local outcome unpublished to the ledger. An append failure can also be reported after the local state has already changed.

`transition` updates the phase projection and appends its event afterward. These phase events are not transactionally coupled to a durable execution record.

### 4. Checkpoint and pause paths have different partial-commit windows

The ordinary `checkpoint` path:

1. reads the current in-memory state;
2. constructs and persists a checkpoint;
3. publishes the checkpoint ID into the in-memory projection;
4. attempts to append `CHECKPOINT_CREATED`.

The checkpoint append is deliberately best-effort: a ledger failure is logged after the checkpoint is already committed. That avoids falsely reporting the committed checkpoint as failed, but it means the checkpoint and event history can diverge.

The `pauseAndCheckpoint` path persists the PAUSED checkpoint inside the per-execution map computation before publishing PAUSED to that store instance's in-memory readers. After the map operation, it independently attempts the status event and checkpoint-created event; both failures are logged and swallowed. The checkpoint can therefore exist without one or both corresponding events.

### 5. The local map does not provide cross-process transition fencing

The state store uses per-key `ConcurrentHashMap.compute` to serialize operations within one Java object instance. The source comment on `pauseAndCheckpoint` explicitly acknowledges that a distributed worker lease/fence is still required to exclude another runtime process owning the same execution.

Database advisory locks in the checkpoint and event adapters serialize writes within each adapter's transaction. They do not make the in-memory lifecycle transition compare-and-set global across runtime instances.

### 6. Checkpoints and events are separately configured persistence backends

The checkpoint adapter is selected by `andalus.execution.checkpoint-store=postgres`; the event adapter is selected by `andalus.execution.event-ledger=postgres`. Their independent properties allow mixed configurations. Readiness checks verify each selected schema, but schema availability is not evidence of atomicity or consistency between the two stores.

The event table has a database-generated `event_order`; the checkpoint table has its own generated `checkpoint_order`. These are independent ordering domains. Neither order establishes a single total order across checkpoint and event rows.

## Failure windows

| Operation | Durable/visible ordering | Possible inconsistency |
|---|---|---|
| Status transition | Local map update, then event append | State changes while event is absent or append reports failure |
| Complete/fail | Local terminal state, then event append | Terminal state and event can diverge |
| Phase transition | Local phase update, then event append | Phase event can be missing |
| Ordinary checkpoint | Checkpoint commit, local checkpoint-ID update, best-effort event | Checkpoint exists without checkpoint-created event |
| Pause and checkpoint | Checkpoint commit, local PAUSED publication, best-effort status and checkpoint events | PAUSED checkpoint exists with missing event(s) |
| Process restart | Checkpoint reload only | Uncheckpointed state and event stream cannot reconstruct the full current projection |

These are source-derived failure windows, not claims that a particular production incident has occurred.

## Recommended design boundary

Do not introduce a general-purpose transaction framework or broker just to hide the current gap. First establish the smallest domain-specific atomic persistence contract needed by this runtime.

A viable incremental target is a tenant-scoped execution lifecycle repository/transaction boundary that can:

- validate the expected prior version/status for one execution;
- append the transition event with a stable event identity;
- update the authoritative current execution record/version;
- optionally persist a checkpoint or checkpoint reference when that operation requires it;
- commit all rows using one connection and one database transaction;
- return the committed state/version for updating the in-memory read projection.

The exact public contract should be decided only after confirming whether the existing checkpoint envelope contains every field required for the authoritative execution record. Avoid duplicating the entire checkpoint payload in a second current-state table unless the query and recovery requirements justify it.

The current adapters can remain available for compatibility and non-transactional use. Add a transaction-capable implementation behind an explicit opt-in mode; do not silently change existing store semantics or claim that the legacy adapters became atomic.

## Implementation sequence

1. **Specify invariants.** Define transition identity, expected-version behavior, event identity/idempotency, checkpoint inclusion rules, tenant scope, and conflict behavior. Define which lifecycle transitions require a checkpoint.
2. **Inspect persisted state completeness.** Compare `AgentExecutionState`, `ExecutionStateSnapshot`, checkpoint envelope contents, and the live `AgentExecution` lifecycle. Do not assume a checkpoint is sufficient for resuming provider/tool execution.
3. **Add an additive transaction SPI.** Keep current methods and compatibility constructors. A capability must make transaction ownership explicit; do not pass a raw connection through public agent APIs.
4. **Implement one PostgreSQL transaction owner.** Use one connection for the execution record, event append, and any checkpoint write included in that operation. Preserve tenant predicates and idempotency constraints.
5. **Make the in-memory state a post-commit projection.** Publish a new state only after the authoritative transaction commits. Use optimistic version checks or a worker lease/fence for competing runtime instances.
6. **Add failure-injection and PostgreSQL integration tests.** Cover rollback after each write, uncertain commit/retry, concurrent transitions from two store instances, tenant isolation, checkpoint/event ordering, and restart reconstruction.
7. **Expose history only after a stable query contract exists.** Add tenant-authenticated pagination/cursors and ensure event reads use the same authoritative ordering model.
8. **Keep recovery disabled** until exact continuation restoration, provider/model/tool revision pinning, pending side-effect handling, and safe-point semantics are proven.

## Explicit non-goals

- Do not call the current event ledger a transactional outbox.
- Do not promise exactly-once external side effects.
- Do not infer global ordering by comparing `event_order` and `checkpoint_order`.
- Do not merge the separate Harness/Gamelan workflow journals into this lifecycle repository without proving common ownership and semantics.
- Do not enable REST history or recovery solely because both PostgreSQL schemas pass readiness.
- Do not remove existing checkpoint, event, state-store, or compatibility APIs.

## Source locations reviewed

- `runtime/andalus-runtime-core/src/main/java/tech/kayys/andalus/execution/DefaultExecutionStateStore.java`
- `runtime/andalus-runtime-core/src/main/java/tech/kayys/andalus/execution/ExecutionCheckpointStore.java`
- `runtime/andalus-runtime-core/src/main/java/tech/kayys/andalus/execution/ExecutionCheckpointValueStore.java`
- `runtime/andalus-runtime-core/src/main/java/tech/kayys/andalus/execution/PostgresExecutionCheckpointValueStore.java`
- `runtime/andalus-runtime-core/src/main/java/tech/kayys/andalus/execution/EncodedExecutionCheckpointStore.java`
- `runtime/andalus-runtime-core/src/main/java/tech/kayys/andalus/execution/ExecutionCheckpointStoreProducer.java`
- `runtime/andalus-runtime-core/src/main/java/tech/kayys/andalus/execution/event/PostgresEventLedger.java`
- `runtime/andalus-runtime-core/src/main/resources/db/migration/V20270101_01__tenant_scoped_execution_event_ledger.sql`
- `runtime/andalus-runtime-core/src/main/java/tech/kayys/andalus/execution/PostgresExecutionCheckpointReadinessCheck.java`
