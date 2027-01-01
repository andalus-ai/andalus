# REST execution tenant isolation

**Status:** containment tranche implemented; tenant-aware storage adapters remain required  
**Date:** 2027-01-01  
**Scope:** legacy REST checkpoint and execution lifecycle endpoints

## Verified risk

The legacy REST resources previously called global execution contracts:

- `CheckpointStore`: checkpoint lookup by checkpoint ID and history/latest lookup by execution ID, with no tenant argument.
- `ExecutionStateMachine`: state and transition operations keyed only by execution ID. The default implementation stores state and history in process-local maps keyed only by execution ID.
- `ExecutionRecoveryCoordinator`: assess, plan and execute operations accepted execution IDs/plans without tenant scope.

The REST resources did not derive tenant ownership from an authenticated identity. Existing unit tests exercised the global methods and treated successful access as expected behavior. This was not evidence of tenant isolation.

## Containment implemented

1. Both REST resources require an authenticated Quarkus `SecurityIdentity`.
2. The tenant is taken only from the trusted `tenantId` identity attribute. Missing, blank or anonymous identity is rejected; request headers and execution identifiers are not treated as tenant proof.
3. The three portable Framework contracts now expose additive tenant-scoped overloads:
   - checkpoint save/get/list/latest;
   - execution state/transition/history;
   - recovery assess/plan/execute.
4. The new SPI defaults throw `UnsupportedOperationException`. Existing implementations remain source-compatible but cannot silently service a tenant-scoped REST request through their old global methods.
5. The REST resources call only the tenant-scoped overloads. Unsupported adapters map to HTTP 503. This deliberately makes the legacy endpoints unavailable until a tenant-aware implementation is wired.
6. Tests now assert that the existing legacy adapters fail closed and that missing tenant identity is rejected before storage access.

## In-memory adapter implementation

The in-memory execution core now implements the additive tenant-scoped checkpoint and state-machine methods:

- Checkpoint keys are `(tenantId, checkpointId)` and histories are `(tenantId, executionId)`.
- Duplicate checkpoint IDs and sequence ordering are enforced within a tenant/execution scope, so identical IDs can safely exist in separate tenants.
- State and transition history use `(tenantId, executionId)` keys. Reusing an execution ID in another tenant does not expose or mutate the first tenant's state.
- Recovery assessment and planning consult the tenant-scoped checkpoint store and reject stale assessments.

These adapters remain process-local and non-durable. They are suitable for development and tests, not production persistence.

## Important limitations

This is a containment change, not a completed tenant persistence implementation. It does not yet provide usable multi-tenant checkpoint, state-history or recovery operations. Current legacy adapters do not implement the new overloads, so they return the fail-closed path.

The `tenantId` attribute must be populated by a trusted authentication mechanism in each deployment. `@Authenticated` does not configure an identity provider or establish tenant claims by itself. Tenant-scoped recovery execution remains fail-closed: the durable lease, execution-state, attempt and restoration stores have not yet been proven tenant-scoped, so the coordinator does not delegate execution through legacy global recovery operations.

## Recovery ownership contracts added

The execution API now exposes additive tenant-scoped overloads for the durable recovery ownership ports:

- `LeaseManager`: acquire, renew, release, validate fencing token, inspect current token and read lease by `(tenantId, executionId)`.
- `ExecutionStateStore`: load and version by `(tenantId, executionId)`; save under an explicit tenant and tenant-local fencing validation.
- `ExecutionAttemptStore`: persist, update, read, list and resolve lineage within an explicit tenant scope.
- Every new default validates required tenant coordinates and throws `UnsupportedOperationException`; it never delegates to an executionId-only legacy method. Existing implementations remain source-compatible but cannot service the tenant-scoped path until they implement these overloads.
- Attempt save validates that the attempt and lineage identify the same execution and attempt before rejecting unsupported tenant storage.

## Required next implementation

- Implement durable tenant partitioning in concrete lease, state and attempt adapters; tenant must participate in primary/unique keys, query predicates, ordering, optimistic concurrency and fencing-token validation.
- Bind execution identity and recovery plans to the authenticated tenant at the persistence boundary; do not infer tenant ownership from execution IDs, attempt IDs or JSON payloads.
- Add Postgres migration tests against populated legacy schemas, including collisions across tenants and safe legacy-row treatment.
- Add Quarkus integration tests with real authentication/claim mapping and HTTP requests proving cross-tenant reads, writes, transitions and recovery are denied.
- Keep recovery execution fail-closed until all durable adapters implement and prove these tenant-scoped contracts.
- Do not restore the legacy global REST path as a fallback. Any compatibility adapter must explicitly bind a single-tenant deployment and be opt-in.

## Release posture

The legacy REST module is opt-in under `legacy-aqli-sdk`. Until tenant-aware adapters and transport-level integration tests exist, the checkpoint and execution lifecycle endpoints are not certified for multi-tenant production use. A 503 from the new tenant-scoped SPI is an intentional safety response, not an operational success.
