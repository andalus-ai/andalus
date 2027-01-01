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


## M1.19 authoritative provider configuration ownership audit (2026-12-30)

A source-level audit traced the existing CDI composition, plugin ownership/lifecycle, inference dispatch registry, model metadata sources, general configuration registry, and secret-access contracts. The inspected implementation does not establish an authoritative tenant-scoped provider deployment revision store.

### Existing owners and what they actually own

| Existing component | Verified responsibility | Why it is not the recovery authority |
|---|---|---|
| `AndalusInferenceRuntimeProducer` | Application-scoped CDI composition of `InferenceProvider` adapters; derives one logical provider ID from advertised model metadata and excludes provider instances owned by registered plugins. | Builds a process-local runtime from live CDI instances. It does not bind a provider to a tenant deployment, immutable configuration revision, or canonical digest. |
| `DefaultInferenceRuntime` | Registers adapters in a concurrent map keyed by logical `providerId`; resolves the adapter for a planned request and applies provider health policy. | The key is a routing identity, not a deployment identity. Registration has no tenant, revision history, durable lookup, or exact historical resolution. |
| `PluginInferenceProviderResolver` and `RuntimePluginManager` | Resolve provider extensions explicitly declared by a plugin and manage plugin installation/activation/uninstallation and classloader-backed handles. | `OwnedProvider` contains live provider/adapter instances. Plugin ID/version and classloader lifecycle identify plugin package provenance, not a tenant's provider configuration revision. |
| `Manifest` / plugin configuration | Declares plugin package metadata and plugin-level configuration. | Plugin version identifies package version; the configuration map has no demonstrated tenant-scoped immutable revision, canonical digest, or secret-resolution contract. Plugin context is application/plugin scoped, not tenant execution state. |
| `ModelDescriptorSource` / Runtime `ModelCatalogManager` | Publishes complete immutable model metadata batches and atomic catalog snapshots with source provenance and last-known-good behavior. | Model metadata discovery is deliberately separate from invocability. A model descriptor revision, source ID, catalog generation, or provenance value is not provider deployment configuration identity. |
| `ModelDeploymentRegistry` / `DefaultModelDeploymentRegistry` | Keeps current-process model deployments, live provider instances, runtime configuration maps, endpoint/status and registration time. | The default implementation is in-memory and mutable; it has no immutable revision history, durable tenant lookup, digest verification, or restart-safe reconstruction. |
| `ConfigurationRegistry` | Loads and merges file/environment configuration and keeps configuration resources in process memory. | The inspected tenant helper copies base values; the source explicitly leaves tenant override loading as future work. It uses the shared `Version.VERSION_1_0_0` value and provides no immutable history, transactional persistence, canonical digest, or provider deployment resolution. |
| Secret access contracts | The execution API exposes `resolveSecret(SecretId, SandboxContext)`; Harness exposes expiring `SecretLease` acquisition using `SecretRef` and `SecretAccessRequest`. | The inspected Harness request carries execution ID and purpose, but does not itself establish tenant/principal authorization claims. The two contracts have different semantics and must not be merged or treated as proof of provider deployment ownership. |

### Verified composition and identity boundaries

- The CDI producer is an application-scoped composition root. It discovers provider implementations and uses advertised model metadata to determine the logical provider ID; it does not create a durable deployment record.
- Plugin-owned providers are excluded from global CDI composition by exact instance identity. The plugin resolver separately maps declared plugin extensions to provider adapters. This is a lifecycle ownership boundary, not a configuration revision boundary.
- `DefaultInferenceRuntime` indexes adapters by logical provider ID. Its exact-instance unregister overload protects lifecycle replacement, but does not add tenant/deployment scoping.
- `AndalusInferenceProviderAdapter` forwards plan model ID and logical provider ID to the underlying provider. The bridge does not receive or validate a deployment revision/digest.
- `ModelCatalogManager` owns immutable model metadata snapshots, not provider deployment state. Its source contract explicitly separates discovery from whether a provider/model is invocable.
- The Harness secret lease is a better lifecycle primitive than returning a raw secret string, but the current request contract needs an authorization-context review before it can safely support provider rehydration. Secret values must never enter revision digests or checkpoints.

### Decision

No inspected existing component can currently serve as the authoritative provider deployment revision owner. Do not adapt the in-memory model deployment registry, global CDI producer, plugin manifest version, model catalog generation, or generic ConfigurationRegistry into that role.

The intended ownership remains Runtime (or a host-owned deployment control plane with an explicit Runtime adapter): tenant-scoped immutable deployment records, revision retention, canonical non-secret configuration digests, secret-reference coordinates, exact historical resolution, and current authorization checks. Framework provider interfaces remain portable invocation contracts.

Before introducing a Runtime repository or resolver, complete the remaining implementation inventory: identify all provider configuration producers and persistence implementations across deployment profiles; locate concrete implementations and consumers of both secret-provider contracts; verify transaction and retention semantics; and establish how tenant/principal authorization reaches secret leases. If those sources still provide no durable immutable revision, the Runtime must own the new persistence boundary rather than pretending an existing in-memory registry is authoritative.

### Recovery gate

- Provider implementation ID and model ID remain selectors only.
- Plugin package version, model metadata revision, model catalog generation, deployment registration timestamp, and generic configuration resource version are not substitutes for provider configuration revision.
- A provider configuration digest must be calculated from a deterministic, explicitly allow-listed, credential-free representation. Secret values are excluded; secret reference/version coordinates may be included only when their semantics and authorization are defined.
- Exact revision resolution must verify tenant/security domain, provider implementation, deployment ID, model, revision, digest, adapter compatibility, and fresh authorization before constructing a live provider binding.
- No fallback to latest, default provider, or a matching provider ID is permitted.
- Automatic continuation resume remains disabled / fail-closed.



### Additional configuration-source security finding

The repository's tracked `config/providers/cerebras.yaml` contains a credential-shaped value under the provider API-key property. This audit does not reproduce or validate that value. Treat it as exposed until the provider owner confirms otherwise: revoke/rotate it if active, replace the tracked value with a secret reference or non-secret example, and separately assess Git-history remediation. Do not use the file as a canonical digest input until the credential has been removed and a credential-free configuration schema is defined.


## M1.20 concrete provider credential and configuration path audit (2026-12-31)

This follow-up inspected the concrete provider adapter sources, CDI configuration mappings, service registrations, provider YAML files, and both secret SPI packages. Provider configuration is currently assembled inside provider adapters from multiple independent sources; the inspected code does not route these reads through either secret-provider SPI.

### Concrete credential paths found

| Provider adapter | Current configuration/credential path | Recovery and security consequence |
|---|---|---|
| Anthropic | CDI injects `AnthropicConfig` (`@ConfigMapping`); `getApiKey(CompletionRequest)` checks request metadata, mapped config, system property, then `ANTHROPIC_API_KEY`. | Secret selection is adapter-local and accepts generic request metadata. No observed secret lease or immutable deployment revision. |
| Cerebras | `getApiKey(CompletionRequest)` checks request metadata, reads `./config/providers/cerebras.yaml` directly with a regex, then system property and `CEREBRAS_API_KEY`. | Bypasses the configuration registry and secret SPIs; reads a tracked configuration file containing a credential-shaped value. |
| Gemini | `getApiKey(CompletionRequest)` checks request metadata, reads `./config/providers/gemini.yaml` directly with a regex, then `GEMINI_API_KEY` / `GOOGLE_API_KEY`. | Bypasses the configuration registry and secret SPIs; source precedence is embedded in the adapter. |
| Mistral | `getApiKey(CompletionRequest)` checks request metadata, reads `./config/providers/mistral.yaml` directly with a regex, then system property and `MISTRAL_API_KEY`. | Bypasses the configuration registry and secret SPIs; source precedence is embedded in the adapter. |
| OpenAI | `OpenAiCloudProvider.ensureInitialized` checks `OPENAI_API_KEY`, system property, request metadata, then a provider YAML file; stores the resulting raw value in an adapter-local map and `OpenAiConfig`. | Raw key is retained in mutable provider state; request metadata is accepted as a credential source; no observed secret lease or revision identity. |
| Aqli local provider | Aqli provider adapter selects local gRPC/CLI runtime endpoints from environment/defaults; no cloud API key is needed by the inspected local transport. | Endpoint/runtime selection is configuration, but is not a cloud-provider secret or immutable deployment revision. |

The provider implementations are registered through Java `ServiceLoader` descriptors and/or CDI application-scoped beans. The inspected service descriptors identify implementation classes only; they do not declare immutable tenant deployment records or secret references.

### Secret SPI implementation and consumer inventory

- The repository tree contains two distinct `SecretProvider` interfaces: execution API `resolveSecret(SecretId, SandboxContext)` and Harness `acquire(SecretRef, SecretAccessRequest)`.
- No concrete implementation class or adapter for either interface was found in the tracked repository tree during this audit. This is a bounded source-tree finding, not a claim about external host applications or runtime-injected implementations.
- The inspected provider adapters do not inject either interface. They read credentials from generic request metadata, MicroProfile/SmallRye config mappings, system properties, environment variables, or local YAML files.
- Harness `SecretAccessRequest` contains only execution ID and purpose; `SecretRef` contains name and scope. The API does not itself carry tenant ID, principal/subject, authorization decision, or secret version. An implementation could consult external execution state, but that contract is not explicit or enforceable from the request alone.
- Execution API `SandboxContext` does contain tenant and execution identifiers, but its `SecretProvider` returns a raw `Optional<String>` without lease expiry, close, or version semantics. It is not currently wired to the inspected provider adapters.
- No concrete provider configuration persistence or tenant-scoped provider revision repository was found in the inspected source tree. Provider configuration classes are CDI mappings or adapter-local state; `config/providers/*.yaml` are filesystem inputs.

### Decisions and required boundary

1. Do not add another generic secret SPI. The existing APIs represent different security/lifecycle contracts and neither is wired into the provider adapters.
2. Provider invocation must receive a resolved, tenant-authorized provider binding from the Runtime/host boundary. The binding should carry immutable deployment revision/digest and a short-lived secret lease/reference, not a raw API key inside generic `CompletionRequest.metadata`.
3. Remove credentials from generic request metadata as a provider configuration mechanism. Treat request metadata as invocation data, not trusted secret configuration. Do not silently change provider behavior in this documentation-only audit.
4. Provider config precedence must be explicit and owned by the host configuration boundary; provider adapters should not independently read arbitrary local paths or resolve tenant secrets from global environment/system properties.
5. Runtime/host resolution must authorize tenant, principal, provider deployment and secret reference together, then issue a bounded lease. Lease expiry/close/cancellation must be tested. Secret bytes never enter checkpoint or canonical digest.
6. Canonical provider deployment digests must use a versioned allow-list of non-secret normalized fields (endpoint, adapter/package identity, protocol and safe provider options). Secret references/version coordinates are separate metadata unless the secret system provides stable non-secret version identity.
7. The exposed credential-shaped value in `config/providers/cerebras.yaml` remains a separate incident-remediation item: rotate/revoke if active, replace the value with a non-secret reference/example, and assess Git history.

### Explicit non-goals

- No changes to the portable Framework `Provider` SPI.
- No implementation of a new provider repository, secret store, or registry in this audit.
- No automatic fallback to environment/global credentials when an exact tenant deployment revision cannot be resolved.
- No continuation restoration enablement; recovery remains fail-closed.


## M1.21 Runtime provider-binding insertion-point audit (2026-12-31)

The concrete execution paths were traced to identify where a tenant-authorized immutable provider deployment can be selected without changing the portable provider invocation SPI or creating a parallel provider registry.

### Path A — agent execution / ReAct provider SPI

1. The transport supplies a trusted `AgentCallerContext` to `AgentExecutionService.create(..., caller)`.
2. `AgentExecutionService` validates the optional host agent revision, creates an `AgentToolExecutionContext` carrying tenant, principal type/ID, roles, permissions and execution budget, and separately collects all CDI `Provider` beans into a process-wide list.
3. `DefaultAgentExecution.runAgentLoop` calls `ModelRouter.plan(..., providers)`, then takes `InferencePlan.selectedProvider()` as a live provider object.
4. `DefaultAgentExecution` constructs the ReAct agent with that selected provider and the chosen model/execution identifiers.
5. The active `ReActAgent.executeLoop` creates `ProviderInvocationContext` with provider ID, model ID, execution ID, a random per-call invocation ID and start time. It does not carry tenant, principal, provider deployment ID, configuration revision, digest, or secret reference.
6. The provider's context-aware `streamChatCancellable` overload is backward-compatible and delegates to the legacy method by default. Provider implementations may ignore the context.

**Consequence:** routing is performed against a global list of live CDI provider instances. The trusted tenant/principal context exists in Runtime but is not part of provider selection or provider configuration resolution. The invocation context records the provider/model selector, not the concrete tenant deployment that supplied the credentials and endpoint.

### Path B — Harness inference runtime / provider bridge

1. `InferenceRequest` contains an `InferencePlan`, input and generic attributes.
2. `DefaultInferenceRuntime` selects an application-registered `InferenceProviderAdapter` by logical provider ID and model support.
3. `AndalusInferenceProviderAdapter` maps the request into a legacy `CompletionRequest` and calls `InferenceProvider.generateAsync`.
4. The bridge deliberately forwards only `andalus.*` keys from plan metadata and constraint attributes; it does not forward arbitrary `InferenceRequest.attributes` into provider metadata.
5. The Quarkus producer composes CDI provider adapters globally and indexes them by provider ID. Plugin-owned instances are excluded from the global set and registered through the plugin resolver.

**Consequence:** this is a separate provider execution pipeline with its own process-wide adapter registry. It has no tenant-aware deployment resolver or exact revision binding. The bridge's metadata allow-list is a useful boundary and should be preserved; do not broaden it to forward arbitrary attributes or credentials.

### Safe insertion point and ownership decision

For the primary ReAct execution path, the earliest trusted insertion point is in Runtime after `ModelRouter.plan(...)` has selected the logical provider and before `DefaultAgentExecution` constructs/starts the ReAct agent. At that point Runtime has both:

- the trusted `AgentCallerContext` / `AgentToolExecutionContext` identity and authorization snapshot; and
- the selected provider implementation identity plus selected model selector.

The binding must be resolved against a tenant-scoped deployment authority and then attached to this one execution's provider adapter/binding. It must not be written into shared application-scoped provider instances, CDI global maps, request metadata, or thread-local state.

The Framework `Provider` contract and `ProviderInvocationContext` should remain portable invocation abstractions. Do not put secret leases, tenant authorization services, persistence repositories, or Quarkus CDI dependencies into `framework/andalus-provider`. The Runtime can own the deployment resolver and a per-execution binding wrapper/adapter, provided the selected provider can consume the resolved non-secret configuration and short-lived secret lease without process-global mutation. That consumption seam is not currently present in the legacy provider SPI and must be designed explicitly before coding.

### Required compatibility and lifecycle properties

- Existing `ModelRouter` implementations remain selectors; they do not become tenant configuration authorities.
- Preserve current CDI provider discovery and plugin ownership boundaries. Do not replace the provider registry or alter plugin lifecycle as part of this seam.
- Keep the selected provider/model IDs as selectors and bind them to a separate immutable tenant deployment identity/revision/digest.
- Resolve tenant/principal authorization and the secret reference together before dispatch. The provider binding is execution-scoped and immutable except for the bounded lease lifecycle.
- A provider binding must close/release its lease on normal completion, synchronous dispatch failure, asynchronous failure, timeout, cancellation, interruption and pause-safe-point completion. It must not outlive its authorized execution window.
- Retries/fallbacks must resolve a new exact binding for the chosen deployment; do not reuse a lease for a different provider/deployment or silently fall back to global credentials.
- Keep Path B's namespaced metadata allow-list. If tenant-aware binding is added there later, it needs an explicit trusted runtime entry point and must not be inferred from generic request attributes.
- Resume must resolve the same immutable provider deployment revision and reauthorize current access before any provider dispatch. If exact resolution fails, fail closed.

### Decision

Implement provider deployment resolution in Runtime, not in the Framework provider SPI or generic model catalog. The next implementation step is to define the smallest Runtime-owned immutable binding contract and its lifecycle/authorization tests, then adapt one provider execution path without breaking legacy providers. Do not migrate all provider plugins in one change; prove the contract with one additive adapter and retain existing compatibility overloads.

No runtime behavior is changed by this source audit. Continuation restoration remains disabled / fail-closed.


## M1.22 OpenAI Runtime provider invocation-credential seam (2026-12-31)

The first concrete provider-side consumption seam is the Runtime-owned `runtime/andalus-runtime-provider` `OpenAiProvider`, not the separate application-scoped OpenAI inference plugin. The Runtime provider has constructor-fixed endpoint, model and API-key fields and sends requests through JDK `HttpClient`; it does not currently expose a per-invocation credential input.

This change adds an additive `streamChatWithCredential(char[] ...)` entry point:

- Existing constructors and `Provider.streamChat(...)` behavior remain unchanged.
- The new entry point accepts a caller-owned, invocation-scoped character buffer and overwrites that buffer in a `finally` block on validation, request construction, transport, callback, and normal completion paths.
- The per-call credential is not assigned to the provider's instance fields or shared configuration map.
- The JDK HTTP header API requires a `String`; the temporary header value therefore cannot be explicitly zeroized. Its lifetime is bounded to the blocking stream invocation and it is not retained in provider instance state.
- The caller remains responsible for acquiring and closing the governing secret lease. The buffer cleanup method is not itself a lease implementation or authorization boundary.

Focused tests verify buffer clearing when credential validation or request URI construction fails.

### Explicit boundary / remaining work

This is a provider-side consumption primitive only. It does not resolve a tenant deployment, authorize a principal, acquire a secret lease, or connect the ReAct execution path to a binding resolver. It does not change the separate `OpenAiCloudProvider` inference plugin, whose mutable application-scoped configuration remains outside this first adapter proof.

Before wiring Runtime resolution, the next implementation must establish a trusted per-invocation lease contract and ensure the provider stream's completion/cancellation controls lease closure. Endpoint and model selection also remain constructor-fixed in this provider; an immutable deployment binding must supply those values without mutating the shared instance.

No fallback to environment credentials, request metadata, or a latest deployment is introduced by this change. Continuation restoration remains disabled / fail-closed.


## M1.23 Secret SPI suitability for provider invocation binding (2027-01-01)

A source audit of the two existing Framework secret contracts confirms that neither can be wired directly into the ReAct provider path as the complete tenant-authorized provider secret boundary.

### Harness lease contract

The Harness API provides:

- `SecretProvider.acquire(SecretRef, SecretAccessRequest)` returning `SecretLease`;
- `SecretLease.ref()`, `reveal()`, `expiresAt()`, and explicit `close()`;
- `SecretRef(name, scope)`; and
- `SecretAccessRequest(executionId, purpose)`.

This is the closer lifecycle primitive because it has expiry and explicit release. However, the request itself carries no tenant, principal/subject, provider deployment ID/revision, provider ID, or secret version. `SecretRef` carries only a name and scope. `SecretLease.reveal()` returns an immutable `String`, so it does not provide a caller-owned mutable buffer or an explicit one-shot/consumption contract. These types alone do not prove that the provider caller was freshly authorized for the exact tenant deployment.

### Execution API direct-value contract

The separate Execution API exposes `SecretProvider.resolveSecret(SecretId, SandboxContext)` returning `Optional<String>`. `SandboxContext` carries tenant ID, execution ID, agent ID and generic attributes, but no authenticated principal/subject or provider deployment coordinate. The direct return value has no lease expiry, close, revocation or bounded-lifetime contract. `SecretPolicy` can evaluate a `SecretReference` against this context, but its existence does not establish a durable provider deployment authority or a fresh authorization decision at each provider dispatch.

Do not conflate these APIs or infer that the presence of a tenant ID in `SandboxContext` completes principal-level authorization. A generic attributes map is not a trusted substitute for typed identity claims.

### Primary ReAct path check

The inspected `AgentExecutionService` currently receives a trusted `AgentCallerContext`, creates an `AgentToolExecutionContext`, discovers Framework `Provider` beans, and passes them into `DefaultAgentExecution`. The inspected service and execution constructor/wiring do not inject either secret-provider contract. The active ReAct provider call is therefore not currently governed by either secret SPI.

This is a bounded source finding for the inspected primary ReAct path, not a claim that no other module or external host has secret-provider implementations or consumers.

### Decision and next implementation gate

Do not add an adapter that simply converts `SecretLease.reveal()` into the OpenAI `char[]` method and calls that secure. Before provider wiring, Runtime needs one trusted invocation authorization/resolution boundary that binds:

- trusted tenant and principal/subject from `AgentCallerContext`;
- execution ID and selected logical provider/model;
- exact immutable provider deployment ID/revision and non-secret configuration digest;
- secret reference plus exact secret version/rotation policy; and
- an authorization decision/revocation check performed for this dispatch.

The selected secret transport must then provide a bounded lease whose lifetime is held until the provider stream has actually terminated. If the existing Harness lease remains the underlying mechanism, introduce only a narrow Runtime-owned adapter that supplies the missing trusted authorization context and does not broaden the portable Framework SPI. Do not place tenant/principal data in generic attributes or provider invocation metadata.

No runtime behavior or secret API is changed by this audit. No provider binding is enabled. Continuation restoration remains disabled / fail-closed.


## M1.24 — Anthropic invocation-scoped credential consumption

The Runtime Provider module now exposes an additive `AnthropicProvider.streamChatWithCredential(char[], ...)` path, matching the existing OpenAI per-invocation credential pattern. It builds the request with the supplied invocation credential rather than mutating the provider instance's configured credential. The caller-owned character buffer is cleared in a `finally` block, including request construction, transport and callback failures. The JDK HTTP header API still requires an immutable `String`, so temporary header material cannot be guaranteed zeroized.

The method is synchronous/blocking, and the caller remains responsible for holding and closing the originating secret lease only after the stream call terminates. This is credential-consumption support, not tenant authorization, deployment revision resolution, provider binding, or proof that the primary ReAct execution path invokes this method. The legacy constructor and `Provider.streamChat` path remain unchanged. A loopback HTTP test covers header propagation, successful stream completion, buffer clearing, blank credentials and invalid request URI.

**Not enabled:** no Runtime secret resolver, no automatic secret lease acquisition, no tenant/provider deployment binding, no Anthropic resume pinning. Existing application-scoped provider configuration remains the legacy path until a trusted Runtime boundary is implemented.


## M1.25 — application-scoped inference plugin credential and stream audit (2027-01-01)

A follow-up source inspection covered the concrete `GeminiProvider`, `MistralProvider` and `CerebrasProvider` implementations under `modules/provider`. These are separate `InferenceProvider` plugins; they are not the Framework `Provider` adapters in `runtime/andalus-runtime-provider`. The OpenAI/Anthropic per-invocation methods added to the latter module do not automatically cover these plugins.

### Verified implementation shape

| Adapter | Credential selection | Transport and stream behavior | Consequence |
|---|---|---|---|
| Gemini | `CompletionRequest.metadata.apiKey`, then `./config/providers/gemini.yaml`, then `GEMINI_API_KEY` / `GOOGLE_API_KEY`. | OpenAI-compatible HTTP endpoint; synchronous generation uses quota-retry helper; streaming dispatches with `sendAsync` and exposes a blocking iterator-backed `CompletionStream`. | Generic request metadata is accepted as a credential source; stream ownership/cancellation is not exposed by the current no-op close implementation. |
| Mistral | `CompletionRequest.metadata.apiKey`, then `./config/providers/mistral.yaml`, then system property and `MISTRAL_API_KEY`. | HTTP chat-completions endpoint; generation joins `sendAsync`; streaming dispatches asynchronously and exposes an iterator-backed `CompletionStream`. | Same untrusted metadata channel and no demonstrated invocation-scoped credential/lease contract. |
| Cerebras | `CompletionRequest.metadata.apiKey`, then `./config/providers/cerebras.yaml`, then system property and `CEREBRAS_API_KEY`. | HTTP chat-completions endpoint; generation joins `sendAsync`; streaming dispatches asynchronously and exposes an iterator-backed `CompletionStream`. | Same untrusted metadata channel; additionally reads the tracked provider YAML directly. |

All three adapters are `@ApplicationScoped` CDI beans. Their `HttpClient` and `ObjectMapper` are shared adapter state; credential values selected by the inspected methods are local variables rather than an explicit immutable tenant deployment binding. Their stream implementations close the response body on the successful read path, but the inspected non-200 branches fail the emitter without explicitly closing the response body. Their returned `CompletionStream.close()` implementations are no-ops; the current source does not expose cancellation of the underlying HTTP future or stream subscription.

### Boundary and implementation decision

- Do not add more credential lookup precedence to these adapters. In particular, do not expand the use of `CompletionRequest.metadata` as a secret channel.
- Do not assume the existing Framework `Provider.streamChatWithCredential(char[], ...)` pattern is directly reusable: these plugins implement a different `InferenceProvider` contract and return `CompletionStream` for asynchronous streaming.
- A safe plugin-side invocation path must receive an explicit credential/binding without mutating the application-scoped bean, construct the request before clearing any transferred buffer, and keep the authoritative secret lease alive until the transport and stream have actually terminated.
- That path also needs cancellation/close semantics for the HTTP future, response body, subscription and iterator, with exactly-once terminal cleanup on success, HTTP failure, parse/transport failure and caller cancellation.
- Keep the legacy methods source-compatible during migration. Do not silently change the meaning of existing request metadata or remove YAML/environment configuration until a separately approved compatibility migration is designed.
- No new plugin credential method is introduced by this audit. No secret SPI, Runtime binding, provider selection, or continuation behavior changes. Automatic tenant provider binding remains disabled; recovery remains fail-closed.



## M1.26 — provider plugin reactor and parent alignment (2027-01-01)

A bounded Maven/source-tree inventory was performed before attempting the stream-lifecycle implementation, following the consolidation sequence in `ANDALUS-DEEP-ARCHITECTURE-AUDIT-2027-01-01.md`.

### Verified repository topology

- The root parent is `tech.kayys.andalus:andalus-parent:0.1.3-SNAPSHOT`.
- `modules/provider/pom.xml` is the provider aggregator and currently includes only `andalus-plugin-openai`. The Cerebras, Gemini and Mistral module entries are commented out.
- The source directories for Cerebras, Gemini and Mistral contain provider Java sources but no module `pom.xml` in the current tree. They therefore are not independently buildable Maven modules in this checkout, and no provider-specific test source sets were found under those directories.
- `modules/provider/andalus-plugin-gollek/pom.xml` exists but is not listed in the provider aggregator. Its parent points by relative path to the repository root while declaring `1.0.0-SNAPSHOT`, which does not match the root parent's actual `0.1.3-SNAPSHOT`. The sibling OpenAI plugin correctly inherits `0.1.3-SNAPSHOT` through the provider parent.
- The Gollek/Aqli plugin's comment in the provider aggregator explicitly says its SPI implementations are stale and need alignment before it is re-enabled. This PR does not re-enable it or claim its source compiles.

### Change and scope

The Gollek/Aqli plugin POM parent version is aligned with the actual root parent version. No module is added to the reactor, no stale SPI is re-enabled, and no provider implementation or compatibility behavior is changed.

### Consequence for the streaming work

Do not implement lifecycle changes in the three source-only provider directories as though they were active Maven modules. Before those adapters can be changed safely, their ownership/build placement must be resolved against the existing Gollek/Aqli integration and the canonical provider contract. Do not create three new modules or add speculative POMs just to make the source compile. The first provider-stream implementation should target an already-built, tested provider module or follow an explicit, evidence-backed consolidation of these source directories.

### Validation boundary

This is a static POM/tree correction. It does not prove the Gollek/Aqli module compiles: it remains outside the provider aggregator and has known stale SPI implementations plus external Aqli snapshot dependencies. No Maven build or tests are claimed.


## M1.27 — Aqli canonical naming and provider module path alignment (2027-01-01)

The former product/runtime name **Gollek** is legacy. **Aqli** is the canonical name for the inference runtime and its Andalus integrations; new module paths, Java source paths, public type names, service registrations and documentation must use Aqli.

### Verified and corrected in this migration slice

- Renamed the existing provider module directory from `modules/provider/andalus-plugin-gollek` to `modules/provider/andalus-plugin-aqli`. Its Maven artifact was already `andalus-plugin-aqli`.
- Aligned Java source paths and filenames with their existing Aqli package and public type names (`AqliProvider`, `AqliStrategy`, `GrpcAqliStrategy`, `EmbeddedAqliStrategy`, `RestAqliStrategy`, `AqliSubprocessProvider`). The existing `AqliInferenceProvider` and its service descriptor are preserved.
- Renamed the separate runtime adapter directory to `runtime/andalus-backend-aqli`; its artifact was already `andalus-backend-aqli`. Aligned adapter and test source paths with their existing `tech.kayys.andalus.agent.backend.aqli` package and Aqli type names.
- Corrected that adapter POM's parent version from the stale `0.0.1` to the repository root parent `0.1.3-SNAPSHOT`.

### Deliberately unchanged

- The Aqli provider plugin remains disabled in `modules/provider/pom.xml`. Its source/SDK compatibility has not been proven; renaming paths does not establish that the old SPI implementations compile or are safe to re-enable.
- The Aqli backend adapter remains outside the root Maven reactor. Its external Aqli SDK dependency is still a separate build prerequisite; this migration does not make the main reactor depend on an unpublished SDK snapshot.
- Other historical Gollek-named surfaces (including CLI/bootstrap code, the provider config filename, A2UI SDK service type, and legacy skill-runtime package paths) are not silently renamed here. Their actual consumers and compatibility contracts must be inventoried before changing them. They must not be used as naming precedent for new Aqli work.

### Validation boundary

This slice is a path/parent-coordinate migration only. Java source contents, public Aqli package names, artifact IDs, service descriptor contents and existing functionality are preserved. No files or modules are removed; tracked source files are moved to paths matching their existing declarations. Maven tests and CI are not claimed by this change. The plugin must remain disabled until its current Aqli SDK/SPI dependency graph and stream lifecycle are verified in a supported build.


## M1.28 — CLI/TUI Aqli path and configuration naming (2027-01-01)

The CLI/TUI source tree had already migrated declarations and runtime commands to Aqli names, but several source filenames/directories still contained the former Gollek name. The tracked provider configuration was also named `config/providers/gollek.yaml`, while `AqliBootstrapService` already resolves `config/providers/aqli.yaml`.

This slice aligns those paths without changing Java source contents:
- CLI root, proxy and TUI application source files now use their existing Aqli class names in filenames.
- CLI SDK adapter and bootstrap service/config/health/installer/process-manager files now use their existing Aqli class names in filenames.
- The three TUI provider/model manager files now use their existing Aqli class names in filenames.
- The provider configuration file is renamed to `config/providers/aqli.yaml`, matching the existing bootstrap lookup path.

The rename preserves file contents, class declarations, package names, configuration values and runtime behavior. No CLI/TUI modules or source files are removed. The old public Java class names were not present in these files—the declarations already use Aqli—so this is a path correction rather than a public API rename. Tests are renamed by path to match their existing Aqli test class names.

Remaining Gollek-named provider SDK package/service contracts in A2UI and third-party provider adapters are intentionally not changed here. They require a separate dependency-owner and compatibility audit; a service descriptor filename is a JVM linkage contract and must not be guessed.
