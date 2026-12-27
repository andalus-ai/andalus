# Runtime health probe composition

**Status:** implementation boundary and migration inventory for the portable Framework health contract.  
**Last reviewed:** 2026-12-24.

## Ownership

- `andalus-health-api` owns stable component IDs, descriptors, probe contracts, immutable observations and deterministic readiness evaluation.
- Runtime Core owns CDI discovery, probe invocation, failure containment and the evaluation clock.
- A consuming host owns which probes are registered and each descriptor's activation and aggregation policy.
- REST, gRPC and CLI must consume the same `HealthReadinessReport`; they must not run probes or make readiness decisions independently.

## Runtime bridge

`RuntimeHealthReadinessService` discovers CDI beans implementing `HealthProbe`. It snapshots their descriptors and rejects duplicate component IDs before executing any probe. Disabled components and components with unknown activation are not executed. Unknown activation remains fail-closed for required components in the Framework evaluator.

Probe exceptions, null results and mismatched observation IDs become `UNAVAILABLE` observations with a bounded TTL. Exception messages and arbitrary diagnostic objects are never copied into the public observation. Probe implementations must perform bounded work; this bridge deliberately does not create an executor or impose a second timeout policy.

An empty probe set throws `IllegalStateException`. It is an uninitialized readiness source, not evidence that the runtime is ready.

## Explicit MicroProfile Health migrations

Each migration below adds the portable Framework `HealthProbe` contract while preserving the existing MicroProfile health producer/check. Hosts must register the portable probe once; they must not independently aggregate overlapping legacy checks as additional components.

### PostgreSQL execution checkpoint store

`PostgresExecutionCheckpointReadinessCheck` implements both MicroProfile `HealthCheck` and Framework `HealthProbe`. The portable probe invokes the same read-only schema verification and publishes a separate, redacted observation.

- Stable identity: `andalus.runtime:execution-checkpoint-store`.
- Activation: `ENABLED` only when the build-time property `andalus.execution.checkpoint-store=postgres` includes the bean.
- Aggregation: `REQUIRED`, because this explicit profile selects PostgreSQL as the execution checkpoint backend.
- Freshness: 15 seconds; the observation exposes only the backend and schema availability.
- Failure: the observation is `DOWN` with a generic message; SQL, endpoint, exception and connection details are not published.

### Optional distributed agent registration

`AgentRuntimeRegistrationReadiness` implements Framework `HealthProbe` while retaining its existing MicroProfile readiness producer method.

- Stable identity: `andalus.runtime:agent-registration`.
- Activation: `DISABLED` while the state is `NOT_CONFIGURED`; `ENABLED` after registration enters `STARTING` and remains enabled through `READY`, `DEGRADED` and `STOPPED`.
- Aggregation: `OPTIONAL`. Distributed agent registration is an opt-in capability and must not make a host unready when it is unused or degraded.
- Observation: `READY` maps to `UP`, `DEGRADED` to `DEGRADED`, and `STARTING`/`STOPPED` to `DOWN`. Only the lifecycle state is exposed; freshness is 30 seconds.
- Compatibility: the existing MicroProfile check continues to report `UP` for `NOT_CONFIGURED`, and reports `DOWN` for starting, degraded or stopped states.

Do not promote this component to `REQUIRED` without a host-level decision that distributed registration is mandatory for that deployment.

### ANP key-rotation recovery

`AnpKeyRotationRecoveryHealthCheck` implements Framework `HealthProbe` while retaining its existing MicroProfile readiness producer.

- Stable identity: `andalus.runtime:anp-key-rotation-recovery`.
- Activation and aggregation: `ENABLED` and `REQUIRED`. A successful read of the durable recovery queue is required so the runtime can observe recovery state safely.
- Backlog semantics: pending, due, leased, dead-lettered and oldest-pending threshold conditions remain diagnostic alerts. A readable queue reports `UP` even when alerts are present; this avoids removing healthy runtime instances without remediating operator-owned recovery work.
- Failure semantics: queue read failures propagate to Runtime Core, which publishes a sanitized `UNAVAILABLE` observation. Because the component is `REQUIRED`, unavailable observations block aggregate readiness.
- Freshness: 30 seconds. Only numeric counters, age/threshold values and boolean alert indicators are exposed; key material, actor/DID identifiers, operation IDs, SQL and exception messages are never published.
- Compatibility: the existing MicroProfile response name, status and data keys are unchanged.

The `andalus.anp.rotation.health.oldest-pending-threshold` setting defaults to `PT15M` and must remain positive.

### Observability publisher

`ObservabilityPublisherHealthCheck` implements Framework `HealthProbe` while preserving its existing MicroProfile readiness response.

- Stable identity: `andalus.runtime:observability-publisher`.
- Activation: `DISABLED` when no unambiguous publisher bean is configured; otherwise `ENABLED`.
- Aggregation: `DIAGNOSTIC_ONLY`. Publisher queue saturation, drops, delivery failures or a stopped worker must not make the runtime unready; removing runtime instances would increase backpressure and cannot repair the publisher.
- Observation: for the bounded async implementation, exposes worker liveness, queue size/capacity/utilization and accepted/delivered/dropped/failure counters. Other configured publisher implementations are reported as configured without exposing implementation class names.
- Freshness: 15 seconds.
- Compatibility: the existing MicroProfile check name, status rules and data keys remain unchanged.

### Memory required dependencies

`MemoryServiceHealthCheck` exposes one portable `HealthProbe` for the Memory runtime's required PostgreSQL and Redis dependencies.

- Stable identity: `andalus.memory:required-dependencies`.
- Activation and aggregation: `ENABLED` and `REQUIRED`. The current Memory runtime check always requires both dependencies; no optional-backend/profile configuration exists in this health-check contract.
- Composition: the single observation is `UP` only after both bounded dependency checks succeed. A failure propagates to Runtime Core, which emits a sanitized `UNAVAILABLE` observation. Do not register the combined readiness plus separate PostgreSQL and Redis legacy checks as three required portable components.
- Freshness: 15 seconds. Only dependency availability labels are exposed.
- Compatibility: the existing MicroProfile liveness, combined readiness, database and Redis check names and response behavior are retained. Hosts must register only this aggregate portable probe for Memory readiness.

A future deployment profile that makes either backend optional must define its activation policy explicitly before changing this required aggregate.

### Execution lease heartbeat diagnostics

`ExecutionLeaseHealthProbe` exposes the existing `ExecutionLeaseMetricsObserver` through the portable Framework health contract without changing the legacy MicroProfile readiness check.

- Stable identity: `andalus.runtime:execution-lease-heartbeats`.
- Activation and aggregation: `ENABLED` and `DIAGNOSTIC_ONLY`. It is visible in aggregate diagnostics but never blocks runtime readiness.
- Opt-in semantics: an execution that has not emitted a lease renewal is not considered unhealthy. The empty heartbeat set is reported as `UP`, including when bounded work has acquired a lease but does not need to renew it.
- Staleness: once a heartbeat has been observed, age beyond the 60-second threshold is reported as `DEGRADED`, not `DOWN`. Ownership-loss and renewal outcome counters remain diagnostic signals.
- Freshness: 15 seconds. Details contain only aggregate counts, heartbeat presence/age and the configured stale threshold; execution IDs and fencing generations are never exposed.
- Compatibility: the existing `ExecutionLeaseHealthCheck` MicroProfile response remains unchanged.

Do not promote this component to `REQUIRED` based only on the presence of a lease observer. A future required policy needs an explicit worker opt-in/participation contract and host-level semantics for when lease heartbeats are mandatory.

## Remaining health-surface decisions

| Surface | Current behavior | Decision |
|---|---|---|
| Memory legacy readiness endpoints | Combined readiness probes PostgreSQL and Redis; separate `database` and `redis` checks probe those dependencies again. Liveness is a local process signal. | Preserve legacy endpoint names for compatibility. At the portable aggregation boundary, register only `andalus.memory:required-dependencies`; do not multiply dependency checks. Keep liveness separate from readiness. |
| AQLI CLI socket helper | Startup TCP polling utility; it is neither a MicroProfile health check nor the actual gRPC health protocol. | Keep it as a bounded startup utility. Do not reuse its blocking wait loop as runtime readiness. |
| REST, gRPC and CLI report integration | The portable report is defined by Framework health API and evaluated by Runtime Core. | All public surfaces must consume the same `HealthReadinessReport`. Independent per-surface probes or policy decisions would produce inconsistent readiness. This integration remains a separate API ownership/migration task. |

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

## Validation coverage

Unit tests cover Runtime bridge aggregation and failure containment; PostgreSQL checkpoint legacy status behavior and required portable observation; optional agent-registration activation/state mapping and legacy response behavior; ANP key-rotation recovery descriptor identity, freshness, alert reporting and diagnostic redaction; observability publisher activation and diagnostics; Memory's single required dependency aggregate with legacy MicroProfile response compatibility; and execution-lease descriptor policy, no-heartbeat semantics, fresh/stale heartbeat transitions and identifier redaction.

Repository CI status is tracked independently from these unit-test coverage statements. A merged probe change or a successful focused test does not imply the full multi-repository build is green.
