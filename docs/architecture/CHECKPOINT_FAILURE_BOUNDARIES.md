# Checkpoint Failure Boundaries

## Runtime write sequence

Runtime lifecycle checkpoints are persisted through `ExecutionCheckpointStore`. The ReAct checkpoint bridge then writes the legacy Framework Runtime-SPI `CheckpointStore` containing only `AgentContext`.

The operations are sequential and are not a cross-store transaction.

## Failure semantics

| Failure | Required/observed behavior |
|---|---|
| Primary lifecycle checkpoint store rejects save | Propagate failure; do not publish checkpoint ID or append history |
| In-memory state projection update | Checkpoint already committed; reconcile from the committed checkpoint if this projection fails |
| Optional event-ledger append after primary commit | Log failure; do not report the already committed checkpoint as failed |
| Compatibility AgentContext store save | Separate sequential write; failure remains visible and can leave a lifecycle checkpoint without a matching compatibility snapshot |
| Process restart with in-memory stores | No crash durability guarantee |
| PostgreSQL `ExecutionCheckpointValueStore` | JSONB envelope is committed transactionally and survives process restart; database-generated order defines latest/history, and identical checkpoint replay is idempotent |
| Restart with PostgreSQL checkpoint present | Lifecycle state can be hydrated from the persisted envelope, but the ReAct loop is not automatically restarted and the legacy context-only write remains a separate operation |

A fault-injection test now verifies that a primary-store exception propagates and leaves the checkpoint ID unpublished. A separate test verifies that an event-ledger exception after commit does not make the primary save appear to fail.

## Pause and resume limitations

- `pause()` changes local lifecycle status to `PAUSED` before checkpoint persistence.
- If primary checkpoint persistence fails, local status may remain `PAUSED` without a matching new checkpoint.
- If the lifecycle checkpoint commits but the compatibility store fails, the lifecycle and compatibility stores can diverge.
- `pause()` does not suspend an active model/tool operation.
- `resume()` changes `PAUSED` to `RUNNING`; it does not restart the ReAct loop.

These methods must not be described as durable suspension and continuation until the lifecycle-control implementation closes these gaps.

## Migration gates

1. Define one authoritative checkpoint commit boundary for context, lifecycle metadata, cache/resource references and integrity metadata.
2. Make compatibility-store migration/read fallback explicit rather than relying on uncoordinated dual writes.
3. Define cooperative pause at a safe execution boundary.
4. Resume the ReAct loop from a validated checkpoint, including tool idempotency and pending approval semantics.
5. Prove full restart recovery with PostgreSQL, including fresh-process lifecycle hydration, tool/approval idempotency and explicit loop continuation; the value-store persistence test alone is not sufficient.
