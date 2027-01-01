# Runtime Execution Registry and REST Control

**Date:** 2027-01-01  
**Scope:** Tenant-scoped lookup of live `AgentExecution` instances and REST lifecycle controls.

## What changed

`AgentExecutionService` now indexes created executions by the exact pair `(tenantId, executionId)`. The registry stores weak references, expunges collected entries through a `ReferenceQueue`, and deliberately does not publish tenantless/anonymous executions to authenticated tenant-scoped lookup.

The REST state endpoint reads the status from the registered live `AgentExecution`. The transition endpoint no longer writes an independent state machine. It permits only two operations that the runtime interface already implements:

- `PAUSED`: invokes the execution's cooperative safe-point pause and returns success only when the live execution reports `PAUSED`.
- `CANCELLED`: invokes the execution's cancellation token/lifecycle path and returns success only when the live execution reports `CANCELLED`.

Arbitrary client-selected states such as `COMPLETED` and `FAILED` are rejected. Terminal executions cannot be controlled. An execution not found in this runtime instance's tenant partition returns `404 EXECUTION_NOT_FOUND`.

## Deliberate limits

This registry is an **in-process live-object index**, not a durable execution catalogue:

- It does not provide cross-replica lookup or survive process restart.
- Weak references mean the registry does not extend an execution object's lifetime; a collected execution is no longer addressable here.
- It does not supply durable transition history. The REST history endpoint remains unavailable rather than presenting checkpoint history as transition history.
- It does not make continuation restoration available. Recovery endpoints remain unavailable until exact dependency/version resolution and ReAct cursor restoration are implemented.
- It does not add a new state machine or duplicate the lifecycle state held by `DefaultAgentExecution`.

The existing `ExecutionProducer` and framework state-machine components are retained for compatibility with other consumers; the live REST status/control path no longer uses them.

## Follow-up

A durable, tenant-scoped execution record and append-only transition history should replace this process-local index for production multi-replica deployments. Runtime creation and transition events should update that record transactionally or through a well-defined outbox. Recovery must consume the same authoritative record and checkpoint repository, and must remain unavailable until executable continuation is proven.

## Verification

The change includes unit tests for tenant isolation, live status projection, cooperative pause/cancel delegation, rejection of arbitrary terminal-state requests, and explicit unavailability of history/recovery. Source-level inspection was performed. Maven builds/tests have not been run in this environment; CI must be checked before merge.
