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


## N1.13 follow-up: concrete module selection

A second pass inspected the root reactor, module POMs, Framework plugin implementation, and the Quarkus inference producer.

### Confirmed module ownership

- `runtime/andalus-runtime-core` is included in the root Maven reactor, inherits the root `0.0.1` parent, and already depends on Quarkus Arc, `andalus-plugin-spi`, `andalus-harness`, and `andalus-provider`. It is the only inspected Runtime module that is a plausible host for the integrated plugin/inference composition.
- `runtime/andalus-runtime` is not listed in the root reactor. Its POM inherits `1.0.0-SNAPSHOT`, while the current root parent is `0.0.1`; it is a thin Quarkus adapter and is not the correct integration target for the current reactor.
- Framework artifact `andalus-plugin-spi` contains the concrete `DefaultPluginRegistry`, `DefaultPluginLifecycleManager`, `RuntimePluginLoader`, `RuntimePluginManager`, and `PluginLifecycleCoordinator`. Runtime Core already declares this artifact.
- Framework artifact `andalus-inference-provider-bridge-quarkus` currently produces only the portable `InferenceRuntime` type. Its producer constructs a concrete `DefaultInferenceRuntime` internally but does not expose that concrete type as a CDI bean.
- The Framework producer accepts all CDI `InferenceProvider` beans and has no registry/ownership filter. The Framework plugin registry can enumerate exact extension instances, but no Runtime CDI composition currently supplies that ownership information to the producer.
- The Framework plugin implementation supplies reusable loader/registry/lifecycle primitives. Runtime Core still lacks a single CDI composition that owns their instances and wraps the authoritative lifecycle manager with the observer-aware coordinator.

### N1.13 implementation boundary

Select `runtime/andalus-runtime-core` as the host composition module. Do not add integration to the non-reactor `runtime/andalus-runtime` module.

Before adding the Runtime observer, the next implementation must make the inference producer source-aware without guessing ownership:
1. Expose one application-scoped concrete `DefaultInferenceRuntime` bean and have the `InferenceRuntime` bean resolve to that same instance.
2. Inject the authoritative `PluginRegistry` into provider composition and exclude exact provider instances that are members of registered plugins from the global CDI path.
3. Keep non-plugin CDI providers in global composition.
4. Provide one Runtime Core application-scoped composition that creates exactly one `DefaultPluginRegistry`, one `DefaultPluginLifecycleManager`, one `PluginLifecycleCoordinator`, and one `RuntimePluginManager`, and exposes the coordinator as the lifecycle manager used by plugin operations.
5. Ensure the same registry instance is used by the source-aware provider producer and the plugin manager. Do not create parallel registries or lifecycle managers.
6. Add CDI composition tests proving shared instances, exact-instance exclusion, preservation of global CDI providers, and empty-plugin startup.

The source-aware producer must have a deterministic startup ordering so that the authoritative plugin registry is available before it composes global providers. If the host cannot guarantee that ordering, startup must fail closed rather than temporarily publish an overlapping provider.

### Status

The integration target is now identified, but no Runtime provider observer or CDI composition has been implemented in this follow-up. Provider-source filtering and single-instance CDI composition are the next code changes; drainable registration remains gated on those prerequisites.

## N1.14 — Source-aware global CDI composition

Framework's Quarkus inference producer now supports explicit plugin ownership classification:

- It reads the authoritative `PluginRegistry` when one CDI bean is available.
- It enumerates registered plugins and their exact `Plugin.extensions()` instances.
- Exact `InferenceProvider` instances owned by plugins are excluded from global CDI adapter composition.
- Non-plugin CDI providers remain eligible for global composition.
- Registry ambiguity or enumeration failure fails startup rather than publishing providers with uncertain ownership.
- If no `PluginRegistry` bean exists, the producer retains standalone non-plugin CDI behavior; a host that enables runtime plugin installation must supply the authoritative registry bean.
- The producer exposes a concrete application-scoped `DefaultInferenceRuntime` bean and an `InferenceRuntime`-typed alias that returns that same object.

Tests cover exact-instance exclusion, preservation of a global CDI provider, empty provider deployments, and fail-closed behavior when registry enumeration fails.

### Remaining Runtime Core work

This is the Framework source-policy implementation, not the complete Runtime composition. Runtime Core still needs to:
1. supply exactly one application-scoped authoritative `PluginRegistry` bean;
2. ensure the plugin manager and source-aware producer use that same registry;
3. wire the Framework bridge Quarkus artifact into the actual host module;
4. compose the observer-aware lifecycle manager and plugin manager without duplicate instances;
5. add a CDI component test asserting that the injected `InferenceRuntime` and `DefaultInferenceRuntime` are the same object.

Until those host beans exist, the provider lifecycle observer remains gated. No plugin-owned provider is dynamically registered by this milestone.


## N1.15 — Runtime Core composition

Runtime Core now supplies the authoritative CDI plugin composition:

- one `DefaultPluginRegistry`, shared by plugin management and the source-aware inference producer;
- one `DefaultPluginLifecycleManager` wrapped by `PluginLifecycleCoordinator`;
- one `RuntimePluginLoader` and `RuntimePluginManager`;
- one capability registry and plugin capability registrar;
- a Runtime lifecycle observer that publishes plugin-owned inference adapters only after activation.

The observer resolves provider ownership exclusively from exact `Plugin.extensions()`
membership. It preflights logical provider IDs, registers drainable adapters, closes
admission for the full dependent-first shutdown closure, unregisters exact adapter instances,
and waits for in-flight work before allowing plugin teardown. A drain timeout or interruption
vetoes shutdown. Adapter ownership is released only after the coordinator confirms successful
plugin stop.

Runtime Core now directly depends on `andalus-inference-provider-bridge-quarkus`, bringing
the source-aware CDI producer into the host's application dependency graph. The Framework
producer's `DefaultInferenceRuntime` concrete bean and `InferenceRuntime` alias remain the
single dispatch instance.

### Remaining verification

- The observer has focused unit tests for activation, drain-before-stop, and zero-provider
  plugins.
- A full Quarkus CDI component test proving bean identity and an end-to-end dynamic JAR
  install/enable/disable/uninstall test remain outstanding.
- The plugin registry is in-memory. Durable plugin installation inventory, artifact
  signature/trust verification, and restart restoration are not part of this milestone.
- The source-aware global CDI producer classifies registry membership at composition time.
  Static CDI provider instances that are intended to be plugin-owned must be registered
  before inference composition; dynamically loaded plugin JARs use the plugin-owned path.
- No Maven build or tests are claimed as passing until the root reactor workflow completes.


## N1.16 — CDI graph verification and build blocker

Added a Quarkus component test that resolves the Runtime Core composition and Framework
inference producer together. It asserts:

- `PluginRegistry` and `MutablePluginRegistry` are the same registry instance;
- plugin management and the coordinated lifecycle manager are resolvable;
- the concrete `DefaultInferenceRuntime` and portable `InferenceRuntime` view are the
  same dispatch instance.

The latest observed root CI run failed before the Framework + Runtime reactor step. The
failure was in `framework/andalus-agent` test compilation: an anonymous `Tool` fixture in
`ReActAgentConversationHistoryTest` did not implement the required `Resource.metadata()`
method. The fixture now supplies explicit metadata. This is an unrelated compile blocker
fixed to allow the next CI run to reach the Runtime Core tests.

No passing CI or test result is claimed. The new CDI component test and full reactor still
require execution by GitHub Actions.


The CDI component test now exercises plugin activation and disable through the composed
`PluginLifecycleManager`, proving that an owned provider is registered after activation
and withdrawn before plugin teardown. The lifecycle observer also retains ownership of
partially registered adapters when rollback cannot drain them, allowing the coordinator's
pre-stop callback to retry instead of releasing provider resources prematurely. Drain
budgets are shared across the complete dependency closure.
