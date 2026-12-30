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

