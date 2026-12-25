# ADR-0004: Runtime Adapter Boundary for Execution Checkpoints

- **Status:** Proposed
- **Date:** 2026-11-30
- **Decision owners:** Andalus Framework and Runtime maintainers
- **Related:** [ADR-0002](ADR-0002-checkpoint-contract-ownership.md), [AgentContext checkpoint codec design](AGENT_CONTEXT_CHECKPOINT_CODEC_DESIGN.md), [Execution recovery consumer map](EXECUTION-RECOVERY-CONSUMER-MAP.md)

## Context

The Framework execution API now defines an immutable checkpoint envelope and a persistence port:

- `ExecutionCheckpoint`: checkpoint ID, execution ID, `AttemptId`, monotonically increasing sequence, opaque payload bytes, manifest, timestamp and metadata.
- `CheckpointManifest` and `CheckpointIntegrity`: payload SHA-256 integrity and state/artifact/resource descriptors.
- `CheckpointStore`: atomic append, point lookup, latest-by-execution and ordered history.

Runtime currently has a separate lifecycle model:

- `tech.kayys.andalus.execution.ExecutionCheckpoint`: Runtime checkpoint ID, execution ID, status, phase, integer attempt, iteration, live `AgentContext`, timestamp and metadata.
- `ExecutionCheckpointEnvelopeCodec`: schema-v1 encoding of the Runtime lifecycle envelope and context.
- `EncodedExecutionCheckpointStore`: adapts the Runtime model to `ExecutionCheckpointValueStore`.
- A separate Framework Runtime-SPI `CheckpointStore` continues to store semantic `AgentContext` snapshots.

The models overlap in purpose but are not isomorphic. Runtime does not currently expose the Framework `AttemptId`, accepted per-execution sequence, integrity manifest, or opaque canonical payload as fields on its lifecycle checkpoint. The Framework record does not define Runtime-specific status/phase/iteration semantics. The two Runtime writes are sequential and not one transaction.

## Decision proposed

1. **Keep ownership separate.** Framework owns the portable immutable checkpoint contract, integrity model and atomic persistence semantics. Runtime owns lifecycle policy, status/phase transitions, attempt orchestration, context serialization and deployment-specific persistence.
2. **Do not add a direct structural adapter yet.** Do not derive `AttemptId` from the integer attempt, invent a sequence from timestamps/history length, or discard manifest data. Such an adapter would create false guarantees.
3. **Use the existing Runtime codec as the payload source.** The schema-v1 `ExecutionCheckpointEnvelopeCodec` remains the compatibility source for existing Runtime checkpoint records. The canonical Framework payload should contain a versioned Runtime checkpoint DTO encoded by an explicit deterministic codec; it must not use Java serialization or unrestricted Jackson polymorphic typing.
4. **Make identity and ordering explicit.** Before adapter implementation, Runtime must define stable attempt identity across retries/restarts and allocate a monotonically increasing sequence under the same atomic persistence boundary as checkpoint insertion. Checkpoint IDs must be idempotency keys.
5. **Preserve integrity and manifest semantics.** Compute the manifest checksum over the exact stored payload bytes. Populate state keys, artifact IDs and external resource references only from authoritative inventories; never infer or fabricate them. Verify integrity before decoding.
6. **Define the migration authority.** During migration, legacy schema-v1 records remain readable. A cutover must designate one authoritative write path; do not indefinitely dual-write two stores with no transaction or reconciliation protocol.
7. **Keep compatibility fallback read-only after cutover.** Once canonical writes and restart recovery are proven, legacy Runtime-SPI AgentContext snapshots may be read as a migration fallback. Removal requires consumer mapping, retention/rollback policy and a compatibility window.
8. **Test implementations against the Framework contract.** The Framework contract suite must cover atomic visibility, concurrent sequence allocation, duplicate IDs, stale sequences, immutable history, payload defensive copying and corruption rejection. Runtime adds codec and restart-recovery conformance tests.

## Required Runtime adapter contract

A Runtime adapter is acceptable only when all of these are defined and tested:

| Concern | Required invariant |
|---|---|
| Execution identity | Stable, tenant-scoped execution identity preserved end-to-end |
| Attempt identity | Stable `AttemptId` survives process restart and distinguishes retries |
| Sequence | Strictly increasing per execution; allocation and append are atomic |
| Checkpoint identity | Repeated write of the same ID is idempotently recognized; conflicting reuse is rejected |
| Payload | Deterministic, versioned bytes; unknown tags fail closed |
| Integrity | Verify SHA-256 before decoding; corruption is never silently repaired |
| Manifest | State/artifact/resource references are complete or explicitly marked unavailable |
| Latest/history | Latest means greatest accepted sequence, not greatest timestamp or list insertion race |
| Delete/retention | Explicit scope, tombstone/retention behavior and concurrent reader semantics |
| Recovery | Restore status, phase, attempt, iteration, context, tenant/security identity and pending-work semantics |
| Legacy migration | Schema-v1 read path, rollback strategy and observability for fallback usage |

## Migration sequence

1. Complete the source/consumer inventory and record actual write/read paths.
2. Specify a deterministic Runtime checkpoint payload DTO and supported value tags.
3. Add stable attempt identity and sequence allocation at the Runtime lifecycle boundary.
4. Implement a Runtime persistence adapter over Framework `CheckpointStore` using the existing Runtime codec; keep the adapter in the Runtime repository.
5. Add contract/concurrency/fault-injection tests and restart tests against a durable adapter.
6. Introduce canonical writes behind an explicit migration setting; retain legacy reads and measure fallback usage.
7. After a rollback window and consumer review, stop legacy writes and deprecate the Runtime-SPI AgentContext store path.

## Explicit non-goals

- Moving Quarkus, CDI, JDBC or storage-provider code into Framework.
- Making Framework depend on Runtime.
- Treating the in-memory Framework adapter as crash-durable.
- Merging engine snapshots, generic state checkpoints and execution checkpoints.
- Claiming durable pause/resume until the active execution loop can safely suspend and continue from a validated checkpoint.

## Acceptance gate

No production adapter is approved until the invariants above have executable tests and a real durable adapter demonstrates recovery after process restart. Documentation and an in-memory round trip alone do not satisfy this gate.


## R1 reconciliation: Framework contract is sufficient for the envelope, not for agent-specific recovery (2026-12-17)

The existing Framework API is sufficient to represent and persist a versioned opaque Runtime checkpoint payload with attempt identity, sequence, integrity manifest and atomic append semantics. R1 therefore rejects adding another generic checkpoint envelope/store or a second recovery SPI.

The following distinctions are normative for the Runtime adapter:

- `ExecutionCheckpoint` is the portable record and `CheckpointStore` is the persistence port. Runtime's DTO/codec maps its lifecycle, phase, context, exact definition/provider/tool revision references, ReAct cursor and invocation ledger references into the payload.
- `CheckpointRestorer` is a generic adapter seam whose request also requires `ExecutionDurableState` and a target worker ID. It is not a complete agent-execution recovery API and must not be invoked with fabricated mobility state.
- `ExecutionDurableState`/`ExecutionCursor` are not a substitute for ReAct conversation and tool-call continuation state.
- `ResourceLease` is scoped to a physical resource ID and is not an execution-worker lease/fencing generation.
- `ModelDeploymentRegistry` and `ToolResolver` resolve current runtime objects. They do not guarantee historical immutable revisions; persist stable IDs/revisions/schema digests from host-owned authoritative sources, never provider instances or credentials.
- Runtime must revalidate current authorization and resolve current secrets at recovery time.

The adapter must not infer attempt identity from an integer, derive sequence from timestamps/history length, or claim exactly-once tool execution without tool-level idempotency or reconciliation. Existing schema-v1 Runtime payloads remain a compatibility reader concern; canonical writes require a versioned DTO, stable AttemptId and atomic sequence allocation.

The source map is recorded in `EXECUTION-RECOVERY-CONSUMER-MAP.md` section 12. This ADR remains proposed until Runtime provides the required adapter, conformance, restart and failure-injection evidence.
