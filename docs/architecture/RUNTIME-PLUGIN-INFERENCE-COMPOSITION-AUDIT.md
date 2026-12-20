# Runtime plugin and inference composition audit

## Scope

N1.13 verifies the concrete ownership and dependency path needed to connect plugin activation to dynamically registered inference adapters. This is an evidence-based audit; it does not claim that dynamic provider lifecycle is implemented.

## Findings

### 1. Plugin lifecycle implementation is split across repositories

The Framework repository currently owns:

- `andalus-plugin-spi`: portable `Plugin`, `PluginRegistry`, `PluginLifecycleManager`, and related contracts.
- `andalus-plugin` (artifact ID `andalus-plugin-spi` in its POM): `DefaultPluginLifecycleManager`, `RuntimePluginManager`, `PluginLifecycleCoordinator`, and `PluginLifecycleObserver`.

The Runtime repository owns the concrete `DefaultPluginWrapper` in `runtime/andalus-runtime`. It initializes and shuts down extension instances and retains failed shutdown extensions for retry.

Repository-wide source/code search found no Runtime call site constructing `PluginLifecycleCoordinator`, no Runtime CDI producer for `PluginLifecycleManager`, and no Runtime composition method that supplies the observer. `RuntimePluginManager` is currently a Framework implementation, not a Runtime composition root.

### 2. Inference composition is a separate static CDI path

Framework's optional `andalus-inference-provider-bridge-quarkus` module provides `AndalusInferenceRuntimeProducer`. It consumes CDI `Instance<InferenceProvider>`, validates model metadata, and creates a `DefaultInferenceRuntime` at application startup.

The producer has no `PluginRegistry` or plugin ownership input. It therefore cannot distinguish a globally discovered provider bean that is also an extension of a plugin from a provider bean that is not plugin-owned.

The plain Java bridge contains `PluginInferenceProviderResolver`, which identifies ownership only by exact instance membership in `Plugin.extensions()`. This is the correct ownership rule, but the Quarkus producer does not currently apply it.

### 3. Runtime dependencies do not establish the integration

The inspected Runtime Core POM directly includes Framework `andalus-plugin-spi`, `andalus-harness`, and `andalus-provider`. It does not directly declare the Framework `andalus-plugin` implementation, `andalus-inference-provider-bridge`, or the Quarkus CDI bridge module.

The Runtime plugin wrapper's existence does not create a lifecycle coordinator, and the presence of provider contracts does not compose provider adapters.

### 4. Existing safe primitives

Framework now supplies:

- `PluginLifecycleObserver.afterStarted`, `beforeStopping`, and `afterStopped` through `PluginLifecycleCoordinator`.
- `PluginInferenceProviderResolver` for explicit ownership through `Plugin.extensions()`.
- `DrainableInferenceProviderAdapter` for admission closure and in-flight draining.
- `DefaultInferenceRuntime.unregisterProvider(providerId, expectedAdapter)` for identity-safe removal.

These primitives are necessary but not sufficient without a real host composition root.

## N1.13 architecture decision

Do not add an observer bean or dependencies to Runtime Core until a single Runtime composition root is chosen and the CDI ownership overlap is resolved.

The target composition should be one application-scoped Runtime service that receives:

1. the authoritative plugin registry and lifecycle delegate;
2. the concrete `DefaultInferenceRuntime` dispatch implementation;
3. the Framework plugin resolver and drainable adapter primitive;
4. an explicit provider-source policy.

It should construct exactly one `PluginLifecycleCoordinator` around the authoritative lifecycle delegate and expose the coordinator as the lifecycle manager used by plugin install/enable/disable/unload operations. It must not create a second plugin registry or lifecycle manager.

### Provider source policy

The CDI-global producer and plugin-owned path must not both own the same provider instance.

Preferred direction for a plugin-enabled host:

- Treat the plugin's exact `Plugin.extensions()` membership as the authoritative owner for plugin-packaged providers.
- Exclude those exact instances from the global static CDI adapter composition, or compose global CDI providers only from an explicitly declared non-plugin source.
- Do not infer ownership by class name, implementation package, provider ID, ServiceLoader declaration, or bean name.
- Preflight all plugin-owned logical IDs against already published global providers and other active plugins before mutating dispatch.
- If the host cannot reliably classify/exclude the overlapping CDI instance before static composition, fail closed at host assembly rather than letting plugin activation fail after startup.

A source-aware CDI producer may be considered only if its classification is based on an explicit, testable ownership source. Avoid a second registry: a read-only source classification supplied by the authoritative plugin registry is sufficient.

### Lifecycle ordering

- After plugin activation, resolve owned providers, validate all metadata and conflicts, wrap adapters in drainable handles, then register the complete set.
- On shutdown of a dependency closure, stop admission for every affected owned adapter, conditionally unregister exact wrappers, and await bounded drains before allowing plugin teardown.
- If any drain fails, keep all relevant handles and veto the entire affected shutdown closure. Do not shut down some delegates while other affected adapters remain admitted.
- If plugin stop fails after a successful drain, retain handles for retry. Release ownership only from `afterStopped` for the confirmed stopped plugin set.
- Keep activation and shutdown operations serialized by the Framework lifecycle coordinator; Runtime's provider ownership map must use atomic preflight/commit semantics to prevent cross-plugin races.

## Required tests before calling integration complete

- A provider extension is not globally registered and plugin-registered at the same time.
- Non-plugin CDI providers remain globally available.
- A provider is published only after its plugin reaches ACTIVE.
- Duplicate logical IDs across a plugin batch or against global providers are rejected before any dispatch mutation.
- Partial registration rolls back exact adapter instances.
- Stale unregister callbacks cannot remove replacements.
- Shutdown closes admission for the full affected dependency closure before waiting.
- A drain timeout/interruption vetoes shutdown and retains handles.
- A failed plugin stop retains handles; retry completes cleanup and only then releases them.
- Unrelated plugins and global providers remain available.
- Zero-provider deployments remain valid.

## N1.13 status

The audit and ownership decision are documented. No Runtime observer, CDI producer, or dependency wiring is claimed in this milestone. The next implementation step is to select the actual Runtime application composition module and make the provider source policy executable and testable there.
