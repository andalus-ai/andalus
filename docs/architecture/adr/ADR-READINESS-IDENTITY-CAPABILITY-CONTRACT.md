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


## Runtime source audit: MicroProfile Health adapter constraints (2026-12-19)

A direct source/POM inspection of the current main tree confirms the following implementation constraints. This is an audit update only; it does not change health behavior.

### Current source behavior verified

- `AgentRuntimeRegistrationReadiness` is an `@ApplicationScoped` CDI bean whose `@Readiness` method returns a `HealthCheck`. Its state machine is `NOT_CONFIGURED`, `STARTING`, `READY`, `DEGRADED`, `STOPPED`; only `NOT_CONFIGURED` and `READY` report UP. The check is registered even when distributed registration is not configured, and its current response name is `agent-runtime-registration`.
- `PostgresExecutionCheckpointReadinessCheck` is a class-level `@Readiness` `HealthCheck`, gated by `@IfBuildProperty(name = "andalus.execution.checkpoint-store", stringValue = "postgres")`. It verifies schema through the store and emits bounded reason codes rather than exception text.
- `FeedbackEvidenceReadinessCheck` is an unconditional class-level `@Readiness` check. It resolves a `DataSource` through CDI and verifies the admitted-feedback ledger schema. Its UP response name is `feedback-admitted-ledger`, while its DOWN response name is `feedback-evidence-store`; the source identity is therefore state-dependent. It emits bounded reason codes.
- `ShadowEvaluationTrustReadinessCheck` is an unconditional class-level `@Readiness` check. It requires exactly one datasource, verifier, public-key resolver, byte-only artifact resolver and execution boundary; it rejects isolation levels other than CONTAINER or MICRO_VM and verifies the trust-registry schema. Its response name is stable and its failure reasons are bounded.
- `MemoryServiceHealthCheck` contributes one `@Liveness` check and three `@Readiness` checks: a combined database+Redis check, plus separate database and Redis checks. The combined and individual checks execute overlapping dependency probes. The checks synchronously block with `await().indefinitely()`; failure paths expose `e.getMessage()` in health response data. This violates the target bounded-diagnostic policy and risks leaking infrastructure details. The memory POM must also be checked for an explicit SmallRye/MicroProfile Health dependency rather than relying on an incidental transitive API.
- `andalus-runtime-core` declares `quarkus-smallrye-health` directly and contains Quarkus/MicroProfile health integration. The separate `andalus-runtime` module also declares `quarkus-smallrye-health`. The source tree therefore has more than one Quarkus-facing runtime composition area; the adapter must be placed at the actual application composition boundary, not copied into each module.

### Integration rules

1. Consume the existing SmallRye/MicroProfile Health registry/result source once. Do not create another CDI scanner, `HealthRegistry`, scheduled probe loop or duplicate database/network checks.
2. Keep the native `/q/health/ready`, `/q/health/live` and existing SmallRye response shape/status semantics unchanged in the first integration increment. The portable aggregate is a separate projection until explicit parity and migration tests prove otherwise.
3. Use a source-name alias table only as adapter metadata. Map both feedback response names to one stable component ID; reject unknown/ambiguous aliases rather than silently dropping or double-counting them.
4. Supply activation and REQUIRED/OPTIONAL/DIAGNOSTIC_ONLY policy from host-owned capability configuration. Do not infer optionality from CDI Instance absence, `@IfBuildProperty` absence, or a check's UP response. The PostgreSQL build-property gate is evidence of one explicit gate; feedback and shadow evaluation currently lack equivalent gates.
5. Do not translate MicroProfile Health DOWN into DEGRADED merely because a legacy source uses a degraded state. Preserve the source's observable state; the portable evaluator's policy remains responsible for whether a non-UP required observation blocks readiness.
6. Sanitize at the Runtime adapter boundary and separately fix the Memory Runtime raw exception-message exposure. A portable adapter must not assume every producer already redacts its response data.
7. Avoid synchronously rerunning probes while adapting results. Preserve source collection timing and add explicit collection freshness only where the source API provides a trustworthy timestamp; otherwise the Runtime collector must own one bounded collection instant and timeout policy.

### Required implementation sequence

- First, make Memory Runtime diagnostics bounded and remove overlapping readiness contributions only through a compatibility-tested decision; do not silently alter native readiness.
- Add an explicit host capability/activation configuration model for feedback evidence and shadow evaluation.
- Implement one Runtime-side collector/mapper over SmallRye Health observations with stable aliases, safe metadata allowlists, and a bounded collection lifecycle.
- Add Quarkus integration tests for CDI discovery, build-property gating, status-dependent aliases, native endpoint parity, timeout behavior, redaction and required/optional/diagnostic aggregate semantics.
- Verify the Memory Runtime dependency closure explicitly and declare its health API/extension dependency directly where required.

### Evidence inspected

- `runtime/andalus-runtime-core/src/main/java/tech/kayys/andalus/coordination/discovery/AgentRuntimeRegistrationReadiness.java`
- `runtime/andalus-runtime-core/src/main/java/tech/kayys/andalus/execution/PostgresExecutionCheckpointReadinessCheck.java`
- `runtime/andalus-runtime-core/src/main/java/tech/kayys/andalus/runtime/learning/FeedbackEvidenceReadinessCheck.java`
- `runtime/andalus-runtime-core/src/main/java/tech/kayys/andalus/runtime/learning/ShadowEvaluationTrustReadinessCheck.java`
- `runtime/andalus-memory-runtime/src/main/java/tech/kayys/andalus/memory/health/MemoryServiceHealthCheck.java`
- `runtime/andalus-runtime-core/pom.xml` and `runtime/andalus-runtime/pom.xml`

No code, endpoint, configuration or dependency changed in this audit update. No Maven build or tests were run.