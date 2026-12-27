# Inference provider ownership by plugin

## Ownership rule

An inference provider belongs to a plugin only when the exact provider instance
appears in that plugin's `Plugin.extensions()` collection. The bridge resolver
does not scan ServiceLoader, CDI, classloaders, package names, or global provider
inventories to infer ownership.

This uses existing contracts:

- `Plugin.extensions()` is the plugin's declared extension collection.
- `InferenceProvider` extends `Extension`.
- `ModelInfo.provider()` supplies the logical provider ID used for inference
  routing.
- The plugin ID identifies the lifecycle/resource owner; it is not the inference
  provider ID.

## Resolver behavior

`PluginInferenceProviderResolver`:

1. validates that the plugin and plugin ID are present;
2. selects only `InferenceProvider` instances from the plugin's declared
   extensions;
3. reads the provider's model inventory;
4. requires every advertised valid model to report one consistent, nonblank
   logical provider ID;
5. rejects duplicate logical provider IDs owned by different provider instances
   within the same plugin;
6. deduplicates repeated references to the same extension instance;
7. returns immutable ownership records containing plugin ID, logical provider
   ID, exact provider instance, and its dispatch adapter.

A plugin with no inference-provider extensions resolves to an empty list. A
provider extension with an empty or unavailable model inventory is an error:
silently publishing a provider that cannot identify its dispatch identity would
make lifecycle behavior ambiguous.

## Runtime integration contract

The resolver is a discovery/validation primitive, not a registry or lifecycle
manager. The Runtime observer must retain ownership records per plugin ID and:

- publish each adapter only after the plugin reaches ACTIVE;
- reject cross-plugin logical provider ID collisions before partially publishing
  a batch;
- wrap adapters with `DrainableInferenceProviderAdapter`;
- on pre-stop, stop admission and unregister the exact wrapper from the runtime;
- await drain for the affected dependency closure before allowing plugin shutdown;
- retain provider and plugin resource handles if draining times out or is
  interrupted, so cleanup can be retried;
- release provider resources only after drain and successful plugin shutdown.

Do not use `Plugin.extensions()` as a substitute for plugin lifecycle ownership:
the resolver merely maps explicit extension membership to provider adapters.
Provider health, model catalog metadata, authorization, and provider inventory
remain separate concerns.

## Scope

This change does not modify the global CDI provider producer. CDI-discovered
providers remain a separate static composition path. A later Runtime integration
must avoid registering the same provider through both static CDI composition and
plugin lifecycle composition.
