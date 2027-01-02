# Durable Execution State Lookup

**Date:** 2027-01-02  
**Scope:** Read-only status lookup from the existing atomic lifecycle projection.

## Behavior

`GET /api/v1/executions/{executionId}/state` first checks the current runtime's live execution registry. If no live object is present, it reads the tenant-scoped `ExecutionLifecycleRecord` through the existing `ExecutionLifecycleTransaction`.

The response identifies its source:

- `LIVE_RUNTIME`: a live `AgentExecution` object is registered on this runtime instance.
- `DURABLE_PROJECTION`: the state was read from the committed lifecycle projection.

The durable response includes the lifecycle version, status, phase, attempt, iteration, and last update timestamp. The lookup applies the authenticated tenant scope and validates that the returned record matches both requested tenant and execution IDs.

## What this does not do

- It does not create or reconstruct an `AgentExecution` object.
- It does not resume, retry, or mutate the execution.
- It does not prove that the execution's agent definition, provider/model configuration, tools, credentials, or ReAct cursor can be resolved.
- It does not replace checkpoint lookup or the continuation restoration contract.

The endpoint returns not-found when neither a live execution nor a durable lifecycle projection exists. A configured durable lifecycle store is required for cross-process lookup; absence of that optional backend does not silently fall back to a different tenant or legacy namespace.

## Architecture

This reuses `ExecutionLifecycleTransaction.load(tenantId, executionId)`, which is already the read side of the existing versioned lifecycle persistence boundary. No new repository, table, migration, or lifecycle authority is introduced.
