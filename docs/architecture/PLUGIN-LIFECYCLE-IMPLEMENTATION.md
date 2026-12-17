# Plugin lifecycle implementation

## Ownership

- Framework owns the portable plugin and extension contracts, plugin state vocabulary, dependency ordering, and lifecycle-manager orchestration.
- Runtime owns the concrete wrapper that invokes extension hooks and tracks which extensions completed initialization.
- Provider/capability publication remains a separate coordination concern. A contribution is not eligible for publication until the plugin is ACTIVE.

## Existing extension contract

The current Framework `Extension` contract exposes `initialize()` and `shutdown()`; it does not expose an extension-level `start()` or `stop()`. The Runtime wrapper therefore:

1. Initializes extensions in the supplied deterministic order.
2. Records an extension only after its initialization returns successfully.
3. Moves the plugin to RESOLVED only after every extension initializes.
4. Moves RESOLVED to ACTIVE when the plugin manager invokes `start()`. This is a plugin-level transition, not a claim that an extension start hook ran.
5. Shuts down initialized extensions in reverse order.

A future extension-level start hook requires an additive Framework contract decision and coordinated compatibility review; it must not be simulated by reflection or convention.

## Failure behavior

- If initialization fails, previously initialized extensions are shut down in reverse order. The original initialization exception is retained and rollback failure is attached as a suppressed exception.
- Shutdown attempts every initialized extension even if earlier shutdown attempts fail.
- Successfully shut down extensions are removed from the pending cleanup set. Failed extensions remain pending so a later explicit stop can retry only those failures.
- The plugin remains ERROR after failed cleanup. It becomes STOPPED only after all pending cleanup succeeds.
- The Framework lifecycle manager must invoke `Plugin.stop()` for plugins in ERROR before changing manager state to STOPPED or unloading them. Failed cleanup keeps the manager state at ERROR.

## Operational requirements

- Lifecycle operations are serialized by the Framework lifecycle manager.
- Dependency activation remains dependency-first; shutdown remains reverse startup order.
- Failed optional plugins must not be published as active providers/capabilities.
- Capability/provider withdrawal follows successful shutdown and any required in-flight request drain.
- ERROR is an actionable state, not a synonym for stopped or unloaded.

## Regression coverage

The Runtime wrapper tests cover initialization/start/stop idempotency, reverse shutdown, partial-initialization rollback, aggregated shutdown failures, retry of failed extension cleanup, invalid start transitions, and an empty extension list.

The Framework lifecycle-manager tests cover errored-plugin cleanup and retry after a failed stop. Dependency-ordering and broader lifecycle integration tests remain part of the Framework suite.

Build/test status must be reported from actual CI or local Maven execution; source commits alone are not verification.
