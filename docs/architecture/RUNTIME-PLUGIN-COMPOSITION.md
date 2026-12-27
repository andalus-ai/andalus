# Runtime Core plugin composition

## Ownership

Runtime Core is the host composition root for dynamically installed plugins. The Framework
continues to own the portable plugin contracts and reusable lifecycle implementation.

Runtime Core creates one application-scoped instance of each of the following:

- `DefaultPluginRegistry`, exposed through the Framework `PluginRegistry` and
  `MutablePluginRegistry` contracts;
- `DefaultPluginLifecycleManager`, as the lifecycle delegate;
- `PluginLifecycleCoordinator`, exposed as the lifecycle manager used by plugin operations;
- `RuntimePluginLoader` and `RuntimePluginManager`;
- `DefaultCapabilityRegistry` and `PluginCapabilityRegistrar`.

The source-aware inference CDI producer and `RuntimePluginManager` resolve the same
`PluginRegistry` bean. The inference producer separately provides one concrete
`DefaultInferenceRuntime` and its `InferenceRuntime` view.

## Plugin-owned inference providers

A plugin contributes inference providers only through exact instance membership in
`Plugin.extensions()`. Class names, provider IDs, ServiceLoader declarations, and
package names are not ownership evidence.

After a plugin has successfully started, the Runtime lifecycle observer:

1. resolves and validates its provider extensions through
   `PluginInferenceProviderResolver`;
2. preflights each logical provider ID against the current dispatch runtime;
3. wraps each adapter in `DrainableInferenceProviderAdapter`;
4. registers the complete provider set with `DefaultInferenceRuntime`.

A conflict or partial registration failure rolls back only the exact adapters created by
that activation. Logical provider IDs remain distinct from plugin IDs.

Before a dependency closure is stopped, the observer closes admission for every affected
adapter, unregisters each exact wrapper (so a stale callback cannot remove a replacement),
and waits for in-flight calls to drain. The default drain deadline is 30 seconds for the entire dependency shutdown closure, not
per provider. A timeout or interruption vetoes plugin shutdown; it does not close the
underlying provider. Partial registration rollback follows the same rule: adapters that
cannot be drained remain owned so the coordinator's pre-stop callback can retry the drain.
Handles remain owned until the coordinator reports successful plugin stop through
`afterStopped`.

## Source policy and limitations

Non-plugin CDI providers remain in the Framework producer's global composition. Plugin
providers installed from external JARs are owned by the plugin manager and are published
only after activation.

The in-memory plugin registry is process-local and is not a durable installation catalog.
Hosts that need plugins to survive process restart must persist and restore their trusted
installation inventory before accepting plugin operations; this composition does not claim
durable plugin installation or artifact trust verification.

The source-aware global CDI producer classifies exact instances present in the registry at
composition time. A host must not package the same provider instance as both a global CDI
provider and a plugin-owned extension unless it is registered in the authoritative registry
before inference composition. Dynamically loaded plugin JARs are not CDI bean discovery
sources and follow the plugin-owned path.

## Verification

The Runtime Core observer tests cover activation publication, shutdown withdrawal/drain,
and plugins without inference extensions. The Runtime Core Quarkus component test verifies
that PluginRegistry and MutablePluginRegistry resolve to the same instance, that plugin
management receives the coordinated lifecycle manager, that DefaultInferenceRuntime
and InferenceRuntime resolve to the same dispatch instance, and that activating/disabling
a plugin publishes and withdraws its owned inference provider through the composed lifecycle. The Framework producer tests
cover exact-instance exclusion and preservation of non-plugin CDI providers.

The component test is committed but has not yet been observed passing in CI. A successful
Maven reactor build and an end-to-end dynamic JAR install/enable/disable/uninstall test
remain required before this integration is considered release-verified.
