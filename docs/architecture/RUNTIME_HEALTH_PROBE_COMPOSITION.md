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

The component's optional policy is intentional. It remains visible to aggregate diagnostics when activated but cannot block readiness; it must not be promoted to `REQUIRED` without a host-level decision that distributed registration is mandatory for that deployment.

## ANP key-rotation recovery migration

`AnpKeyRotationRecoveryHealthCheck` now implements Framework `HealthProbe` while retaining its existing MicroProfile readiness producer.

- Stable identity: `andalus.runtime:anp-key-rotation-recovery`.
- Activation and aggregation: `ENABLED` and `REQUIRED`. A successful read of the durable recovery queue is required so the runtime can observe recovery state safely.
- Backlog semantics: pending, due, leased, dead-lettered and oldest-pending threshold conditions remain diagnostic alerts. A readable queue reports `UP` even when those alerts are present; this avoids removing healthy runtime instances without remediating operator-owned recovery work.
- Failure semantics: queue read failures propagate to the Runtime bridge, which publishes a sanitized `UNAVAILABLE` observation. Because the component is REQUIRED, an unavailable observation blocks aggregate readiness.
- Freshness: 30 seconds. Only numeric counters, age/threshold values and boolean alert indicators are exposed; key material, actor/DID identifiers, operation IDs, SQL and exception messages are never published.
- Compatibility: the existing MicroProfile response name, status and data keys are unchanged.

The `andalus.anp.rotation.health.oldest-pending-threshold` setting defaults to `PT15M` and must remain positive.

## Observability publisher migration

`ObservabilityPublisherHealthCheck` now implements Framework `HealthProbe` while preserving its existing MicroProfile readiness response.

- Stable identity: `andalus.runtime:observability-publisher`.
- Activation: `DISABLED` when no unambiguous publisher bean is configured; otherwise `ENABLED`.
- Aggregation: `DIAGNOSTIC_ONLY`. Publisher queue saturation, drops, delivery failures or a stopped worker must not make the runtime unready; removing runtime instances would increase backpressure and cannot repair the publisher.
- Observation: for the bounded async implementation, exposes worker liveness, queue size/capacity/utilization and accepted/delivered/dropped/failure counters. Other configured publisher implementations are reported as configured without exposing implementation class names.
- Freshness: 15 seconds.
- Compatibility: the existing MicroProfile check name, status rules and data keys remain unchanged.

## Memory service aggregate migration

`MemoryServiceHealthCheck` now implements one portable `HealthProbe` for the Memory runtime's required PostgreSQL and Redis dependencies.

- Stable identity: `andalus.memory:required-dependencies`.
- Activation and aggregation: `ENABLED` and `REQUIRED`. The current Memory runtime check always requires both dependencies; no optional-backend/profile configuration exists in this health-check contract.
- Composition: the single observation is `UP` only after both bounded dependency checks succeed. A failure propagates to Runtime Core, which emits a sanitized `UNAVAILABLE` observation. This avoids registering the combined readiness plus separate PostgreSQL and Redis legacy checks as three REQUIRED components.
- Freshness: 15 seconds. Only dependency availability labels are exposed.
- Compatibility: the existing MicroProfile liveness, combined readiness, database and Redis check names and response behavior are retained unchanged. The legacy checks remain available as separate endpoints, but hosts must register only this aggregate portable probe for Memory readiness.

The legacy individual MicroProfile checks are intentionally not converted into additional portable probes. A future deployment profile that makes either backend optional must define its activation policy explicitly before changing this REQUIRED aggregate.

## Execution lease heartbeat diagnostic migration

`ExecutionLeaseHealthProbe` exposes the existing `ExecutionLeaseMetricsObserver` through the portable Framework health contract without changing the legacy MicroProfile readiness check.

- Stable identity: `andalus.runtime:execution-lease-heartbeats`.
- Activation and aggregation: `ENABLED` and `DIAGNOSTIC_ONLY`. This component is visible in aggregate diagnostics but never blocks runtime readiness.
- Opt-in semantics: an execution that has not emitted a lease renewal is not considered unhealthy. The observer's empty heartbeat set is therefore reported as `UP`, including when bounded work has acquired a lease but does not need to renew it.
- Staleness: once a heartbeat has been observed, age beyond the existing 60-second threshold is reported as `DEGRADED`, not `DOWN`. Ownership-loss and renewal outcome counters remain diagnostic signals.
- Freshness: 15 seconds. Details contain only aggregate counts, heartbeat presence/age and the configured stale threshold; execution IDs and fencing generations are never exposed.
- Compatibility: the existing `ExecutionLeaseHealthCheck` MicroProfile response remains unchanged.

Do not promote this component to `REQUIRED` based only on the presence of a lease observer. A future required policy needs an explicit worker opt-in/participation contract and host-level semantics for when lease heartbeats are mandatory.

## Remaining MicroProfile check audit

The remaining checks are not all candidates for one-to-one REQUIRED migration.

| Check | Current behavior | Aggregation decision |
|---|---|---|
| Execution lease heartbeats | Uses `ExecutionLeaseMetricsObserver` to report active leases, heartbeat age, renewal outcomes and ownership losses. No tracked heartbeat is considered fresh, so bounded work without lease renewals is not unhealthy. | Candidate for `DIAGNOSTIC_ONLY` initially. A REQUIRED policy needs an explicit host contract defining when heartbeat participation is mandatory and how a worker opts in. |
| AQLI CLI socket helper | Startup TCP polling utility, not a MicroProfile check nor the actual gRPC health protocol. | Keep as startup utility; do not reuse as runtime readiness. |

## Observability publisher migration

`ObservabilityPublisherHealthCheck` now implements Framework `HealthProbe` while preserving its existing MicroProfile readiness response.

- Stable identity: `andalus.runtime:observability-publisher`.
- Activation: `DISABLED` when no unambiguous publisher bean is configured; otherwise `ENABLED`.
- Aggregation: `DIAGNOSTIC_ONLY`. Publisher queue saturation, drops, delivery failures or a stopped worker must not make the runtime unready; removing runtime instances would increase backpressure and cannot repair the publisher.
- Observation: for the bounded async implementation, exposes worker liveness, queue size/capacity/utilization and accepted/delivered/dropped/failure counters. Other configured publisher implementations are reported as configured without exposing implementation class names.
- Freshness: 15 seconds.
- Compatibility: the existing MicroProfile check name, status rules and data keys remain unchanged.

## Remaining MicroProfile check audit

The remaining checks are not all candidates for one-to-one REQUIRED migration. Their overlap and activation semantics must be resolved first.

| Check | Current behavior | Aggregation decision |
|---|---|---|
| Memory service | Combined readiness probes PostgreSQL and Redis; separate `database` and `redis` readiness checks probe the same dependencies again. Liveness is a local always-UP process signal. | Do not register the combined and individual checks as separate REQUIRED probes. Choose one host-owned aggregate or expose individual dependency probes and remove duplicate aggregate registration at the host integration boundary. Keep liveness separate from readiness. |
| Execution lease heartbeats | Uses `ExecutionLeaseMetricsObserver` to report active leases, heartbeat age, renewal outcomes and ownership losses. No tracked heartbeat is considered fresh, so bounded work without lease renewals is not unhealthy. | Candidate for `DIAGNOSTIC_ONLY` initially. A REQUIRED policy needs an explicit host contract defining when heartbeat participation is mandatory and how a worker opts in. |
| Observability publisher | Reports worker liveness and asynchronous queue/delivery metrics; publisher is optional and unconfigured is UP. | Migrated above as `DIAGNOSTIC_ONLY`; it is an operational signal, not an application dependency. |
| AQLI CLI socket helper | A CLI bootstrap utility that polls TCP reachability; it is not a MicroProfile health check and does not prove the AQLI gRPC service is healthy. | Keep as a bounded startup utility only; do not register it as a runtime readiness probe or reuse its blocking wait loop in health endpoints. |

The Memory service's three readiness methods can execute up to three dependency probes for one health endpoint scrape. That duplication is already present in the MicroProfile surface; this health-probe migration must not multiply it further. A separate change should choose a single ownership model and preserve the existing external check names until a deliberate compatibility migration is approved.

## Extension guidance

Each runtime capability that should contribute to aggregate readiness must provide a CDI bean implementing `HealthProbe` with:
- a stable namespaced `HealthComponentId`;
- explicit host activation and aggregation policy in its descriptor;
- a bounded observation with a freshness expiry;
- only allowlisted, redacted string details.

Do not automatically adapt every MicroProfile Health check. Migrate each check explicitly, once, with documented aggregate-versus-diagnostic semantics.

## Configuration

- `andalus.health.failure-observation-ttl` controls the freshness window for synthetic `UNAVAILABLE` observations created when a probe throws or returns an invalid result. It defaults to 30 seconds and must be positive.
- `andalus.execution.checkpoint-store=postgres` enables the PostgreSQL checkpoint store and its required readiness component at build time.
- `andalus.anp.rotation.health.oldest-pending-threshold` controls the diagnostic oldest-pending alert threshold; it defaults to `PT15M`.

## Validation

Unit tests cover bridge aggregation and failure containment, the PostgreSQL checkpoint check's existing MicroProfile status behavior and required portable observation, optional agent-registration activation/state mapping while preserving its MicroProfile response behavior, ANP key-rotation recovery descriptor identity, freshness, alert reporting and diagnostic redaction, observability publisher activation and diagnostics, and Memory's single required dependency aggregate while preserving all legacy MicroProfile response contracts.
