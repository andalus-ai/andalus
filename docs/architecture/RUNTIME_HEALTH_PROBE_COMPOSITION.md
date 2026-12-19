# Runtime health probe composition

**Status:** implementation boundary for the portable Framework health contract.  
**Date:** 2026-12-19.

## Ownership

- `andalus-health-api` owns stable component IDs, descriptors, probe contracts, immutable observations and deterministic readiness evaluation.
- Runtime Core owns CDI discovery, probe invocation, failure containment and the evaluation clock.
- A consuming host owns which probes are registered and each descriptor's activation and aggregation policy.
- REST, gRPC and CLI must consume the same `HealthReadinessReport`; they must not run probes or make readiness decisions independently.

## Runtime bridge

`RuntimeHealthReadinessService` discovers CDI beans implementing `HealthProbe`. It snapshots their descriptors and rejects duplicate component IDs before executing any probe. Disabled components and components with unknown activation are not executed. Unknown activation remains fail-closed for required components in the Framework evaluator.

Probe exceptions, null results and mismatched observation IDs become `UNAVAILABLE` observations with a bounded TTL. Exception messages and arbitrary diagnostic objects are never copied into the public observation. Probe implementations must perform bounded work; this bridge deliberately does not create an executor or impose a second timeout policy.

An empty probe set throws `IllegalStateException`. It is an uninitialized readiness source, not evidence that the runtime is ready.

## Extension guidance

Each runtime capability that should contribute to aggregate readiness must provide a CDI bean implementing `HealthProbe` with:
- a stable namespaced `HealthComponentId`;
- explicit host activation and aggregation policy in its descriptor;
- a bounded observation with a freshness expiry;
- only allowlisted, redacted string details.

Do not automatically adapt every MicroProfile Health check. Some existing checks overlap (for example, a combined memory database/Redis probe and the individual database/Redis probes), and their activation policy is not derivable safely from response names. Migrate each check explicitly, once, with documented aggregate-versus-diagnostic semantics.

## Configuration

`andalus.health.failure-observation-ttl` controls the freshness window for synthetic `UNAVAILABLE` observations created when a probe throws or returns an invalid result. It defaults to 30 seconds and must be positive.

## Validation

Unit tests cover successful aggregation, optional failure behavior, safe exception containment, disabled/unknown activation, duplicate identities, mismatched observation identity and empty registry handling.
