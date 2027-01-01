# Tenant-Scoped Execution History API

**Date:** 2027-01-02  
**Scope:** Bounded event-history reads through the existing execution event ledger.

## Endpoint

`GET /api/v1/executions/{executionId}/history?limit=50&cursor={opaque-cursor}`

The endpoint requires an authenticated identity with a nonblank `tenantId` attribute. The tenant is taken only from `SecurityIdentity`; it is never accepted from a query parameter, path parameter, or event payload.

## Pagination contract

- Default page size: 50.
- Accepted page size: 1–200.
- `cursor` is opaque, versioned, and represents an append position.
- The first page omits the cursor.
- A response includes `events`, `nextCursor`, `hasMore`, and `durability`.
- Events are returned in append order, not caller-supplied event sequence order.
- Invalid cursors and out-of-range page sizes return HTTP 400.
- Storage failures return HTTP 503; the endpoint does not fall back to an unbounded query.

PostgreSQL uses the existing database-generated `event_order` identity with keyset pagination (`event_order > cursor`) and a bounded SQL `LIMIT`. The existing tenant/execution history index supports this access path. No migration or new persistence adapter is required.

The in-memory implementation uses its append-list position and returns `durability: PROCESS_LOCAL`. PostgreSQL reports `durability: DURABLE`. This value describes the configured ledger backend; it does not imply that all checkpoint writes and event appends are transactionally atomic.

## Security and operational boundaries

- Every page query applies both authenticated tenant ID and execution ID before pagination.
- The cursor is a position token, not an authorization credential. Tenant authorization is re-evaluated on every request.
- Legacy tenantless ledger entries are not visible through this endpoint.
- A page may be empty when no events exist for the tenant/execution pair. This API does not introduce a durable execution catalogue or prove that an execution existed.
- The endpoint exposes the event ledger as recorded. It does not claim to reconstruct current execution state or enable recovery.
- The in-memory ledger is process-local and non-durable. Use the explicit PostgreSQL ledger configuration for durable history.

## Remaining durability work

Checkpoint persistence and lifecycle event append are not one database transaction. Pause/checkpoint still has best-effort secondary event writes. A future recovery implementation must define replay/reduction and exact continuation restoration independently of this history API.
