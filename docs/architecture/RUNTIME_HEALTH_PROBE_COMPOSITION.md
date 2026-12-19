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

## First explicit MicroProfile Health migration

`PostgresExecutionCheckpointReadinessCheck` now implements both MicroProfile `HealthCheck` and Framework `HealthProbe`. The existing `call()` endpoint behavior is retained; the portable probe invokes the same read-only schema verification and publishes a separate, redacted observation.

- Stable identity: `andalus.runtime:execution-checkpoint-store`.
- Activation: `ENABLED` only when the build-time property `andalus.execution.checkpoint-store=postgres` includes the bean.
- Aggregation: `REQUIRED`, because this explicit profile selects PostgreSQL as the execution checkpoint backend.
- Freshness: 15 seconds; the observation exposes only the backend and schema availability.
- Failure: the observation is `DOWN` with a generic message; SQL, endpoint, exception and connection details are not published.

This is an intentional one-to-one migration. Other MicroProfile checks remain unchanged until their overlap, activation and aggregation semantics are audited. In particular, do not separately aggregate component checks already represented by a combined probe.

## Optional distributed-registration migration

`AgentRuntimeRegistrationReadiness` now implements Framework `HealthProbe` while retaining its existing MicroProfile readiness producer method.

- Stable identity: `andalus.runtime:agent-registration`.
- Activation: `DISABLED` while the state is `NOT_CONFIGURED`; `ENABLED` after registration enters `STARTING` and remains enabled through `READY`, `DEGRADED` and `STOPPED`.
- Aggregation: `OPTIONAL`. Distributed agent registration is an opt-in capability and must not make a host unready when it is not used or when the optional registration subsystem is degraded.
- Observation: `READY` maps to `UP`, `DEGRADED` to `DEGRADED`, and `STARTING`/`STOPPED` to `DOWN`. The observation contains only the lifecycle state and expires after 30 seconds.
- Compatibility: the existing MicroProfile check continues to report `UP` for `NOT_CONFIGURED`, and reports `DOWN` for starting, degraded or stopped states.

The component's optional policy is intentional. It remains visible to aggregate diagnostics when activated but cannot block readiness; it must not be promoted to REQUIRED without a host-level decision that distributed registration is mandatory for that deployment.

## Extension guidance

Each runtime capability that should contribute to aggregate readiness must provide a CDI bean implementing `HealthProbe` with:
- a stable namespaced `HealthComponentId`;
- explicit host activation and aggregation policy in its descriptor;
- a bounded observation with a freshness expiry;
- only allowlisted, redacted string details.

Do not automatically adapt every MicroProfile Health check. Some existing checks overlap (for example, a combined memory database/Redis probe and the individual database/Redis probes), and their activation policy is not derivable safely from response names. Migrate each check explicitly, once, with documented aggregate-versus-diagnostic semantics.

## Configuration

- `andalus.health.failure-observation-ttl` controls the freshness window for synthetic `UNAVAILABLE` observations created when a probe throws or returns an invalid result. It defaults to 30 seconds and must be positive.
- `andalus.execution.checkpoint-store=postgres` enables the PostgreSQL checkpoint store and its required readiness component at build time.

## Validation

Unit tests cover bridge aggregation and failure containment, the PostgreSQL checkpoint check's existing MicroProfile status behavior and required portable observation, and optional agent-registration activation/state mapping while preserving its MicroProfile response behavior.
