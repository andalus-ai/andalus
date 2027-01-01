# Execution Lifecycle Durability and Event-Ledger Audit

**Date:** 2027-01-01  
**Scope:** Runtime-created agent execution status, lifecycle transition history, checkpoint persistence, tenant isolation, and REST history readiness.  
**Method:** Source and migration inspection on `main` at `76c9cbab7f3e09ac1d497ed8ca61b72ceda1dd34`. No build, database, or runtime test was executed for this audit.

## Executive finding

Andalus has a useful PostgreSQL checkpoint persistence path, but it does **not** yet have a durable, tenant-scoped lifecycle event ledger for the live `AgentExecution` lifecycle.

The distinction matters:

- A checkpoint is a versioned snapshot intended to support continuation.
- A lifecycle event is an immutable fact describing a transition or occurrence.
- A current-state projection is a queryable summary derived from authoritative transitions.
- The live `AgentExecution` object is process-local and cannot be the durable source of truth after process loss.

The REST lifecycle integration merged in PR #34 correctly reads and controls live execution objects while they remain registered. It intentionally leaves history and recovery unavailable. This audit confirms that keeping those endpoints fail-closed is still correct.

## Verified source facts

### 1. The current EventLedger SPI is not tenant-scoped

`framework/andalus-runtime-spi/.../execution/event/EventLedger.java` accepts only `executionId` for writes and reads. It has no tenant coordinate in its method contract.

`ExecutionEvent` likewise contains `eventId`, `executionId`, sequence, timestamp, type, actor, payload, and correlation ID, but no tenant ID.

This means a durable implementation cannot safely establish tenant ownership from the event contract alone. Deriving ownership later from a checkpoint or arbitrary payload would be unsafe.

### 2. The only runtime EventLedger implementation found is in-memory

`runtime/andalus-runtime-core/.../execution/event/InMemoryEventLedger.java` stores events and metrics in application-local concurrent maps. It orders returned events by the caller-provided sequence and is not restart-safe or cross-replica.

Its class documentation describes it as suitable for development, testing, and single-node production, but that wording must not be interpreted as durable audit retention or crash recovery.

### 3. Lifecycle state already emits events, but those events are not durable

`DefaultExecutionStateStore` emits lifecycle events through `EventLedger` for phase/status transitions, completion, failure, and checkpoint creation. It also keeps the current `AgentExecutionState` projection in a process-local map.

The state store knows the tenant ID, so the event append boundary is a viable place to propagate trusted tenant scope. It must not reconstruct tenant scope from an event payload.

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

`ExecutionResource` currently returns `EXECUTION_HISTORY_UNAVAILABLE`. It must remain unavailable until a tenant-scoped durable event authority is wired to the actual lifecycle transition path and queried with the authenticated tenant.

Recovery must remain separately unavailable until exact continuation restoration is implemented. Checkpoint existence alone does not prove that provider/model/tool revisions, execution cursor, pending side effects, and safe-point state can be restored.

## Required next implementation slice

Do this additively and keep the existing compatibility surface:

1. **Tenant-scoped event contract.** Add explicit tenant-aware append and query methods to `EventLedger`. Preserve existing tenantless methods as clearly marked legacy compatibility paths; do not silently infer a tenant.
2. **In-memory compatibility.** Make the in-memory implementation isolate entries by `(tenantId, executionId)` for tenant-aware methods. Keep legacy methods in a reserved compatibility namespace rather than sharing tenant data.
3. **PostgreSQL event ledger.** Add an append-only table with a database-generated per-row ordering key, tenant and execution indexes, event identity, event type, timestamp, actor, correlation ID, and JSONB payload. Use parameterized SQL and transaction boundaries. Do not make caller-provided sequence the cross-process ordering authority.
4. **Lifecycle wiring.** Update `DefaultExecutionStateStore` to append using its already-trusted tenant ID. Do not change unrelated agent/model/tool event producers until their tenant context is proven at each call site.
5. **Explicit durability mode.** Keep in-memory as the default development/test implementation. Select PostgreSQL only through an explicit configuration property; readiness must fail when PostgreSQL mode is requested but its schema or datasource is unavailable.
6. **REST history.** Query only by authenticated tenant and execution ID. Return a stable ordered page/cursor contract, not an unbounded event dump. Do not claim durable history when the selected ledger is in-memory.
7. **Verification.** Add tests for tenant isolation, identical execution IDs in different tenants, append ordering across independent store instances, restart persistence, duplicate event identity behavior, pagination boundaries, and PostgreSQL schema readiness.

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
| Lifecycle event contract | Tenantless `EventLedger` SPI | Insufficient for multi-tenant durable audit |
| Event ledger implementation | `InMemoryEventLedger` | Process-local only |
| REST transition history | Explicit 503 response | Correctly unavailable |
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
