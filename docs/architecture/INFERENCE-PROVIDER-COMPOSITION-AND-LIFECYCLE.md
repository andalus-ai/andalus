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
