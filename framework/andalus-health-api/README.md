# Andalus Health API

Portable, dependency-minimal contracts for stable health-component identity, observations and deterministic readiness evaluation.

## Responsibility

This module defines the health vocabulary shared by Framework consumers. It does not probe infrastructure, schedule checks, register components, expose HTTP endpoints, or integrate with a particular runtime.

The production API uses JDK types only. Host runtimes own probe lifecycle, timeouts, scheduling, observation storage, activation configuration, transport projection and security/redaction enforcement.

## Main types

- `HealthComponentId`: validated, stable `namespace:component` identity.
- `HealthComponentDescriptor`: identity, host activation and aggregation policy.
- `HealthProbe`: synchronous, transport-neutral source of an observation.
- `HealthObservation`: immutable status, observation time, expiry and redacted string details.
- `HealthReadinessEvaluator`: pure deterministic evaluator over a supplied descriptor/observation snapshot.
- `HealthReadinessReport` and `HealthComponentEvaluation`: immutable aggregate and per-component explanations.

## Readiness semantics

- Only enabled `REQUIRED` components gate readiness.
- A required component is satisfied only by a fresh `UP` observation.
- Missing, stale, future-dated, `DEGRADED`, `DOWN`, `UNKNOWN`, `UNAVAILABLE` and `NOT_APPLICABLE` required observations fail closed.
- Unknown activation blocks a required component.
- `OPTIONAL` and `DIAGNOSTIC_ONLY` components remain visible but never block.
- `DISABLED` activation or policy is excluded.
- Duplicate descriptor IDs, duplicate observation IDs and observations for undeclared IDs are rejected.
- One caller-supplied evaluation instant is used for all freshness checks.

The evaluator does not call a clock or mutate inputs. Supply a consistent snapshot and one evaluation instant from the host.

## Example

```java
Instant now = clock.instant();

HealthReadinessReport report = HealthReadinessEvaluator.evaluate(
        descriptors,
        latestObservations,
        now);

if (!report.isReady()) {
    // Project the report into the host's readiness endpoint.
}
```

## Legacy status compatibility

The legacy `HEALTHY`, `DEGRADED`, `UNHEALTHY` and `UNKNOWN` values map respectively to `UP`, `DEGRADED`, `DOWN` and `UNKNOWN` through the explicit `LegacyHealthObservationAdapter` in `andalus-observability`. `DEGRADED` is preserved and remains non-ready for a required component.

## Compatibility boundary

The existing `tech.kayys.andalus.health` API in `andalus-observability` remains unchanged. This module uses the distinct package `tech.kayys.andalus.health.api`. Do not map legacy `DEGRADED` status or arbitrary object-valued details without an explicit compatibility policy.

## Tests

The module tests stable ID validation, immutable observations, freshness boundaries, required/optional/diagnostic aggregation, unknown activation, fail-closed behavior and duplicate/undeclared input rejection.
