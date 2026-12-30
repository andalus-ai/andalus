# Provider and model identity for durable recovery

**Status:** source audit and implementation boundary; no resume capability is enabled  
**Date:** 2026-12-30  
**Scope:** Framework provider contracts, model catalog/deployment metadata, and Runtime continuation restoration

## Executive finding

Andalus already has a durable value-object slot for the selected provider/model configuration:

- `AgentContinuationSnapshot.ProviderModelReference` stores `providerId`, `modelId`, `configurationRevision`, and a SHA-256 `configurationSha256`.
- Its constructor validates non-blank identity/revision values and a lowercase SHA-256 digest.
- The continuation snapshot is Runtime-owned and explicitly contains identifiers/revisions rather than live provider instances or credentials.

However, current execution composition does not yet produce or resolve that reference authoritatively. The existing Framework model catalog and deployment registry are not substitutes for an immutable provider-configuration revision store.

**Decision:** do not add a `revision()` method to the public `Provider` interface, do not infer configuration identity from a provider ID/model ID, and do not treat model metadata provenance as provider configuration identity. Keep resume fail-closed until the Runtime can resolve the exact immutable provider deployment configuration represented by the snapshot.

## Verified source responsibilities and gaps

### 1. `Provider` is an invocation contract, not a deployment identity

`framework/andalus-provider/.../Provider.java` exposes a logical `id()`, invocation methods, cancellation behavior, and supported modalities. It does not expose an immutable deployment/configuration revision or digest.

This is appropriate for a portable provider invocation abstraction. Adding a revision method to every provider implementation would conflate a provider adapter with the host-owned configuration/deployment instance. Multiple configured deployments may share the same provider implementation and logical provider ID.

### 2. `ProviderInvocationContext` is invocation-scoped telemetry identity

`ProviderInvocationContext` carries provider ID, optional model ID/revision, optional execution ID, invocation ID, and start time. Its own documentation says model revision remains unknown when the router/provider cannot supply it.

It does not identify the provider deployment configuration. It must not be expanded by guessing a configuration digest at invocation time. If later extended, preserve its invocation-scoped meaning and compatibility constructors.

### 3. Model metadata catalog is not an invocation resolver

The Framework `ModelDescriptor` describes provider/model metadata. Its optional `revision` is model metadata; it is not defined as a provider deployment configuration revision.

The Runtime `ModelCatalogManager` atomically publishes immutable model metadata snapshots from `ModelDescriptorSource` implementations. Its documentation explicitly separates metadata discovery from whether a model is currently invocable. The candidate projection preserves provider/model identity and provenance, but does not prove that a provider is registered, healthy, authorized, or invocable.

Therefore:
- model catalog generation is not a provider configuration revision;
- descriptor provenance is not a provider configuration digest;
- a model revision must not be silently reused as a provider configuration revision.

### 4. Model deployment registry is not durable recovery authority

Framework `ModelDeployment` currently contains a live `Provider` instance, runtime configuration map, endpoint, status and registration timestamp. `DefaultModelDeploymentRegistry` is an in-memory mutable registry indexed by model ID.

This is useful for current-process deployment discovery, but it does not provide:
- immutable configuration revisions or canonical configuration digests;
- durable, tenant-scoped revision lookup;
- exact historical revision retention;
- a credential-safe reconstruction contract;
- proof that a selected deployment still matches the checkpoint after restart.

Do not serialize `ModelDeployment`, provider instances, endpoint credentials, or raw runtime configuration into checkpoints.

### 5. Inference plans are live execution decisions

The Framework `InferencePlan` contains a live `Provider selectedProvider`, a selected model string, and live provider references in fallback targets. It is suitable as an in-process routing result, not as a durable continuation payload.

The Runtime must capture a separate immutable deployment coordinate at the dispatch boundary, after the selected provider/model binding has been resolved and validated. A continuation must not serialize an `InferencePlan` or provider object graph.

### 6. Current continuation writer deliberately does not claim readiness

The Runtime pause path writes a conversation snapshot and typed ReAct cursor, but sets `continuationRestorationAvailable=false`. It does not write a complete `AgentContinuationSnapshot` with an authoritative provider/model configuration coordinate.

The resume preflight validates a PAUSED checkpoint, explicit readiness marker, versioned snapshot, tenant/principal/agent identity, and matching typed cursor. Even a structurally valid snapshot is not sufficient until Runtime can resolve and verify all referenced dependencies.

## Ownership decision

### Framework owns

- Portable `Provider` invocation and cancellation contracts.
- Portable model metadata descriptors and discovery-source contracts.
- In-process inference planning contracts.
- No durable provider deployment configuration store and no host-specific reconstruction authority.

### Runtime owns

- Tenant-aware provider deployment registration and immutable configuration revision storage.
- Canonical, deterministic configuration digest calculation over a documented allow-listed, credential-free representation.
- Exact provider/model deployment resolution from a continuation reference.
- Current health, availability, tenant authorization and policy checks at resume time.
- Safe creation of the live provider binding after exact resolution.
- Fail-closed behavior when a revision is missing, revoked, expired, incompatible, or has a digest mismatch.

A product or plugin may contribute provider adapters and configuration, but it must use the Runtime registration/resolution boundary. It must not bypass tenant isolation or persist secrets in continuation data.

## Required implementation contract

The next code tranche should introduce or reuse one Runtime-owned immutable deployment identity and resolver. Before adding types, inspect existing provider/plugin configuration persistence and registration paths to establish the authoritative source of configuration revisions.

The resolved coordinate must distinguish at least:

1. tenant / security domain;
2. provider implementation identity;
3. provider deployment identity;
4. model identity;
5. immutable provider configuration revision;
6. SHA-256 digest of canonical non-secret configuration;
7. compatibility/version coordinate for the provider adapter when needed.

The resolver must return a live invocation binding only after exact coordinate and digest verification. It must not fall back to "latest", provider ID alone, model ID alone, or a default provider.

Secrets must be rehydrated from the current secret manager under current authorization. The digest input must exclude secret material and must document how secret references/versions are represented without exposing secret values.

## Implementation sequence and acceptance criteria

1. **Inventory configuration ownership.** Trace provider CDI producers, plugin descriptors, configuration sources, secret resolution, provider registration and deployment lifecycle. Identify the authoritative tenant-scoped store and its transactional/version semantics.
2. **Define one immutable deployment coordinate.** Reuse `AgentContinuationSnapshot.ProviderModelReference` where its semantics fit; avoid a parallel revision vocabulary. Add fields/schema only if the inventory proves the existing coordinate insufficient.
3. **Capture identity at dispatch.** Ensure the selected provider/model binding is accompanied by the exact deployment coordinate before the first provider operation. Record the same coordinate for each fallback only if fallback continuation is explicitly supported.
4. **Resolve exactly on recovery.** Verify tenant, provider implementation, deployment, model, revision, digest, adapter compatibility and current authorization. Missing or changed dependencies must stop recovery without invoking a provider.
5. **Prove behavior.** Add tests for exact revision resolution, wrong tenant, unknown/revoked revision, digest mismatch, unavailable adapter, secret rehydration under current authorization, and no fallback to latest.
6. **Prove restart semantics.** Persist a PAUSED execution, restart the host, resolve the exact same provider deployment, and continue from the typed cursor without replaying completed provider/tool operations.
7. **Keep automatic resume disabled** until provider, agent, tool/skill, authorization, side-effect reconciliation and cursor restoration are all proven end-to-end.

## Explicit non-goals

- Do not add provider configuration fields to the Framework `Provider` interface just to make checkpoints possible.
- Do not make Framework depend on Runtime.
- Do not equate model catalog metadata revision with deployment configuration revision.
- Do not use the in-memory `ModelDeploymentRegistry` as durable storage.
- Do not persist provider instances, credentials, raw configuration secrets, or live inference plans.
- Do not enable resume based only on a valid-looking snapshot or readiness marker.

## Current status

| Capability | Status |
|---|---|
| Snapshot value-object coordinate for provider/model config revision + digest | Present |
| Validation of non-blank revision and SHA-256 digest | Present |
| Framework provider logical ID | Present |
| Optional model metadata revision | Present; different semantics |
| Runtime model metadata catalog | Present; metadata only |
| In-memory model deployment registry | Present; not durable or revision-addressable |
| Provider deployment immutable revision store | Not established by this audit |
| Exact tenant-scoped provider/model resolver | Not established |
| Capture of authoritative deployment coordinate during pause | Not implemented |
| Restart-safe provider restoration | Not implemented |
| Automatic continuation resume | Disabled / fail-closed |

