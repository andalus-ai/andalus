# Inference provider composition and lifecycle boundary

## Scope

This audit traces the current bridge between legacy Andalus inference providers and the Framework inference runtime. It distinguishes static CDI composition from dynamic plugin lifecycle integration. This document does not claim that plugin-managed providers are dynamically registered or drained.

## Existing contracts and ownership

- `tech.kayys.andalus.inference.InferenceProvider` is the legacy provider invocation contract used by the Framework bridge.
- `tech.kayys.andalus.harness.inference.InferenceProviderAdapter` is the smaller Framework dispatch SPI.
- `AndalusInferenceProviderAdapter` adapts the legacy inference provider to the Framework dispatch SPI.
- `DefaultInferenceRuntime` owns the in-memory dispatch map and already provides duplicate-safe `registerProvider`, `findProvider`, and `unregisterProvider` operations.
- `InferenceRuntime` exposes request execution only; registration is an implementation capability, not part of the portable execution interface.
- `tech.kayys.andalus.provider.Provider`, consumed by `AgentExecutionService`, is a separate legacy agent-execution provider contract. It must not be treated as an `InferenceProvider` or `InferenceProviderAdapter`.
- Model catalog descriptors, provider health snapshots, invocation adapters and plugin inventory are distinct concerns. A catalog entry does not register an invocation adapter or prove readiness.

## Current composition path

The Framework Quarkus bridge's `AndalusInferenceRuntimeProducer` creates one `DefaultInferenceRuntime` from CDI-discovered `InferenceProvider` beans. Provider IDs are resolved from advertised model metadata; the bridge does not infer a vendor ID from class or model names.

The Runtime repository also contains a ServiceLoader descriptor for the Gollek/Aqli implementation of `tech.kayys.andalus.inference.InferenceProvider`. The CDI producer itself consumes CDI beans; the presence of a ServiceLoader descriptor does not establish that a ServiceLoader instance is registered as a CDI bean or enters this producer. The provider's discovery and lifecycle wiring therefore still needs an explicit host integration.

## N1.8 changes

- CDI provider enumeration is sorted by implementation class name before composition.
- Model IDs are validated in sorted order so malformed metadata diagnostics do not depend on Set iteration order.
- A provider whose local `listModels()` inventory throws a runtime exception is isolated and skipped; logs contain the implementation class and exception type only, not exception messages that could leak endpoint or credential details.
- Providers with no advertised models are skipped.
- Missing or inconsistent provider identity remains a configuration error. Duplicate logical provider IDs remain a deterministic startup failure; they are never last-write-wins.
- An empty provider set remains a valid minimal deployment. Inference requests then return the existing provider-unavailable result.
- Tests cover successful composition, empty deployment, provider inventory failure isolation, missing identity and duplicate identity.

## Lifecycle integration gap

The existing producer creates a startup-time runtime snapshot. It is not connected to `DefaultPluginLifecycleManager` activation/deactivation callbacks. The plugin manager activates and stops `Plugin` instances, while the inference producer independently composes CDI `InferenceProvider` beans. No verified path currently guarantees that an inference adapter is published only after its owning plugin reaches ACTIVE.

The Framework `DefaultInferenceRuntime.unregisterProvider` prevents future lookups but explicitly does not drain requests already dispatched to the adapter. The host must stop new dispatches, wait for in-flight executions to complete, then shut down the provider/plugin. The current `InferenceRuntime` interface has no portable drain or lifecycle contract.

Do not solve this by:
- registering legacy `tech.kayys.andalus.provider.Provider` beans as inference adapters;
- adding a second generic provider registry or a duplicate plugin lifecycle manager;
- treating model catalog refresh as adapter registration;
- unloading/shutting down an adapter immediately after `unregisterProvider` without tracking in-flight executions;
- assuming ServiceLoader providers are CDI beans.

## Required next integration step

A Runtime-owned composition coordinator must connect the existing plugin activation lifecycle to the Framework `DefaultInferenceRuntime` implementation, without adding lifecycle concerns to the portable `InferenceRuntime` contract unless another host implementation requires them. It must:

1. discover only providers belonging to a successfully initialized and ACTIVE plugin;
2. validate the provider's stable logical ID and model declarations before publication;
3. reject duplicate logical IDs deterministically before mutating dispatch state;
4. isolate optional plugin/provider startup failures without publishing partially initialized adapters;
5. withdraw the adapter from new dispatch before plugin shutdown;
6. drain in-flight calls with a bounded, observable shutdown policy before releasing provider resources;
7. retain failed cleanup state so shutdown can be retried safely;
8. preserve zero-provider startup and keep model catalog, health, authorization and plugin inventory separate.

The coordinator should use existing plugin lifecycle and inference contracts. Add a Framework SPI only if a second non-Quarkus host demonstrates a genuine need for a portable lifecycle boundary.


## N1.9 — drainable adapter primitive

The Framework inference bridge now provides `DrainableInferenceProviderAdapter`, a host-neutral wrapper around an existing `InferenceProviderAdapter`.

The wrapper:
- atomically closes admission with `stopAccepting()`;
- rejects calls made through stale adapter references after admission closes;
- counts every admitted asynchronous invocation until its completion stage settles;
- exposes `inFlightCount()` for lifecycle diagnostics;
- supports bounded waiting with `awaitDrained(Duration)`, returning false on timeout;
- releases its in-flight count when the delegate throws synchronously or returns a null stage.

The required host shutdown sequence is:

1. call `stopAccepting()` on the wrapper;
2. unregister that exact wrapper from `DefaultInferenceRuntime` so future lookups cannot select it;
3. call `awaitDrained(timeout)`;
4. only after a successful drain, stop the owning plugin/provider resources.

If the drain times out or is interrupted, the host must not shut down the delegate. It must retain ownership and retry or escalate according to its operational shutdown policy. The wrapper does not cancel in-flight requests and does not itself invoke plugin shutdown.

## Remaining integration work

The existing Framework `PluginLifecycleCoordinator` currently coordinates plugin state with capability publication, not inference adapters. The Quarkus inference bridge composes CDI `InferenceProvider` beans at startup and is not currently wired to plugin activation callbacks. The Runtime Quarkus module also does not currently declare the Framework plugin/inference bridge dependencies needed to create that composition.

Therefore N1.9 delivers the safe drain primitive and defines the exact host sequence; it does not claim dynamic plugin registration is connected yet. The next integration change must provide a lifecycle hook that runs before each affected plugin's stop (including dependent plugins), and after each successful activation. It must preserve capability publication, avoid withdrawing unrelated providers, and keep timed-out adapters owned and retryable.


## N1.10 — plugin lifecycle observer integration seam

The Framework `PluginLifecycleCoordinator` now supports a neutral
`PluginLifecycleObserver`:

- `afterStarted(plugin)` runs after successful activation, including dependencies
  activated by the delegate.
- `beforeStopping(dependentFirst)` runs before disable/unload and receives the
  affected active dependency closure in dependent-first order.
- If the pre-stop observer fails, the coordinator vetoes shutdown. A drain timeout
  therefore cannot be followed by plugin resource teardown.
- The existing constructor remains source-compatible and uses a no-op observer.

This is a lifecycle integration seam, not yet a concrete inference provider
registrar. The current `Plugin` contract exposes `extensions()`, but no verified
contract associates an extension or ServiceLoader provider with a specific
`InferenceProvider` instance. The Runtime also has no explicit plugin-to-adapter
ownership map. Do not claim automatic plugin-owned inference provider registration
until that ownership and discovery bridge is implemented and tested.

The Runtime implementation must provide an observer that:
1. resolves the exact inference adapters owned by each plugin;
2. publishes them only after `afterStarted`;
3. on `beforeStopping`, stops admission and unregisters those exact adapters;
4. waits for all affected adapters to drain within a configured timeout;
5. throws on timeout so plugin shutdown is vetoed and resources remain owned;
6. preserves handles for retry after a failed drain or plugin stop.


## N1.11 — explicit provider ownership

Framework now provides `PluginInferenceProviderResolver`. Ownership is determined
only by membership of the exact `InferenceProvider` instance in
`Plugin.extensions()`. The resolver validates model inventory and a consistent
logical provider ID from `ModelInfo.provider()`, rejects duplicate logical IDs
within one plugin, and returns immutable records pairing plugin ID, provider ID,
provider instance, and adapter.

This is not yet Runtime lifecycle registration. The next integration must maintain
a per-plugin ownership map, preflight cross-plugin ID collisions atomically, and
avoid double-registering providers already included in the global CDI composition.

## N1.12 — Lifecycle cleanup and exact provider ownership boundary

Framework now provides two additive primitives required by a Runtime-owned provider lifecycle observer:

- PluginLifecycleObserver.afterStopped(List<Plugin>) is called only after the lifecycle delegate successfully stops/unloads the affected plugins. Runtime observers should release provider ownership handles only for this confirmed stopped set. Failed stop operations do not trigger this callback, preserving retry state.
- DefaultInferenceRuntime.unregisterProvider(providerId, expectedAdapter) removes a provider only if the exact expected adapter is still registered. This protects a replacement registration from stale plugin lifecycle callbacks. The portable InferenceRuntime interface remains execution-only.

Tests were added for callback ordering, suppression of the post-stop callback after delegate failure, and identity-safe provider unregistration.

**Integration status:** these are Framework primitives, not the completed Runtime-owned observer. Runtime wiring still needs to be implemented at the actual plugin-manager composition root. Before that can be safely committed, the host must establish how the CDI-global provider producer excludes or identifies plugin-owned instances; simply detecting a duplicate during afterStarted would make an otherwise valid plugin fail activation after the global producer already registered its provider. The next integration must also configure a bounded drain policy and preserve ownership handles across drain/stop failures.
