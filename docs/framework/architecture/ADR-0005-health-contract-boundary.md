# ADR-0005: Health contract boundary

- **Status:** Accepted; initial portable API and deterministic readiness evaluator implemented additively. The Framework legacy-result adapter is implemented; Runtime/MicroProfile adapters remain pending.
- **Date:** 2026-12-19
- **Scope:** Andalus Framework health contracts and observability dependency boundary.

## Context

Framework already defines `HealthCheck`, `HealthRegistry`, `HealthResult`, `HealthStatus`, `ReadinessCheck` and `LivenessCheck` in `andalus-observability`. These are the canonical existing health surface and should be evolved rather than duplicated.

The source package is comparatively plain Java, but the artifact is not a portable contract dependency. Its POM directly depends on `andalus-engine`, `andalus-core`, `andalus-extension`, `andalus-configuration`, `andalus-resilience`, Quarkus Arc, CDI API, MicroProfile Config, Mutiny, Micrometer, OpenTelemetry and SLF4J. Removing Quarkus Arc alone is not sufficient: `DefaultProvenanceStore` uses Quarkus `@DefaultBean` and CDI `@ApplicationScoped`; `AdapterRoutingMetricsCollector` uses CDI, MicroProfile Config and Micrometer.

The health interfaces and value types themselves do not expose Quarkus or MicroProfile types. The only declared Framework artifact consumer found is `andalus-observability-otel`, whose inspected source uses observability for OTel integration and has no observed health-package usage. No Runtime repository references to the artifact or health package were found by repository-scoped search. These findings do not prove absence of unpublished or external consumers.

## Decision

1. Reuse and evolve the existing health package. Do not introduce a parallel registry or duplicate health API.
2. Do not remove Quarkus Arc from `andalus-observability` in isolation and do not move the entire observability module.
3. Keep current health types in place for compatibility while defining a narrow portable contract boundary.
4. The dedicated andalus-health-api artifact is the portable contract boundary. Existing-module review found no semantically suitable, acyclic JDK-only owner.
5. Keep concrete host/process probes and CDI/Quarkus/MicroProfile wiring in implementation/adapter layers. The portable contract must not expose Quarkus, CDI, MicroProfile Health, Mutiny, Micrometer or OpenTelemetry types.
6. Preserve existing HealthCheck.name(), isEnabled(), HealthResult constructor/accessors and current enum values; new identity, activation/policy, observation states, freshness and readiness evaluation are additive. Do not silently adapt legacy DEGRADED or arbitrary object details.

## Consequences

- The current `andalus-observability` artifact remains dependency-heavy until a coordinated split is designed and validated.
- Runtime integration must consume a portable contract and adapt existing MicroProfile Health checks without a second registry.
- API compatibility and external consumer uncertainty must be resolved before moving packages or artifacts.
- The existing dependency audit's DEP-03 and DEP-04 findings remain open; this ADR narrows the health-specific remediation rather than closing those broader issues.

## Implementation gates

1. Inventory all public health package types, imports, constructors, serialized representations, reflection/service-loader/CDI registrations and source/binary consumers across Framework and Runtime.
2. Inspect all dependencies and source/API surfaces of candidate lower-level modules, including `andalus-extension`, `andalus-core` and `andalus-spi`; verify the resolved dependency graph, not just direct POM declarations.
3. Identify external artifact consumers and compatibility obligations where repository/package metadata permits; do not treat code search as proof of zero consumers.
4. Design additive stable component ID, activation, aggregation policy, observation state and freshness types. Keep `name()` and `isEnabled()` semantics intact.
5. Separate Quarkus/CDI implementation classes from portable contracts only after mapping all current consumers and tests.
6. Add contract conformance and compatibility tests, then validate both the Framework reactor and the Andalus Runtime adapter against pinned revisions.

## Non-goals

- No new health registry implementation in this ADR.
- No replacement of MicroProfile Health or raw Quarkus health endpoints.
- No immediate Quarkus dependency removal or broad observability module refactor.
- No assertion that external consumers do not exist.

## Additional API inventory and destination decision (2026-12-19)

The source-level public surface has now been enumerated:

- `HealthCheck`: `name()`, `check() throws Exception`, default `isEnabled()`.
- `HealthRegistry`: registration by name, single/all checks, timeout check, aggregate healthy/ready queries; interface only, with no implementation found.
- `HealthResult`: record components `status`, `message`, `details`, `timestamp`, plus four static factories.
- `HealthStatus`: four existing constants: HEALTHY, DEGRADED, UNHEALTHY, UNKNOWN.
- `ReadinessCheck` and `LivenessCheck`: marker interfaces only.
- Four public concrete probes: connection, disk space, memory and extension. They should not be moved into the portable contract artifact. In particular, the extension probe depends on Framework `Extension`, and currently returns healthy without evaluating extension state.

A repository-scoped source search found no uses of the health package outside its own package and no Framework-module callers of `HealthRegistry`. The Runtime repository search found no package references. This does not establish the absence of external Maven consumers or consumers in unpublished repositories. The separate `andalus-spi` capability-health model is used for capability-provider health and remains a distinct concept.

The candidate review rules out the obvious existing modules on semantic or dependency grounds: `andalus-extension` owns extension/resource descriptors; `andalus-common` depends on `andalus-core`; `andalus-core` pulls `andalus-spi` with Mutiny in public signatures; and `andalus-util` is not a suitable owner for a durable service-health API. `andalus-observability` has the right broad domain but an unsuitable dependency surface for a minimal contract.

**Destination decision:** the dedicated dependency-minimal `andalus-health-api` artifact has been added to the nested Framework reactor after the candidate-module review. It avoids overloading unrelated modules and preserves the existing package and signatures as compatibility surfaces. Reactor inclusion and publication workflow wiring were inspected; the effective POM and resolved dependency graph still require a successful full build before release.

The compatibility inventory also identifies behavior to address in a later implementation review: URL-derived connection names are not stable component IDs; `HealthResult.details` accepts arbitrary object graphs; marker readiness/liveness interfaces have no enforceable aggregation semantics; and the current enum cannot express unavailable or not-applicable observations. These are additive design concerns, not grounds to change existing semantics silently.

## Reactor and publication feasibility

The Maven structure has a root aggregator for the nested `framework` reactor; individual artifacts are children of `framework/andalus-framework-parent`. A dedicated health API belongs in the nested reactor and would inherit the root group/version and GitHub Packages distribution management. CI verifies the full reactor and the publish workflow deploys the full reactor, so adding the module to `framework/pom.xml` makes it part of the regular published artifact set. No per-artifact publication allowlist was found in the inspected workflows.

This makes the dedicated module feasible without a separate repository or top-level aggregator entry. The module is now registered in the nested reactor; the resolved effective POM and dependency tree have not yet been verified because the full CI build is currently blocked during AQLI bootstrap. Before release, validate effective compile dependencies, reactor order, package/publication coordinates and compatibility artifact dependency direction in a successful full build.
## Additive API implementation decision (2026-12-19)

The candidate-module review was extended to the existing API/SPI artifacts. `andalus-security-api`, `andalus-communication-api` and `andalus-inference-api` have minimal compile-time dependency surfaces, but their ownership is respectively security, communication and inference; operational health does not belong in any of those domains. `andalus-runtime-spi` depends on core, agent, tool and provider modules; `andalus-execution-api` depends on communication and security APIs; `andalus-state-api` depends on SPI, extension and execution APIs; `andalus-agent-network-api` depends on communication and security APIs; `andalus-error-spi` exposes Jakarta REST; and the schema modules bring serialization/validation/runtime dependencies. These are not suitable lower-level owners for a cross-cutting health contract.

The Framework now introduces `andalus-health-api` as a separate, additive artifact. Its public package is `tech.kayys.andalus.health.api`, deliberately distinct from the existing compatibility package `tech.kayys.andalus.health`. The new module contains only JDK types in its production signatures and has JUnit as a test-only dependency.

Initial contract types:
- `HealthComponentId`: validated lowercase `namespace:component` stable identity.
- `HealthActivation`: ENABLED, DISABLED, UNKNOWN.
- `HealthAggregationPolicy`: REQUIRED, OPTIONAL, DISABLED, DIAGNOSTIC_ONLY.
- `HealthObservationStatus`: UP, DOWN, UNKNOWN, UNAVAILABLE, NOT_APPLICABLE.
- `HealthComponentDescriptor`: identity plus activation and aggregation policy, kept independent.
- `HealthObservation`: immutable observation, timestamp/expiry and redacted string-only details.
- `HealthProbe`: synchronous, transport-neutral probe SPI; scheduling, timeout and aggregation remain host responsibilities.

The legacy package and its public signatures are unchanged. No legacy adapter is added yet because mapping legacy `DEGRADED` and arbitrary `Map<String,Object>` details into the new observation vocabulary needs an explicit, tested compatibility policy. The new artifact does not introduce a registry implementation or replace MicroProfile Health.

The new module is included in the nested `framework` Maven reactor and therefore participates in the existing full-reactor CI and GitHub Packages publication workflows. The POM has no production dependencies by inspection; the effective POM and resolved dependency tree still require CI verification. The API contract is additive and initial; aggregation evaluation and Runtime/Quarkus adapters are subsequent increments.


## Deterministic readiness evaluation (2026-12-19)

The portable artifact now includes a pure-JDK evaluator over a caller-supplied descriptor set, latest-observation set and one evaluation instant. It performs no probing, scheduling, clock access, registration, I/O or persistence.

Aggregation semantics are deliberately fail-closed and deterministic:

- Only components with REQUIRED policy can block readiness.
- DISABLED policy and DISABLED activation are excluded.
- OPTIONAL and DIAGNOSTIC_ONLY components remain visible but never block readiness.
- An UNKNOWN activation blocks a REQUIRED component; optional/diagnostic unknown activation remains visible and non-blocking.
- A required component blocks when its observation is missing, stale, future-dated, or has any status other than UP. Fresh UP is the only satisfying required observation.
- A single supplied evaluation instant is used for all freshness decisions.
- Duplicate descriptor IDs, duplicate observation IDs and observations for undeclared components are rejected instead of being silently collapsed or ignored.
- Component result order follows descriptor input order; reports and component details are immutable.

HealthReadinessReport exposes aggregate READY/NOT_READY and a per-component explanation. HealthEvaluationState describes observation/evaluation state while blocksReadiness independently communicates policy impact; this prevents optional unhealthy observations from being mistaken for aggregate failures.

The API-surface inventory now lists andalus-health-api as a candidate public API module. Candidate classification is intentional: public compatibility/release policy and downstream Runtime adapter conformance remain open. The full Framework CI build is currently blocked before Maven by AQLI's unresolved com.google.ai.edge.litertlm:litertlm-jvm:0.20.2 dependency; the targeted health contract check passed, but the complete reactor has not yet been validated.


## Legacy result compatibility adapter (2026-12-19)

The first additive bridge is implemented in `andalus-observability` as `LegacyHealthObservationAdapter`. The observability artifact now depends inward on `andalus-health-api`; the portable API has no dependency on the legacy artifact, so the dependency direction remains acyclic.

The mapping is explicit and loss-aware:

| Legacy `HealthStatus` | Portable `HealthObservationStatus` |
| --- | --- |
| `HEALTHY` | `UP` |
| `DEGRADED` | `DEGRADED` |
| `UNHEALTHY` | `DOWN` |
| `UNKNOWN` | `UNKNOWN` |

`DEGRADED` is not collapsed into `UP` or `DOWN`; the readiness evaluator treats every required status other than `UP` as not ready. The legacy enum and `HealthResult` record remain unchanged.

The adapter requires the caller to provide a `HealthComponentDescriptor` (stable ID, activation and aggregation policy), a positive maximum age, a message sanitizer and a details sanitizer. It does not derive identity from `HealthCheck.name()`, infer activation from `isEnabled()`, choose required/optional policy, or stringify arbitrary `Map<String,Object>` values. The details sanitizer receives an unmodifiable top-level view and must return a redacted, string-only map; the message sanitizer is mandatory as well. A null message is normalized to an empty string before sanitization. Legacy epoch-millisecond timestamps become `Instant`; expiry is derived from the caller's maximum age.

The host remains responsible for reconciling `HealthCheck.isEnabled()` with descriptor activation and for choosing aggregation policy. This separation avoids turning a legacy convenience method into a new stable identity or policy contract.

Tests cover all four status mappings, explicit descriptor identity, freshness derivation, message/details sanitization, arbitrary object filtering, and the required-DEGRADED-not-ready behavior. The complete reactor and downstream Runtime remain subject to CI validation.
