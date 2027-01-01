# Execution Lifecycle Authority Audit

**Date:** 2027-01-01  
**Scope:** Runtime execution lifecycle, REST lifecycle endpoints, checkpoint and recovery ownership  
**Method:** Source inspection of the current `main` tree; no runtime behavior or persistence durability is inferred from type names.

## Finding

The REST lifecycle API does not currently observe or control the live `AgentExecution` lifecycle. It is backed by a separate state machine and recovery/checkpoint implementation.

This is a correctness issue, not merely duplicated abstraction:

- `DefaultAgentExecution` creates its own `DefaultExecutionStateStore` and updates it as the ReAct loop starts, completes, fails, pauses, or checkpoints.
- `AgentExecutionService` creates `DefaultAgentExecution` instances but does not expose a shared live-execution registry or bind their state stores to the REST lifecycle SPI.
- `ExecutionResource` injects `ExecutionStateMachine` and `ExecutionRecoveryCoordinator`, then reads and mutates those services independently of the active `AgentExecution`.
- `ExecutionProducer` supplies a standalone `DefaultExecutionStateMachine` and an in-memory checkpoint store. These are not the runtime's `ExecutionCheckpointStore` / `DefaultExecutionStateStore`.
- A successful REST transition therefore proves only that the detached state machine accepted a transition. It does not prove that the agent execution was paused, cancelled, resumed, completed, or failed.
- The REST recovery coordinator is likewise produced from the separate framework checkpoint/recovery package; it is not wired to the runtime execution's continuation reconstruction path.

## Immediate containment

The REST state, history, transition, and recovery endpoints now fail closed with HTTP 503 and error code `EXECUTION_LIFECYCLE_AUTHORITY_UNAVAILABLE`. This preserves route compatibility while preventing clients from receiving fabricated lifecycle state or mutating a detached state machine as if it controlled the live execution.

The endpoint methods still validate execution IDs and require a trusted tenant claim before returning the unavailable response. Existing runtime execution and checkpoint behavior is not modified by this containment change.

## Canonical ownership direction

Do not add another state machine. The next implementation should converge on one tenant-scoped execution record owned by the runtime:

1. Define or select one lifecycle contract that represents the live execution identity, tenant, current status, version, timestamps, and transition history.
2. Have runtime execution creation register the authoritative record before execution becomes externally observable.
3. Have the live execution publish guarded lifecycle transitions to that record, including terminal outcomes and cooperative pause/cancel outcomes.
4. Make REST query and control operations delegate to that runtime-owned authority. A control operation must invoke a real runtime capability and report success only after the runtime confirms it.
5. Use the same tenant-scoped checkpoint/recovery repository for status, history, recovery assessment, and continuation. A checkpoint alone must not imply executable continuation.
6. Preserve the existing `AgentExecution`, `ExecutionStateStore`, checkpoint, and REST contracts where possible; add adapters and compatibility paths rather than deleting modules or replacing existing implementations.

## Explicitly out of scope

- Re-enabling REST state/history/transition/recovery endpoints by simply reconnecting the old standalone state machine.
- Treating a process-local in-memory map as crash-durable or cross-replica authority.
- Claiming resume support before exact agent/provider/model/tool revision resolution and execution cursor restoration exist.
- Allowing callers to request arbitrary terminal states such as `COMPLETED` or `FAILED`.

## Verification status

This is a source-level audit and containment change. The repository build and tests have not been run in this environment. The new REST unit tests assert that the detached endpoints fail closed and that a rejected client transition does not mutate the standalone state machine. CI results must be checked on the pull request before merge.
