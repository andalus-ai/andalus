# Execution Lifecycle Durability and Event-Ledger Audit

**Date:** 2027-01-01  
**Scope:** Runtime-created agent execution status, lifecycle transition history, checkpoint persistence, tenant isolation, and REST history readiness.  
**Method:** Source and migration inspection refreshed against `main` at commit
`1605e7667ac42fd3d27ebd86958fe018a038e799`. The accompanying PR adds
focused failure-ordering regression coverage; no Maven build, database run,
or runtime deployment has been executed.

## Executive finding

Andalus now has an opt-in PostgreSQL, tenant-scoped lifecycle event ledger as
well as tenant-scoped checkpoint persistence. The event SPI, in-memory and
PostgreSQL implementations, migration, and schema readiness check are already
present; the remaining work is not to invent another ledger.

The unresolved reliability boundary is the relationship between durable event
append, checkpoint writes, and the live in-process lifecycle projection. On the
reviewed main baseline, ordinary lifecycle methods could publish a local state
change before the corresponding event append succeeded. The accompanying
change reverses that ordering for phase/status/completion/failure transitions.
Checkpoint creation and pause/checkpoint still have separate best-effort event
writes, and no event replay reducer currently reconstructs the live projection
after restart.

The REST lifecycle integration correctly reads and controls live execution
objects while they remain registered. History and recovery remain fail-closed:
the REST resource does not yet query the durable ledger, and persisted
checkpoints do not prove exact executable continuation.

The distinction matters:

- A checkpoint is a versioned snapshot intended to support continuation.
- A lifecycle event is an immutable fact describing a transition or occurrence.
- A current-state projection is a queryable summary derived from authoritative transitions.
- The live `AgentExecution` object is process-local and cannot be the durable source of truth after process loss.
## Verified source facts

### 1. The EventLedger SPI now has explicit tenant-aware operations

`framework/andalus-runtime-spi/.../execution/event/EventLedger.java` retains
the original tenantless methods for source compatibility and adds explicit
tenant-aware append, query, metrics, and purge methods. The default tenant-aware
methods fail closed when an implementation has not opted in.

`ExecutionEvent` remains an immutable event value containing event ID,
execution ID, sequence, timestamp, type, actor, payload, and correlation ID.
Tenant ownership is carried separately as a trusted method argument and
persisted as a first-class database column; it is not inferred from event
payload or checkpoint metadata.

Legacy tenantless operations are isolated under the reserved
`__andalus_legacy__` namespace and are not visible through tenant-scoped
queries.

### 2. Runtime has both in-memory and PostgreSQL ledger implementations

- `InMemoryEventLedger` partitions tenant-aware data by
  `(tenantId, executionId)`; legacy calls use a separate reserved namespace.
  Tenant-aware reads preserve append order in-process. It is process-local and
  non-durable.
- `PostgresEventLedger` is selected explicitly with
  `andalus.execution.event-ledger=postgres`. It uses a tenant/execution
  advisory transaction lock, database-generated `event_order`, and
  `(tenant_id, execution_id, event_id)` idempotency. Conflicting reuse of an
  event ID is rejected.
- `PostgresEventLedgerReadinessCheck` verifies the configured schema without
  creating or repairing it. The deployment must apply
  `V20270101_01__tenant_scoped_execution_event_ledger.sql` before readiness
  can pass.

The PostgreSQL adapter has Testcontainers coverage for persistence across
instances, append ordering, tenant/legacy isolation, idempotent replay,
conflicting identities, metrics reconstruction, and tenant-scoped purge.
Those tests are source evidence only; this audit has not executed them.

### 3. Lifecycle events are tenant-routed, but event/state atomicity is incomplete

`AgentExecutionService` resolves the configured `EventLedger` through CDI
and passes it to `DefaultAgentExecution`. That execution constructs its
`DefaultExecutionStateStore` with the trusted tenant ID (or the isolated
legacy namespace for tenantless compatibility constructors).

`DefaultExecutionStateStore.recordEvent` uses the tenant-aware ledger methods
for explicit tenant IDs. Lifecycle phase/status changes, completion, failure,
and checkpoint creation emit events through this boundary.

**Reliability gap on the reviewed main baseline:** ordinary phase/status,
completion, and failure paths updated the process-local state map before
appending the corresponding event. If a PostgreSQL append failed, the caller
could observe an exception even though the in-memory lifecycle projection had
already advanced. The accompanying source change moves those event appends
inside the per-execution map computation and before publishing the new
projection. A failed append therefore leaves the previous local state visible.

This is an ordering improvement, not a claim of a single database transaction
covering the event row, checkpoint row, and live execution. Checkpoint creation
and `pauseAndCheckpoint` still commit checkpoint data separately and treat
secondary event-ledger failures as best-effort/logged. A crash after a durable
event append but before local projection publication also requires event
replay/reduction before a new process can reconstruct the exact current state.

### 4. PostgreSQL checkpoint storage is tenant-scoped and ordered, but is a different data model

The runtime has:

- `ExecutionCheckpointValueStore` and its tenant-aware overloads;
- `PostgresExecutionCheckpointValueStore`;
- `EncodedExecutionCheckpointStore`;
- `V20261210_01__execution_checkpoints.sql`;
- `V20261230_01__tenant_scope_execution_checkpoints.sql`.

The PostgreSQL adapter scopes reads and writes by `tenant_id` and `execution_id`, and uses database-generated `checkpoint_order` for history ordering. This is a useful implementation precedent.

However, checkpoint rows contain encoded snapshots, not an append-only sequence of all lifecycle transitions. They cannot be presented as execution history.

### 5. REST history remains correctly unavailable

`ExecutionResource` currently returns `EXECUTION_HISTORY_UNAVAILABLE` and
does not inject or query `EventLedger`. The durable PostgreSQL ledger is
therefore not yet exposed as an authenticated history API.

History should be added only with bounded cursor pagination, tenant ID taken
from `SecurityIdentity`, stable database append ordering, and a fail-closed
durability check. Do not expose an unbounded `events(tenantId, executionId)`
result as a REST response or silently present the in-memory backend as durable
audit history.

Recovery remains separately unavailable until exact continuation restoration
is implemented. Checkpoint existence alone does not prove that
provider/model/tool revisions, execution cursor, pending side effects, and
safe-point state can be restored.

## Required next implementation slice

Do this additively and keep the existing compatibility surface:

1. **Preserve the current tenant-aware contract and implementations.** Do not add another event SPI or duplicate the PostgreSQL ledger.
2. **Complete lifecycle failure semantics.** The accompanying change appends ordinary lifecycle events before publishing local phase/status/completion/failure projections. Add/retain tests for failed append behavior. Separately design the transaction boundary for pause/checkpoint and checkpoint-created events; do not imply those writes are atomic today.
3. **Bounded REST history.** Add a cursor/page contract that uses database `event_order` for PostgreSQL and a stable per-execution append cursor in memory. Query only by authenticated tenant and execution ID. Do not return an unbounded event list.
4. **Make durability visible.** Keep in-memory as the default development/test implementation. Select PostgreSQL only through explicit configuration; readiness must fail when PostgreSQL mode is requested but its schema or datasource is unavailable. The REST history endpoint must not advertise durable history when in-memory mode is selected.
5. **Prove state reconstruction before recovery.** Define an event reducer/replay boundary and reconcile it with checkpoint snapshots. Only then design durable execution-directory/current-state queries and connect recovery.
6. **Verification.** Execute tenant-isolation, independent-instance append ordering, restart persistence, duplicate event identity, pagination, schema readiness, and append-failure tests under Java 25/Quarkus 4.

## Concurrency and data-integrity requirements

- Database insertion order is authoritative across replicas; timestamps and process-local counters are not.
- Appends must be immutable. Retention/deletion, if later required, must be an explicit administrative policy and must not masquerade as ordinary event mutation.
- Tenant scope must be part of every key, unique constraint, and query predicate.
- Event identity and execution identity must be validated before persistence.
- JSON payload serialization failures must fail the append; silently dropping lifecycle evidence is not acceptable.
- The lifecycle transition and its event append eventually need one transaction/atomic authority. A durable event append performed after an in-memory state mutation still has a crash window. Do not advertise atomic lifecycle history until this is solved.
- Do not add another state machine. A durable execution record/projection should be derived from the authoritative transition append or committed with it.

## Current readiness

| Capability | Evidence | Assessment |
|---|---|---|
| Live status and cooperative controls | Merged PR #34, process-local live object registry | Available only on the runtime instance holding the live execution |
| Durable checkpoints | PostgreSQL checkpoint adapter and tenant migration | Implemented as checkpoint persistence, not lifecycle history |
| Lifecycle event contract | Tenant-aware methods plus isolated legacy compatibility methods | Implemented; ordinary lifecycle writes use trusted tenant scope |
| Event ledger implementation | `InMemoryEventLedger` and opt-in `PostgresEventLedger` | PostgreSQL adapter implemented; lifecycle atomicity and REST exposure remain incomplete |
| REST transition history | Explicit 503 response; no ledger injection/query | Correctly unavailable until bounded tenant-scoped API is implemented |
| Crash/cross-replica recovery | No proven end-to-end continuation restoration | Not production-ready |

## Explicit non-goals for this slice

- Do not enable resume/recovery merely because checkpoints are persisted.
- Do not replace or delete existing checkpoint, harness journal, or event APIs.
- Do not unify the distinct graph/harness journal and agent runtime ledger without proving their event semantics and ownership are the same.
- Do not claim exactly-once side effects; that requires idempotency and external side-effect coordination beyond event persistence.
- Do not introduce a generic event platform abstraction or broker dependency before a concrete durability requirement exists.

## Source locations reviewed

- `framework/andalus-runtime-spi/src/main/java/tech/kayys/andalus/execution/event/EventLedger.java`
- `framework/andalus-runtime-spi/src/main/java/tech/kayys/andalus/execution/event/ExecutionEvent.java`
- `runtime/andalus-runtime-core/src/main/java/tech/kayys/andalus/execution/event/InMemoryEventLedger.java`
- `runtime/andalus-runtime-core/src/main/java/tech/kayys/andalus/execution/DefaultExecutionStateStore.java`
- `runtime/andalus-runtime-core/src/main/java/tech/kayys/andalus/execution/ExecutionCheckpointValueStore.java`
- `runtime/andalus-runtime-core/src/main/java/tech/kayys/andalus/execution/PostgresExecutionCheckpointValueStore.java`
- `runtime/andalus-runtime-core/src/main/java/tech/kayys/andalus/execution/EncodedExecutionCheckpointStore.java`
- `runtime/andalus-runtime-core/src/main/resources/db/migration/V20261210_01__execution_checkpoints.sql`
- `runtime/andalus-runtime-core/src/main/resources/db/migration/V20261230_01__tenant_scope_execution_checkpoints.sql`
- `api/andalus-api-rest/src/main/java/tech/kayys/andalus/api/rest/execution/ExecutionResource.java`
