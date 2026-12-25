# Plugin lifecycle and capability publication

## Purpose

A plugin lifecycle transition and publication of the plugin's capabilities are one
runtime concern. A plugin must not be discoverable through the capability registry
before it has started successfully, and its capabilities must not remain discoverable
after a successful stop.

PluginLifecycleCoordinator composes the existing PluginLifecycleManager,
PluginRegistry, and PluginCapabilityRegistrar without making the registry itself
responsible for plugin startup or shutdown.

## Composition

\`\`\`mermaid
flowchart TD
    Caller[Runtime / Application] --> Coordinator[PluginLifecycleCoordinator]
    Coordinator --> Lifecycle[PluginLifecycleManager]
    Coordinator --> Registry[PluginRegistry]
    Coordinator --> Registrar[PluginCapabilityRegistrar]
    Registrar --> Discovery[PluginCapabilityDiscovery]
    Registrar --> Capabilities[MutableCapabilityRegistry]
\`\`\`

## Enable sequence

\`\`\`mermaid
sequenceDiagram
    participant App as Runtime
    participant C as Lifecycle Coordinator
    participant L as Lifecycle Manager
    participant R as Plugin Registry
    participant D as Capability Registrar
    participant CR as Capability Registry

    App->>C: enablePlugin(pluginId)
    C->>R: getPlugin(pluginId)
    R-->>C: Plugin
    C->>L: enablePlugin(pluginId)
    L-->>C: started
    C->>D: register(plugin)
    D->>CR: register capabilities
    CR-->>D: registered
    D-->>C: success
    C-->>App: enabled and published
\`\`\`

## Failure and disable semantics

- Enabling a plugin may activate its dependency closure; the coordinator publishes capabilities for every plugin that is ACTIVE after the transition, not only the requested root.
- If a later plugin in the activation order fails after dependencies have started, capabilities for the dependencies that remain ACTIVE are still published; a failed publication triggers rollback and cleanup.
- If capability registration fails after startup, the coordinator attempts to stop
  the plugin. A rollback failure is attached to the original registration failure
  as a suppressed exception.
- On disable, the coordinator stops the plugin first. It withdraws capabilities
  only after a successful stop. If stop fails, capabilities remain published because
  the plugin may still be running.
- A lifecycle manager may stop dependent plugins as part of disabling or unloading
  a dependency. The coordinator therefore reconciles every previously published
  provider in the pre-transition plugin set and withdraws capabilities for all
  providers now stopped or removed, not only the explicitly requested plugin.
- RuntimePluginManager uninstall delegates to `unloadPlugin`, not merely
  `disablePlugin`, before unregistering the plugin and closing its classloader.
- Per-plugin locks serialize enable, disable, and unload operations for one plugin;
  unrelated plugins can progress independently.
- Repeated enable calls do not duplicate capability registrations within the
  coordinator instance.
- Unload delegates resource/lifecycle teardown first and then withdraws any
  provider-owned capabilities.

## Wiring

Compose the coordinator at the runtime composition root and pass it anywhere a
PluginLifecycleManager is expected:

\`\`\`java
PluginCapabilityRegistrar registrar =
        new PluginCapabilityRegistrar(capabilityRegistry);

PluginLifecycleManager coordinatedLifecycle =
        new PluginLifecycleCoordinator(
                defaultLifecycleManager,
                pluginRegistry,
                registrar);

RuntimePluginManager pluginManager =
        new RuntimePluginManager(loader, pluginRegistry, coordinatedLifecycle);
\`\`\`

The coordinator is optional for applications that do not expose plugin-provided
capabilities. It is deliberately an adapter over existing contracts, not a new
product-specific runtime subsystem.

## Operational boundary

The coordinator's provider publication set is process-local. The capability
registry remains the source of truth for current provider visibility. Durable
plugin state, crash recovery, cross-process lifecycle coordination, and distributed
leases are separate concerns and are not implied by this class.


## Host lifecycle observers

The coordinator also accepts an optional `PluginLifecycleObserver`. This is a
neutral host integration seam; the plugin module does not depend on inference,
transport, storage, or another optional runtime subsystem.

- `afterStarted(plugin)` runs only after the delegate reports successful activation.
- `beforeStopping(plugins)` runs before the delegate is asked to disable or unload
  the target plugin.
- The shutdown list is dependent-first, so consumers can withdraw dependent
  resources before their dependencies.
- If `beforeStopping` fails (for example, an inference drain timeout), the
  coordinator does not invoke plugin shutdown. The plugin remains active and the
  failure is propagated.
- The existing three-argument constructor remains compatible and uses a no-op
  observer. Hosts opt in through the four-argument constructor.
- Observers should be idempotent. If the delegate's stop subsequently fails, the
  plugin remains active/errored and a later shutdown attempt may invoke the
  observer again.

The observer is deliberately batch-oriented for shutdown so a host can close
admission and drain the complete affected dependency closure before any plugin
resource is released.

This hook does not automatically discover inference providers inside a plugin.
The host observer must have an explicit, validated plugin-to-adapter ownership
mapping. Do not assume `Plugin.extensions()` contains inference providers or
that ServiceLoader providers are owned by a particular plugin without a tested
discovery contract.

## Post-stop resource release

PluginLifecycleObserver.afterStopped(plugins) runs only after the lifecycle delegate returns successfully and the coordinator confirms the affected plugins are stopped, resolved/loaded, or removed from the registry. Hosts should release retained adapter/resource handles only for this confirmed set.

If delegate shutdown fails, afterStopped is not invoked. The plugin-to-resource ownership mapping must remain available for a later retry. If an afterStopped callback itself fails, the coordinator retains its observation so the callback can be retried on a subsequent lifecycle reconciliation.

For inference adapters, use identity-conditional removal (unregisterProvider(providerId, expectedAdapter)) rather than ID-only removal. This prevents a stale plugin callback from removing a replacement adapter that happens to reuse the same logical provider ID. This conditional operation is a concrete DefaultInferenceRuntime capability, not part of the portable InferenceRuntime execution interface.

The observer remains a host integration seam. This Framework change does not itself wire a Runtime provider lifecycle manager or resolve the separate CDI-global versus plugin-owned provider composition problem.
