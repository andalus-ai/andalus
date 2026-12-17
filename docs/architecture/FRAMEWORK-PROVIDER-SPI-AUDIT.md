# Framework Provider SPI Source Audit

**Status:** Source audit complete; provider inventory implementation remains gated.
**Scope:** Current `andalus-framework` main source tree and the Runtime consumers inspected on 2026-12-17.
**Decision:** Do not add a second generic provider registry or a new provider classloader. Keep inference invocation contracts in Framework, provider inventory/lifecycle composition in Runtime, and reuse the existing generic plugin lifecycle only where an implementation is actually packaged as a plugin.

## 1. Executive findings

The Framework already contains a focused, provider-neutral inference SPI in `andalus-inference-api`. It is materially more precise than a generic `Provider` abstraction:

- `InferenceProviderAdapter` exposes `providerId()`, `supports(modelId)`, and asynchronous `execute(request)`.
- `InferenceRuntime` is the transport-neutral invocation boundary.
- `DefaultInferenceRuntime` registers adapters by exact provider ID, rejects a second distinct adapter with the same ID, resolves the planned provider/model pair, checks health policy, and dispatches.
- `InferenceCandidate` uses a deterministic composite identity for the exact provider/model pair.
- `ProviderHealthSnapshot` contains immutable, time-bounded observations and explicitly remains separate from model catalog metadata and invocation registration.
- `AndalusInferenceProviderAdapter` bridges the older `InferenceProvider` implementation without moving vendor integrations into the API module.

This is the canonical inference invocation contract. It should not be replaced by a new registry SPI.

However, the existing invocation API is not a complete provider inventory/control-plane contract. It does not describe implementation descriptors, configuration validation, administrative enablement, provider lifecycle, plugin origin, or provider instance registration. These are runtime composition concerns and should be implemented by the Runtime host, not added to the minimal inference API by default.

## 2. Source evidence

| Framework source | Observed responsibility | Audit result |
|---|---|---|
| `framework/andalus-inference-api/.../InferenceProviderAdapter.java` | Provider/model support and inference execution | Canonical invocation SPI |
| `.../InferenceRuntime.java` | Executes a planned request | Canonical invocation boundary |
| `.../DefaultInferenceRuntime.java` | In-memory provider map, exact-ID dispatch, health recheck | Existing invocation registry; not a management inventory |
| `.../planning/InferenceCandidate.java` | Exact provider/model candidate identity | Correct model-level identity |
| `.../health/ProviderHealthSnapshot.java` and `ProviderHealthObservation.java` | Immutable, expiring provider health | Reuse; do not duplicate health |
| `framework/andalus-inference-provider-bridge/.../AndalusInferenceProviderAdapter.java` | Bridges legacy inference provider | Compatibility adapter |
| `framework/andalus-spi/.../plugin/Plugin.java` | Generic plugin initialize/start/stop lifecycle | Existing extension lifecycle contract |
| `.../plugin/PluginLifecycleManager.java` | Enable/disable/unload operations | Generic lifecycle management contract |
| `.../plugin/Manifest.java` | Plugin metadata, API version, declared capabilities and requirements | Plugin descriptor only; not a provider descriptor |
| `framework/andalus-tool/.../ToolProvider.java` and `ToolRegistry.java` | Tool contribution and discovery | Separate tool-domain SPI; do not generalize into provider registry |
| `framework/andalus-embedding/.../EmbeddingProvider.java` and `EmbeddingProviderRegistry.java` | Embedding-specific provider selection | Separate capability-specific SPI; its non-empty registry behavior should not be copied into optional inference |

The Framework also has a distinct `ModelProvider` contract in the harness model package, and embedding has its own provider contract. These are not interchangeable with `InferenceProviderAdapter`. Consolidation should happen only after consumer tracing and compatibility analysis; do not rename or delete them as part of this stage.

## 3. Runtime composition findings

The inspected Runtime gRPC service now reads `ModelCatalogManager` snapshots and projects provider names from the providers represented in model descriptors. Its own Javadoc correctly says this is not an inventory of installed provider plugins.

That distinction is essential:

- **Model catalog:** which provider/model declarations are published.
- **Invocation registration:** which adapter is currently bound to a logical provider ID.
- **Provider health:** whether a recent operational observation permits dispatch.
- **Plugin lifecycle:** whether an extension is loaded/started/stopped.
- **Provider management inventory:** which configured provider implementations and instances are known to the deployment.

These are related views, not one mutable registry. A catalog entry does not prove that an adapter is registered; a registered adapter does not prove health; a started plugin does not necessarily contribute an inference adapter.

The generic plugin SPI has lifecycle hooks, but the Framework contracts inspected do not establish a universal mapping from a plugin to one or more inference adapters. Runtime must compose that relationship explicitly for plugin-backed providers. Direct CDI/ServiceLoader adapters may also exist without being plugins; they must remain supported.

## 4. Identity model and the multi-instance question

The current inference invocation map is keyed by `providerId`, and health observations are also keyed by `providerId`. The planner candidate is keyed by the exact `(providerId, modelId)` pair.

This supports multiple logical providers and models, but not multiple independently addressed adapter registrations with the same provider ID in one `DefaultInferenceRuntime`. A second distinct adapter with the same ID is rejected.

Do not solve this by changing every inference request to carry an arbitrary endpoint/instance ID. Prefer these separate identities:

1. **Logical provider ID** — stable routing identity used by catalog descriptors, planning, health policy, and the invocation request.
2. **Implementation ID/version** — identifies the adapter implementation type and its SPI compatibility.
3. **Registration/instance ID** — identifies one configured runtime instance for management, diagnostics, lifecycle and operator actions.

A logical provider may be implemented by one adapter that internally load-balances multiple endpoints/replicas. If the deployment genuinely needs several independent logical providers, give each a distinct logical provider ID. The runtime registration inventory can retain instance identity without leaking deployment topology into portable inference requests.

If future requirements need per-instance health or selection, add a deliberate model/provider-instance routing contract after the host semantics are proven. Do not reinterpret the existing provider-wide health snapshot as instance health.

## 5. Ownership decision

| Capability | Owner | Rule |
|---|---|---|
| Inference request/result/adapter/runtime contracts | Framework `andalus-inference-api` | Keep provider-neutral and JDK-only |
| Legacy provider bridge | Framework bridge module | Keep additive and compatibility-focused |
| Model descriptors and catalog snapshot contracts | Framework | Runtime supplies sources and refresh lifecycle |
| Model catalog aggregation/refresh | Runtime | Keep independent of invocation registration |
| Provider health observation value contracts | Framework | Runtime owns probes, cadence and publication |
| Provider health collection and policy wiring | Runtime host | Reuse existing Framework snapshot/policy |
| Plugin manifest/lifecycle contracts | Framework `andalus-spi` | Generic extension lifecycle only |
| Provider plugin-to-adapter binding | Runtime | Explicit composition adapter; no second plugin system |
| CDI/ServiceLoader provider discovery | Runtime | Optional, deterministic and deployment-configured |
| Provider descriptor/registration inventory and configuration state | Runtime initially | Read-only management view first; no new Framework API until a second independent host proves reuse |
| HTTP/gRPC/CLI provider management | Runtime API/CLI | Authenticated operator surface, not inference SDK |
| Secrets, network clients, probes, persistence | Optional Runtime adapters | Never leak into neutral contracts |

A future Framework API extraction is justified only if another independent host needs the same portable descriptor/registration semantics and can use them without importing Quarkus, persistence, secrets, or vendor dependencies.

## 6. Gaps and risks to address

1. **No inventory contract:** the inference API exposes invocation, not all installed/configured providers. Runtime needs a distinct inventory projection if operators require that view.
2. **No provider lifecycle binding:** generic plugin lifecycle is not automatically connected to inference adapter registration. Runtime composition must publish adapters only after successful startup and withdraw them only after successful stop/drain.
3. **Single adapter per logical provider ID:** current `DefaultInferenceRuntime` rejects a second adapter with the same ID. Choose logical-ID semantics explicitly; do not silently overwrite.
4. **Health granularity:** health is provider-wide, not per registration, endpoint, or model. Preserve that limitation in APIs and dashboards.
5. **Configuration state absent:** missing/invalid/valid configuration belongs to the host's redacted management state, not provider health or model metadata.
6. **Embedding and harness provider types:** similar names mask different responsibilities. Consumer maps are required before any consolidation.
7. **Plugin lifecycle failure semantics:** the Runtime coordinator must preserve the existing rule that capabilities are published only after successful start and withdrawn only after successful stop; provider adapter publication should follow the same atomic lifecycle boundary.
8. **gRPC API semantics:** `ListProviders` is a model-catalog projection, not plugin inventory. Keep that explicit or introduce a separately named operator inventory endpoint later.

## 7. Recommended N1 implementation sequence

- [x] Inspect Framework inference, health, plugin, tool, embedding and model-provider contracts.
- [x] Inspect Runtime catalog-backed gRPC provider listing and the existing proposed provider registry contract.
- [ ] Validate all Runtime provider discovery paths (CDI, ServiceLoader, plugin loader, direct construction) and map every consumer.
- [ ] Define a Runtime-owned `ProviderRegistration` read model with logical provider ID, registration ID, implementation ID/version, origin, configuration state, lifecycle state and redacted diagnostics.
- [ ] Implement a Runtime composition adapter that binds started provider contributions to `InferenceRuntime`; keep the Framework SPI unchanged.
- [ ] Make startup/stop atomic with adapter registration/withdrawal and bounded drain semantics.
- [ ] Add tests for zero providers, direct adapters, plugin-backed adapters, duplicate logical IDs, multiple registration IDs, failed startup, stop failure, stale health, concurrent lifecycle operations and optional-module absence.
- [ ] Decide whether any portable contract should be extracted to Framework only after a second host/consumer demonstrates reuse.

## 8. N1.1 CI verification correction

The GitHub Actions runs for Runtime commit `6c9abeab9e9633bbe86a65c0ec9b1fa835a18768` are both completed with failure:

- CI — Build & Test: run [49949750802](https://github.com/andalus-ai/andalus/actions/runs/49949750802). The bootstrap/dependency setup steps completed; the aggregate **Build and Test (all modules)** step failed.
- Publish — GitHub Packages: run [49949750829](https://github.com/andalus-ai/andalus/actions/runs/49949750829). Framework/AQLI/Gamelan bootstrap and Runtime Core dependency installation completed; **Build all modules** failed and deployment/tagging were skipped.

The run/job metadata identifies the failing aggregate steps but does not expose the compiler/test diagnostic. Therefore this audit does not attribute the failure to the gRPC change or claim a test failure cause. The next implementation pass must retrieve the failing job logs/test reports and resolve the actual first error before further API changes.

## 9. Non-goals

- No new universal plugin loader or classloader.
- No provider-specific CLI, workspace scan, implicit default provider or mandatory network discovery.
- No credentials or secret values in descriptors or management responses.
- No provider inventory in the minimal inference SDK.
- No new health enum or duplicate model catalog.
- No provider instance ID added to portable inference requests without a demonstrated routing requirement.
- No consolidation of embedding, harness model, agent execution and inference provider SPIs without a full consumer migration plan.
