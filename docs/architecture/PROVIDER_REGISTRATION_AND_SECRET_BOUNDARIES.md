# Provider registration and secret-resolution boundaries

**Status:** source-backed implementation inventory; no resume capability enabled  
**Date:** 2026-12-30  
**Scope:** Framework provider adapters, plugin lifecycle, inference runtime composition, configuration, and secret access

## Executive decision

Do not implement durable provider revision lookup on top of the current global inference adapter map or plugin manifest configuration map. Neither represents a tenant-scoped, immutable deployment record.

The current source has useful components, but they solve different problems:

- plugin lifecycle owns plugin installation, initialization, activation and shutdown;
- inference runtime owns application-process dispatch to adapters by logical provider ID;
- plugin manifest carries package metadata and a configuration map;
- configuration registry loads/merges process configuration and includes a placeholder tenant-config operation;
- secret SPIs expose two different access shapes, one of which issues a governed lease.

None of these, as currently implemented, is an authoritative historical provider deployment store.

## Source-backed findings

### 1. Inference registration is application-wide and keyed by logical provider ID

`framework/andalus-harness/.../DefaultInferenceRuntime.java` stores adapters in a `ConcurrentHashMap<String, InferenceProviderAdapter>` keyed by `providerId`.

It rejects a second different adapter with the same logical ID. Resolution chooses an explicit provider ID, or requires exactly one compatible provider when no ID is supplied. This avoids nondeterministic map-order routing, which is good.

But this registry does not distinguish:
- tenant or security domain;
- deployment ID;
- immutable configuration revision;
- canonical configuration digest;
- historical deployment versions.

It is a process-local dispatch registry, not a durable multi-tenant deployment catalog. Do not overload it with tenant routing or durable revision semantics without changing its contract deliberately.

### 2. Plugin ownership is explicit, but deployment identity is not

`framework/andalus-inference-provider-bridge/.../PluginInferenceProviderResolver.java` resolves provider extensions only from exact membership in `Plugin.extensions()`. It obtains the logical provider ID from the providers' model metadata and rejects inconsistent IDs within one plugin.

`runtime/andalus-runtime-core/.../RuntimePluginInferenceLifecycleObserver.java` registers drainable adapters into the shared `DefaultInferenceRuntime` after plugin startup and unregisters/drains them before plugin shutdown.

This is a sound lifecycle ownership boundary for dynamically contributed providers. It does not attach tenant-specific deployment configuration or immutable revisions to each adapter.

The provider resolver's `OwnedProvider` record carries plugin ID, provider ID, provider instance and adapter. It is an in-memory lifecycle object, not a checkpoint-safe identity.

### 3. Plugin manifest configuration is not immutable deployment configuration

`framework/andalus-spi/.../Manifest.java` exposes `version()` and `configuration(): Map<String,Object>`. The version identifies the plugin package; the configuration map has no schema/revision/digest/tenant semantics in this contract.

`PluginContext` explicitly describes application/plugin scope and says it must not contain tenant, user or execution state. That is the correct separation: plugin initialization must not capture tenant-specific credentials into a long-lived plugin singleton.

`RuntimePluginLoader` validates the JAR path and plugin manifest, discovers one Plugin via ServiceLoader, and returns a classloader-backed handle. `RuntimePluginManager` installs/activates/uninstalls plugin instances. This is plugin package lifecycle, not provider deployment configuration versioning.

### 4. ConfigurationRegistry is not the provider deployment store

`framework/andalus-configuration/.../ConfigurationRegistry.java` is an in-memory registry of configuration resources, with file/environment loading, merge behavior and a tenant-config helper.

The tenant helper currently copies the base configuration and labels it with a tenant path; its own comment says tenant-specific overrides would be loaded in practice. The registry has no demonstrated durable transaction, immutable revision history, canonical digest, tenant authorization, or exact revision lookup semantics.

Do not use its `Version.VERSION_1_0_0` resource metadata or path index as a provider deployment revision.

### 5. Secret access has two distinct contracts

The repository currently contains:

- `framework/andalus-execution-api/.../execution/secrets/SecretProvider`: returns `Optional<String>` directly from a `SecretId` and `SandboxContext`.
- `framework/andalus-harness/.../environment/v3/secret/SecretProvider`: returns a `SecretLease` for a `SecretRef` and `SecretAccessRequest`.

The Harness contract is closer to least-privilege rehydration because the lease has an expiry and explicit close lifecycle. Its current `SecretAccessRequest` carries `ExecutionId` and purpose only; the source inspected does not establish explicit tenant/principal claims or an authorization decision contract in that request.

Do not merge these interfaces blindly: they belong to different security/execution abstractions. First inventory all consumers and implementations, then choose a single supported secret access path for provider deployment rehydration or add a narrow adapter with explicit identity propagation.

Never place secret values in continuation snapshots, provider configuration digests, logs, model metadata or plugin manifests. Resolve secret references only at execution time under fresh authorization. Lease expiry, close, cancellation and failure cleanup must be tested.

### 6. Existing plugin helper is not an authority for durable provider identity

`framework/andalus-provider/.../AndalusPluginManager.java` is a separate singleton that scans `~/.andalus/plugins`, loads `InferenceProvider` implementations with ServiceLoader, and initializes them. It does not use the Runtime plugin lifecycle manager or the source-aware ownership observer.

This is a second provider loading path. It must not become the source of truth for recoverable Runtime provider deployments. Before consolidating or deprecating it, inventory callers and preserve any supported standalone/CLI use case.

## Architecture decisions

1. **Provider adapter identity remains portable.** Logical provider implementation ID and supported model behavior stay in Framework contracts.
2. **Plugin package lifecycle remains separate.** Plugin ID/version and classloader lifecycle identify code package provenance, not a tenant deployment.
3. **Runtime owns deployment identity.** Runtime needs an immutable deployment record with tenant/security-domain scope, deployment ID, logical provider ID, model ID, provider artifact/API compatibility coordinate, configuration revision, canonical non-secret configuration digest, secret-reference coordinates, lifecycle status and creation metadata.
4. **Separate immutable revision from active selection.** A tenant-scoped active deployment pointer may change, but historical immutable revisions must remain addressable while referenced by executions/checkpoints and retention policy.
5. **Resolve exact revisions.** Recovery must request an exact deployment/revision coordinate and verify its digest and adapter compatibility. No fallback to latest, default provider, or provider ID alone.
6. **Keep secrets out of digests and snapshots.** Canonical configuration must define a stable allow-listed representation. Secret values are excluded; secret reference identity/version may be represented only if the secret manager can resolve it under current authorization.
7. **Preserve application-scoped plugin isolation.** Do not inject tenant credentials or tenant state into plugin singletons. Construct or bind tenant-specific provider deployment instances at the Runtime execution boundary.
8. **Keep process dispatch registry an implementation detail.** It may hold short-lived resolved bindings, but it must not be mistaken for durable revision authority.

## Recommended implementation sequence

### A. Inventory and compatibility

- Find all callers of `DefaultInferenceRuntime.registerProvider/findProvider/unregisterProvider`.
- Find all producers/consumers of `InferenceProvider`, `Provider`, `ModelDeploymentRegistry`, `AndalusPluginManager`, and Runtime plugin lifecycle.
- Find all implementations/callers of both secret-provider contracts.
- Identify actual configuration persistence and secret-manager implementations in deployment profiles.
- Confirm whether multiple configured deployments of one provider implementation are already required by current products.

### B. Define the Runtime-owned deployment record

Only after A, introduce one immutable Runtime-owned record and repository interface. Prefer the existing `AgentContinuationSnapshot.ProviderModelReference` as the checkpoint-facing coordinate, extending it only if deployment ID or provider artifact compatibility is genuinely missing.

The persistence interface must provide:
- tenant-scoped exact revision lookup;
- immutable revision insertion and conflict detection;
- active deployment selection separate from historical records;
- status/revocation checks;
- canonical digest verification;
- retention rules for revisions referenced by nonterminal executions.

Use an existing durable storage abstraction if one is already authoritative. Do not create a second configuration database.

### C. Bind provider and secret material at dispatch

- Resolve tenant and current principal from the trusted execution context, not request-supplied strings.
- Authorize use of the exact deployment revision.
- Resolve the provider adapter implementation and verify package/API compatibility.
- Resolve secret references through the governed lease contract (or a proven existing equivalent).
- Build an invocation-scoped binding and close secret leases on success, failure, cancellation and timeout.
- Capture the immutable provider/model coordinate in execution state before dispatch can produce side effects.

### D. Recovery and validation

- Re-resolve exact deployment revision after restart.
- Re-authorize the current principal/tenant and re-check revocation/availability.
- Verify the canonical digest and provider compatibility coordinate.
- Rehydrate secrets only after authorization.
- Fail closed without invoking the provider on any mismatch.
- Test wrong tenant, revoked revision, unknown revision, digest mismatch, incompatible adapter, secret denial/expiry, cancellation cleanup, and no fallback to latest.
- Add a restart integration test proving that the same revision is restored without replaying completed operations.

## Explicitly deferred

- No new Framework `Provider.revision()` method.
- No new tenant-aware fields on application-scoped `PluginContext`.
- No use of plugin package version as provider configuration revision.
- No use of the process-local `DefaultInferenceRuntime` map as durable storage.
- No use of `ConfigurationRegistry` as the deployment history store.
- No broad merge of the two secret SPIs until consumer inventory and compatibility are complete.
- No automatic continuation resume until provider, agent, tool/skill, authorization, side-effect reconciliation and cursor restoration all pass restart-level tests.

## Status matrix

| Concern | Current source state | Gap |
|---|---|---|
| Provider logical identity | Present | Not deployment identity |
| Plugin provider ownership | Present and explicit | No tenant deployment revision |
| In-process inference registration | Present; app-wide by provider ID | Not durable or tenant-scoped |
| Plugin package version | Present | Not provider configuration revision |
| Plugin configuration map | Present | No immutable revision/digest contract |
| Generic configuration registry | Present; in-memory | No demonstrated durable revision history |
| Secret lease SPI | Present | Request lacks explicit tenant/principal authorization context in inspected contract |
| Direct-value secret SPI | Present | Separate semantics; consumer inventory needed |
| Exact provider deployment resolver | Not established | Required |
| Recovery from exact provider revision | Not implemented | Required before resume |
| Automatic continuation resume | Fail-closed | Must remain disabled |

## 7. Persistence substrate: present dependencies, unproven ownership

The current root reactor is a single Maven build with Framework and Runtime modules. runtime/andalus-runtime-core/pom.xml declares quarkus-hibernate-orm-panache and test-scoped H2 and PostgreSQL/Testcontainers dependencies. This proves that ORM and relational test infrastructure are available to Runtime Core; it does not prove that provider deployments or execution checkpoints are persisted through one authoritative tenant-aware repository.

The current ExecutionCheckpointStore contract exposes save(checkpoint), load(executionId), load(executionId, checkpointId), history(executionId) and delete(executionId). Tenant identity is not an explicit lookup parameter in this API. Checkpoint metadata carries ownership information and AgentExecutionService.resume verifies caller ownership after loading, but inspection of this contract alone cannot establish that every backing implementation enforces tenant isolation at the storage boundary.

**Decision:** do not select Panache, a new entity model, or a new table for provider deployments based only on dependency presence. First identify every ExecutionCheckpointStore implementation and its transaction/tenant filtering behavior, then inspect the actual persistence owner(s) already used by runtime services. The provider deployment repository should reuse a proven authoritative persistence boundary only if it supports tenant-scoped immutable records, atomic insertion/activation, exact revision lookup and durable retention. If no such boundary exists, define the gap explicitly before choosing an implementation.

### Required persistence inventory before implementation

- Enumerate all ExecutionCheckpointStore and legacy CheckpointStore implementations, CDI producers, service registrations and test doubles.
- Trace the concrete transaction boundary and database schema/migrations for each durable implementation.
- Verify tenant filtering occurs inside repository queries/constraints, not only in AgentExecutionService after loading.
- Identify whether PostgreSQL is an actual supported production persistence profile or only test infrastructure; do not infer production support from test dependencies.
- Verify atomicity for immutable revision creation and active-deployment pointer changes, including concurrent updates and uniqueness constraints.
- Keep secrets external: persistence stores secret references/coordinates only, never resolved values.

| Evidence | What it establishes | What it does not establish |
|---|---|---|
| Hibernate ORM Panache dependency in Runtime Core | ORM implementation is available to this module | That provider deployments or checkpoints use Panache |
| H2 and PostgreSQL/Testcontainers test dependencies | Relational test infrastructure is declared | That PostgreSQL is a supported production profile |
| ExecutionCheckpointStore interface | Runtime lifecycle checkpoint operations and identity-keyed API | Tenant-isolated backing queries, transactionality or durability |
| Ownership metadata validation in resume | Caller/checkpoint ownership is checked before continuation | Storage-boundary tenant isolation or executable recovery |



## 8. Concrete PostgreSQL checkpoint implementation: tenant isolation and transaction boundary

The follow-up source trace found a concrete durable checkpoint implementation:

- `runtime/andalus-runtime-core/.../PostgresExecutionCheckpointValueStore.java` implements the value-store persistence contract using JDBC.
- `ExecutionCheckpointStoreProducer` composes it with `EncodedExecutionCheckpointStore` only when `andalus.execution.checkpoint-store=postgres` is selected.
- `V20261210_01__execution_checkpoints.sql` creates the append-only `andalus_execution_checkpoints` table.

This is stronger evidence than the dependency inventory: PostgreSQL-backed lifecycle checkpoint persistence exists. However, the implementation exposes a material tenant-isolation gap:

1. The table has `execution_id`, `checkpoint_id`, schema version, timestamp and JSONB payload, but no tenant column or tenant-scoped key/constraint.
2. Every read, history query and delete filters only by `execution_id`; the repository API likewise accepts no tenant coordinate.
3. The checkpoint envelope codec embeds `AgentContext.tenantId` inside the JSONB context. That is payload metadata, not a storage-boundary predicate or relational constraint.
4. The in-memory store is also keyed only by execution ID. A globally unique execution ID may reduce accidental collisions, but it is not a substitute for tenant authorization and repository-level isolation.

**Security decision:** do not treat post-load ownership checks as sufficient tenant isolation. Tenant identity must be resolved from trusted execution context and enforced by the persistence boundary for load, exact load, history and delete. Missing tenant identity must not silently become an unrestricted lookup in a multi-tenant deployment.

### Transaction ownership found in the PostgreSQL store

The PostgreSQL value store explicitly obtains a DataSource connection, requires auto-commit to be enabled, starts and commits its own transaction, and rejects a non-auto-commit connection rather than committing a host-managed transaction. Per-execution advisory transaction locks serialize append/delete operations, and the unique execution/checkpoint constraint plus JSONB equality handles identical retries.

This is a clear store-owned transaction boundary. It does **not** participate in an enclosing host/JTA transaction, so callers must not assume checkpoint persistence is atomic with unrelated state changes or external side effects. The side-effect ledger/reconciliation boundary must remain explicit.

### Correct next implementation tranche

Before adding provider deployment tables, first close the checkpoint tenant boundary without weakening compatibility:

- Add tenant-scoped repository operations and make tenant scope part of durable key/query semantics.
- Ensure tenant identity comes from the trusted runtime security context, and cross-check it against the checkpoint envelope before returning a decoded checkpoint.
- Define a deliberate migration/backfill policy for existing rows; do not assign legacy rows to an arbitrary tenant or silently expose them through tenantless APIs.
- Preserve an explicitly documented single-tenant/system mode only if its authorization semantics are unambiguous; multi-tenant mode must fail closed on missing tenant.
- Add PostgreSQL integration tests for same execution ID under different tenants, wrong-tenant load/history/delete, missing tenant, restart persistence, duplicate replay and concurrent append/delete.
- Keep store-owned transaction semantics documented and test that the implementation never commits a caller-owned transaction.

Do not make the existing tenantless methods silently resolve a tenant from untrusted checkpoint JSON. The caller's trusted tenant scope is authoritative; the stored envelope is a consistency check, not an authorization source.

| Concern | Concrete evidence | Assessment |
|---|---|---|
| Durable PostgreSQL checkpoint storage | JDBC value store + migration + opt-in CDI producer | Implemented |
| Append ordering and duplicate handling | Identity order, advisory transaction lock, unique key, JSONB replay check | Implemented within one execution-ID namespace |
| Tenant-scoped database key/query | No tenant column; SQL predicates use execution ID only | Missing |
| Tenant in serialized payload | AgentContext codec stores tenantId in JSONB | Useful consistency metadata; not isolation |
| Transaction ownership | Store owns JDBC transaction and rejects non-auto-commit connections | Explicit; not part of an enclosing host transaction |
| Provider deployment revision store | No implementation found in this trace | Not implemented |
| Safe automatic resume | Exact dependency restoration remains incomplete | Fail-closed |


## 9. Checkpoint tenant propagation: caller inventory and concrete integration gap

The Runtime call-path trace confirms that tenant scope is available at the execution-service boundary but is dropped before checkpoint persistence:

- `AgentExecutionService.create(..., AgentCallerContext caller)` receives the caller snapshot and passes `trustedCaller.tenantId()` into `DefaultAgentExecution`.
- The same factory builds `AgentContext` without setting `tenantId`.
- `DefaultAgentExecution` constructs `DefaultExecutionStateStore(checkpointStore, eventLedger, executionCheckpointStore)` without a tenant coordinate.
- The constructor immediately calls `executionCheckpointStore.load(id)` to restore prior lifecycle state. That is a tenantless storage read.
- `DefaultExecutionStateStore.checkpoint(...)` and `pauseAndCheckpoint(...)` call `executionCheckpointStore.load(id)` to recover attempt identity and call `save(checkpoint)`; neither operation supplies tenant scope.
- `AgentExecutionService.resume(executionId, AgentCallerContext caller)` currently calls `lifecycleStore.load(executionId)` before `verifyResumeIdentity(..., trustedCaller)`. Therefore ownership validation occurs after the tenantless repository read.
- `ExecutionCheckpointStore`, `ExecutionCheckpointValueStore`, `EncodedExecutionCheckpointStore`, and `PostgresExecutionCheckpointValueStore` all expose tenantless read/history/delete methods.

This is an end-to-end propagation defect, not merely a missing SQL column. Adding a tenant column without threading trusted tenant identity through these call paths would either make existing writes ambiguous or encourage deriving authority from the untrusted stored JSON payload.

### Implementation contract for the next code tranche

The minimum coherent change must update the entire path together:

1. Preserve the trusted `AgentCallerContext.tenantId()` as a first-class immutable execution scope. Do not infer it from request parameters once the transport boundary has established the trusted caller.
2. Add tenant-scoped methods to both lifecycle and value-store contracts, including save, latest load, exact load, history and delete. A tenantless API must not remain an unrestricted fallback in multi-tenant mode.
3. Pass the scope through `DefaultAgentExecution` into `DefaultExecutionStateStore`; use it for constructor restoration and all checkpoint/attempt-identity reads and writes.
4. Make `AgentExecutionService.resume` query by the trusted caller tenant before decoding/returning the checkpoint, then cross-check stored ownership metadata.
5. Add `tenant_id` to the PostgreSQL table and all uniqueness/index/query/lock keys. Keep tenant and execution identity in the relational key; payload tenant metadata is only a consistency check.
6. Update the in-memory store to use the same composite scope so tests do not mask production isolation gaps.
7. Keep any legacy tenantless API behind an explicit single-tenant compatibility mode; do not silently map it to a wildcard tenant.
8. Add migration handling for existing rows. Because old rows do not have a trusted relational tenant value, migration must not guess from JSON and expose them to tenant queries. Quarantine/backfill through an operator-controlled, audited process or keep them inaccessible until ownership is established.

### Tests required for this integration

- Tenant A cannot load latest, exact checkpoint, history, or delete Tenant B's rows, even when both use the same execution ID.
- A missing tenant is rejected in multi-tenant mode before any SQL is executed.
- Checkpoint payload tenant mismatch is rejected after tenant-scoped row selection.
- The state-store constructor restores only the current tenant's execution.
- Resume performs tenant-scoped lookup before ownership verification.
- In-memory and PostgreSQL implementations have equivalent scope semantics.
- Existing tenantless rows are not assigned based on JSON payload during automatic migration.
- Same-tenant append ordering, duplicate replay, concurrency and restart persistence remain intact.

**No runtime code was changed in this documentation tranche.** The API and caller path must be migrated as one additive, compile-verified change; changing only the PostgreSQL SQL would leave writes, in-memory tests and resume behavior inconsistent.


## 10. Secret SPI repository inventory boundary (2027-01-01)

A follow-up inventory inspected the current recursive Git tree and the exact portable secret contract sources on `main`.

### Confirmed declarations

The tree contains these secret-specific contract files:

- `framework/andalus-execution-api/src/main/java/tech/kayys/andalus/execution/secrets/SecretProvider.java`
- `framework/andalus-execution-api/src/main/java/tech/kayys/andalus/execution/secrets/SecretPolicy.java`
- `framework/andalus-execution-api/src/main/java/tech/kayys/andalus/execution/secrets/SecretId.java`
- `framework/andalus-execution-api/src/main/java/tech/kayys/andalus/execution/secrets/SecretReference.java`
- `framework/andalus-harness/src/main/java/tech/kayys/andalus/harness/environment/v3/secret/SecretProvider.java`
- `framework/andalus-harness/src/main/java/tech/kayys/andalus/harness/environment/v3/secret/SecretLease.java`
- `framework/andalus-harness/src/main/java/tech/kayys/andalus/harness/environment/v3/secret/SecretAccessRequest.java`
- `framework/andalus-harness/src/main/java/tech/kayys/andalus/harness/environment/v3/secret/SecretRef.java`

The Execution API declaration returns `Optional<String>` from `SecretId` and `SandboxContext`. The Harness declaration returns `SecretLease`; its access request currently has only execution ID and purpose, its reference has name and scope, and its lease reveals a `String` with expiry and close operations.

### What this inventory does and does not prove

- No concrete class with a secret-specific implementation name (for example, `DefaultSecretProvider`) appears in the recursive tree path inventory.
- This is **not proof that no implementation or consumer exists**: implementations may use unrelated class names, and GitHub's code-search endpoint returned `incomplete_results=true` with zero matches for the secret symbols. That response is not a reliable negative search.
- The inspected Framework contract files establish API shape only. They do not establish runtime injection, a production secret manager, a tenant/principal authorization implementation, or provider lifecycle ownership.
- The earlier bounded trace of `AgentExecutionService` / `DefaultAgentExecution` remains the only verified primary ReAct wiring trace; it does not establish coverage of every other module, plugin, CLI or deployment profile.

### Decision and next gate

Do not add a Runtime adapter or claim that either SPI has no consumers based on path names or incomplete code search. Before implementation, obtain a complete semantic reference inventory (imports, constructor injection, CDI producers, service-loader registrations and method calls) across all Java source sets and deployment profiles. For each concrete implementation/consumer, record its module, lifecycle scope, tenant/principal source, persistence authority, authorization enforcement and lease-close owner.

If that inventory cannot be completed through the available repository interface, treat implementation coverage as **unverified**, not absent. The provider-binding feature remains disabled and continuation remains fail-closed. This is an evidence gate, not a request to create a third secret SPI.
