# Execution Lifecycle Transaction Integration — 2027-01-02

## Purpose

This document records the first runtime integration of the PostgreSQL
`ExecutionLifecycleTransaction` capability introduced by PR #57. The transaction
is now discoverable by `AgentExecutionService` and is passed to each
`DefaultAgentExecution` state store when the PostgreSQL lifecycle backend is
enabled.

This is an incremental persistence boundary, not a claim that all execution
state, checkpoints, or side effects are transactionally durable.

## Configuration

Enable both backends against the same PostgreSQL database:

```properties
andalus.execution.lifecycle-store=postgres
andalus.execution.event-ledger=postgres
```

The lifecycle backend is selected by the CDI bean guarded by
`andalus.execution.lifecycle-store=postgres`. The event ledger must also use
PostgreSQL because the lifecycle transaction writes its immutable events into
the shared `andalus_execution_events` table created by migration
`V20270101_01`. The current-state projection is created by migration
`V20270101_02`.

Existing constructors for `DefaultExecutionStateStore` and
`DefaultAgentExecution` retain their previous behavior. The CDI-managed
`AgentExecutionService` discovers the optional transaction bean and passes it
through the execution factory for authenticated executions with a
trusted, non-blank tenant ID. Anonymous executions deliberately retain the
legacy/in-memory path even when the PostgreSQL lifecycle backend is enabled.
Tenantless/legacy state stores cannot be configured with this backend.

## What is now committed atomically

For a trusted, non-legacy tenant, the following operations commit the
versioned current-state projection and the corresponding lifecycle event in
one PostgreSQL transaction before publishing the new local state:

- `transitionStatus` for statuses with a canonical lifecycle event mapping;
- successful completion;
- failure.

The lifecycle version is used as the lifecycle event sequence for this
transaction boundary. A stale compare-and-set version raises
`ConcurrentModificationException`; the local state store refreshes its
projection from the durable record before propagating the conflict.

When the backend is not selected, the existing in-memory state store and
EventLedger behavior remains unchanged.

## Deliberate limitations

The following are not covered by this integration:

- `pauseAndCheckpoint` fails closed when the PostgreSQL lifecycle transaction
  is enabled. The checkpoint store and lifecycle transaction still own
  separate transactions; publishing a paused lifecycle record without its
  resumable checkpoint would be unsafe.
- Phase changes, heartbeat, attempt increments, configuration/progress
  mutations, and checkpoint metadata are not independently committed to the
  lifecycle table. Their latest values are captured only when a subsequent
  lifecycle transition commits.
- Checkpoint writes are not atomic with lifecycle state or event writes.
- Tool/provider side effects, approval suspension, exact continuation,
  restart recovery, cross-replica execution ownership, and exactly-once
  execution are not implemented by this change.
- The local execution object and its other mutable projections remain
  process-local.

Do not advertise this backend as complete durable execution recovery. The
existing REST history/recovery endpoints remain unavailable until their
authoritative read and continuation paths are integrated.

## Verification status

Focused unit tests cover transaction wiring, event/state commit ordering,
failure without local publication, stale-version refresh, and fail-closed
pause behavior. PR #57 supplies the PostgreSQL transaction implementation and
Testcontainers tests for persistence, tenant isolation, version fencing, and
rollback.

No Maven build, unit test suite, PostgreSQL/Testcontainers run, or CI result is
claimed by this implementation session. Run the focused runtime-core tests
and the PostgreSQL integration tests in CI before removing draft status or
treating this capability as release-verified.
