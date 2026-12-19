# ADR: Readiness identity and capability contract

- **Status:** Accepted as the target architecture; implementation pending Framework contract review.
- **Date:** 2026-12-19
- **Scope:** Andalus Framework and Runtime readiness aggregation.

## Context

The Runtime source inventory contains multiple MicroProfile Health checks with different lifecycle and capability semantics. Response names are not stable component identities: the feedback-evidence check changes its name between UP and DOWN. Memory Runtime exposes combined database/Redis and individual database/Redis checks, so naïve aggregation double-counts the same dependencies. Some checks are diagnostic by design and remain UP while reporting queue pressure, dropped events, lease counters or recovery backlog. Optional capabilities can also appear DOWN when their beans or backing services are absent.

Runtime Core and Memory Runtime are separate modules; Memory Runtime does not depend on Runtime Core. Runtime Core declares Quarkus SmallRye Health directly, while Memory Runtime uses MicroProfile Health source types without declaring that extension directly in its own POM. A Runtime-only policy type would either force an undesirable module dependency or leave Memory Runtime outside the contract.

## Decision

Stable readiness identity and capability policy are framework-neutral contracts. Framework owns immutable descriptors and policy/value types. Runtime owns MicroProfile Health discovery and mapping. The host owns capability activation and product-specific profiles. REST, gRPC and CLI are projections of one application result.

## Contract

### Separate dimensions

- **Activation:** ENABLED, DISABLED, UNKNOWN.
- **Aggregation policy:** REQUIRED, OPTIONAL, DISABLED, DIAGNOSTIC_ONLY.
- **Observation:** UP, DOWN, UNKNOWN, UNAVAILABLE, NOT_APPLICABLE.
- **Freshness:** collection timestamp plus explicit validity policy; stale observations become UNKNOWN or UNAVAILABLE, never indefinitely healthy.

REQUIRED blocks aggregate readiness when enabled and DOWN, UNKNOWN or UNAVAILABLE. OPTIONAL is reported but non-blocking. DISABLED is explicitly excluded and represented as NOT_APPLICABLE, not UP. DIAGNOSTIC_ONLY never changes the readiness decision. An enabled required component with no registered/collectable observation is UNAVAILABLE and fails closed. UNKNOWN activation must not silently disable a required component.

### Stable identity

Use namespaced IDs declared by neutral descriptors (for example andalus.execution.checkpoint-store). Never derive IDs from Java class names, CDI bean names or HealthCheckResponse names. Keep response names as adapter mapping metadata; multiple response names may map to one stable component. A raw observation cannot be counted more than once.

### Overlapping and diagnostic observations

- Feedback-evidence UP/DOWN response names map to one stable component ID.
- Memory Runtime's combined DB+Redis probe is an aggregate diagnostic over database and Redis, not a third independent capability.
- Lease renewal counters, observability queue/drop counters and ANP backlog/dead-letter counts remain diagnostic unless explicit future policy changes their aggregation role.
- Do not add a second manually maintained health registry or duplicate the probes themselves.

### Ownership

1. **Framework:** immutable descriptors, stable IDs, activation/policy/observation values, freshness metadata and deterministic aggregation primitives. No CDI, Quarkus, MicroProfile Health, transport or persistence dependencies.
2. **Runtime:** MicroProfile Health discovery/execution, source-name mapping, CDI/Quarkus lifecycle, safe metadata/redaction and host configuration binding.
3. **Host/application:** capability activation, required-vs-optional choices and product-specific profiles.
4. **REST/gRPC/CLI:** transport and presentation only; no independent policy or registry.

### Security and tenancy

Operational health is global deployment state by default, not tenant readiness. Tenant-specific readiness requires explicit authenticated tenant context and authorization. Never expose global infrastructure details through tenant-facing endpoints. Use bounded reason codes and safe metadata; do not return exception messages, SQL, connection strings, endpoint addresses, credentials or stack traces.

## Consequences

- Framework must be inspected for an existing neutral readiness contract before adding types. If none exists, add and test the contract in Framework first.
- Runtime must map every current source check once and declare aggregate/diagnostic relationships.
- Memory Runtime's MicroProfile Health dependency closure must be verified explicitly; do not rely on accidental transitive dependencies.
- Existing raw MicroProfile Health endpoints and historical CLI golden fixtures remain unchanged in the first implementation phase.
- Aggregate REST/gRPC/CLI compatibility is a separate adapter migration requiring parity fixtures.

## Implementation gates

1. Inspect Framework contract packages and module graph; add the smallest missing neutral contract there only if necessary.
2. Define descriptors and validate unique IDs, unique source ownership and intentional aggregate mappings.
3. Implement the Runtime adapter over registered MicroProfile Health results without a parallel registry or duplicated probes.
4. Test required/optional/disabled/diagnostic policy, missing and ambiguous observations, status-dependent names, overlapping memory probes, stale observations, redaction and transport parity.
5. Implement aggregate endpoints only after those tests and compatibility fixtures pass.

**Evidence:** current Runtime source inventory and POM inspection documented in PLATFORM_REST_GRPC_API_OWNERSHIP.md (2026-12-18/19).


## Follow-up: existing Framework health abstraction (2026-12-19)

The Framework audit found an existing initial health contract in `andalus-observability`: `HealthCheck`, `HealthRegistry`, `HealthResult`, `HealthStatus`, `ReadinessCheck` and `LivenessCheck`. It is incomplete for this ADR but is the canonical starting point. `HealthRegistry` has no implementation and no in-repository consumers were found by repository-scoped search. The existing model uses `name()` and boolean `isEnabled()`, and its result enum has only HEALTHY, DEGRADED, UNHEALTHY and UNKNOWN. It does not express stable component identity, distinct activation and aggregation policy, UNAVAILABLE/NOT_APPLICABLE, or freshness.

The module POM directly declares Quarkus Arc and other runtime-oriented dependencies. The health package itself does not expose Quarkus or MicroProfile types, but the module must not be called dependency-neutral until its dependency graph is reviewed. Execution-scoped HealthSnapshot/ExecutionHealth and A2UI HTTP readiness projections are separate concepts and are not substitutes for platform readiness.

**Implementation correction:** evolve the existing `andalus-observability` health package additively after auditing its consumers and compatibility obligations. Do not add a second registry or a duplicate health package. Determine whether the module can be made dependency-neutral by moving Quarkus-specific implementation dependencies out, or whether the existing public contract belongs in an already suitable neutral API module. Do not create a new module without dependency-graph evidence. Preserve existing HealthCheck.name() and isEnabled() semantics; do not overload them as the new stable ID or policy. Keep MicroProfile Health and Quarkus types out of Framework public signatures. Runtime separately implements the adapter because no HealthRegistry implementation is currently present.

**Evidence:** [Framework HealthRegistry](https://github.com/andalus-ai/andalus-framework/blob/main/framework/andalus-observability/src/main/java/tech/kayys/andalus/health/HealthRegistry.java), [HealthCheck](https://github.com/andalus-ai/andalus-framework/blob/main/framework/andalus-observability/src/main/java/tech/kayys/andalus/health/HealthCheck.java), [HealthResult](https://github.com/andalus-ai/andalus-framework/blob/main/framework/andalus-observability/src/main/java/tech/kayys/andalus/health/HealthResult.java), [andalus-observability POM](https://github.com/andalus-ai/andalus-framework/blob/main/framework/andalus-observability/pom.xml).
