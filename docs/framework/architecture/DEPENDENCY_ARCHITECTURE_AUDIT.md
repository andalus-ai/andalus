# Phase 1 Dependency Architecture Audit

- **Status:** Initial static audit; proposed remediation, not an approved API-breaking change
- **Date:** 2026-11-01
- **Scope:** Andalus Framework and its documented boundary with Andalus Runtime
- **Related:** [Contract inventory](CONTRACT_INVENTORY.md), [ADR-0001](ADR-0001-execution-context-ownership.md), [ADR-0002](ADR-0002-checkpoint-contract-ownership.md)

## Executive summary

The Framework is not yet a consistently framework-only dependency layer. Several modules directly depend on Quarkus APIs, one observability module depends on the engine module, and runtime-specific SPIs are packaged inside the Framework repository. Separately, the existing contract inventory identifies duplicate public fully qualified names for execution context and checkpoint storage.

The immediate recommendation is **not** to remove Quarkus or rename public APIs in this pass. First separate portable contracts from integration implementations, map every consumer, and establish enforceable dependency direction.

## Confirmed findings

| ID | Severity | Finding | Evidence / impact |
|---|---|---|---|
| DEP-01 | High | Duplicate public FQN `tech.kayys.andalus.execution.ExecutionContext` is declared in `andalus-engine` and `andalus-execution-api`. | Two unrelated scopes (graph/node state versus invocation metadata/security/lifecycle) are published under one FQN. A downstream classpath containing both artifacts is ambiguous. See ADR-0001. |
| DEP-02 | High | Duplicate public FQN `tech.kayys.andalus.execution.CheckpointStore` is declared in `andalus-engine` and `andalus-runtime-spi`. | The contracts persist different payloads (`ExecutionSnapshot` versus `AgentContext`) and have incompatible method shapes. See ADR-0002. |
| DEP-03 | High | `andalus-observability` depends on `andalus-engine`. | Observability is a cross-cutting capability and should not need the orchestration/engine implementation layer. This creates an avoidable dependency direction and complicates reuse. |
| DEP-04 | Medium | Quarkus APIs are direct dependencies of `andalus-graph`, `andalus-plugin`, `andalus-observability`, and `andalus-hitl`. | These modules cannot be treated as plain-Java portable modules as currently packaged. Separate portable contracts/core from Quarkus integration adapters where practical. |
| DEP-05 | Medium | `andalus-runtime-spi` is built as a Framework module while its own description identifies it as an SPI for Andalus Runtime. | Runtime lifecycle and persistence ports should have an explicit owner. Decide whether the contracts are genuinely cross-runtime extension APIs or belong in the Runtime repository. |
| DEP-06 | Medium | Java compiler `source`/`target` properties are repeated across many child POMs. | This undermines the parent-level compiler policy and makes toolchain changes inconsistent. Use inherited `maven.compiler.release` unless a module has a documented exception. |
| DEP-07 | Low | Quarkus BOM is imported in both the Framework root POM and nested `framework/pom.xml`. | The child import is redundant unless it intentionally overrides dependency management; keep one authoritative import and document any exception. |

## Dependency evidence

### Quarkus-coupled Framework modules

Static POM/source search found direct Quarkus coupling in:

- `andalus-graph`: `quarkus-arc`.
- `andalus-plugin`: `quarkus-core`.
- `andalus-observability`: `quarkus-arc`; source includes Quarkus-specific `@DefaultBean`.
- `andalus-hitl`: Quarkus REST, Hibernate Reactive/Panache, Mailer, Scheduler, Vert.x and related test/runtime extensions.

This does not mean Quarkus is inherently wrong. It means the modules should be classified explicitly as portable API/core or Quarkus integration modules, rather than presenting all Framework artifacts as equally runtime-neutral.

### Observability dependency direction

The `andalus-observability` POM directly depends on:

- `andalus-extension`
- `andalus-configuration`
- `andalus-resilience`
- `andalus-core`
- `andalus-engine`

The engine dependency is the architectural concern. Prefer narrow telemetry/event/context contracts in lower-level modules; the engine should depend on observability ports, not the reverse. Confirm actual source usage before changing the POM.

### Execution and checkpoint contracts

The existing contract inventory and ADRs already identify the duplicate FQNs and proposed ownership. Search results also show graph-oriented consumers in `andalus-engine` (including `ExecutionEngine`, `ExecutionNode`, `EdgeCondition`, planner/reasoner and execution service), while invocation-level consumers include `AgentInvocation` and `DefaultExecutionContext`.

This is not yet a complete reference map. The checkpoint interfaces' full implementation, injection and runtime read/write paths still need to be enumerated before any migration.

## Target dependency rules

1. **API before implementation:** contract modules may depend only on other stable, lower-level contracts and value types.
2. **No upward dependency:** observability, security, state and execution API modules must not depend on agent orchestration or runtime implementations.
3. **Adapters at the edge:** Quarkus/CDI, persistence engines, HTTP servers and vendor SDKs belong in explicitly named integration/adapter modules.
4. **Runtime ownership is explicit:** Runtime-specific lifecycle, scheduling, persistence and execution SPI contracts must either move to Runtime or be justified as stable cross-runtime extension contracts.
5. **No duplicate public FQNs:** add a build-time classpath check across published reactor artifacts.
6. **One compiler policy:** parent POM owns `maven.compiler.release`; module overrides require a documented reason.
7. **No destructive API cleanup without migration:** preserve existing public contracts until consumer maps, adapters, compatibility requirements and tests are complete.

## Recommended remediation sequence

### A. Complete the evidence map
- Enumerate every duplicate FQN declaration, import, implementation, method signature, CDI injection point and service registration across both repositories.
- Map every checkpoint writer and recovery reader, including payload serializers and persisted schema versions.
- Inspect source usage of `andalus-engine` from `andalus-observability` and identify the minimum contracts actually required.
- Record all Quarkus imports and annotations per module, not only POM dependencies.

### B. Establish module classifications
- Mark each module as `api`, `core`, `adapter-quarkus`, `adapter-persistence`, or `runtime`.
- Split Quarkus-specific implementations from portable contracts only where there is a real non-Quarkus use case.
- Decide ownership of `andalus-runtime-spi` with Runtime maintainers before moving artifacts.

### C. Enforce boundaries
- Add Maven Enforcer rules for forbidden dependency edges between module groups.
- Add duplicate-class detection for the complete runtime dependency graph.
- Add API conformance tests for invocation context, graph context and checkpoint ports.
- Add a dependency architecture document/table that is reviewed when modules are added.

### D. Migrate incrementally
- Approve ADRs for canonical context and checkpoint ownership.
- Introduce distinct graph-context and agent-context snapshot port names.
- Add adapters and compatibility tests; migrate Runtime consumers.
- Deprecate old contracts for a planned compatibility window; remove only in a breaking release.

## Acceptance criteria

- [ ] No duplicate public FQNs in the resolved Framework + Runtime classpath.
- [ ] Invocation and graph execution contexts have distinct, documented responsibilities.
- [ ] Checkpoint ports have distinct names and documented payload/recovery guarantees.
- [ ] Observability has no dependency on engine implementation.
- [ ] Every Quarkus-coupled module is explicitly classified as an adapter/integration module or has a documented reason to remain coupled.
- [ ] Runtime-specific SPI ownership is decided and documented.
- [ ] Dependency rules and duplicate-class checks run in CI.
- [ ] Both repository reactors build and relevant integration tests pass from a clean checkout.

## Validation limitations

This is a static audit based on POM and source search results. It does not prove a clean Maven build, complete transitive dependency graph, all source references, runtime recovery behavior, binary compatibility, or the exact packaging failure mode. No public Java API was changed as part of this audit.

## Focused health contract boundary audit (2026-12-19)

The health package is source-level plain Java, but its current artifact is not a portable health-contract dependency. `andalus-observability/pom.xml` directly depends on `andalus-extension`, `andalus-configuration`, `andalus-resilience`, `andalus-core`, `andalus-engine`, Micrometer, OpenTelemetry, CDI API, MicroProfile Config, Mutiny, Quarkus Arc and SLF4J. This confirms the existing DEP-03/DEP-04 concern and adds an important distinction: removing Quarkus Arc alone would not make the artifact neutral.

### Source-level coupling

- `DefaultProvenanceStore` imports Quarkus `@DefaultBean`, CDI `@ApplicationScoped` and Mutiny `Uni`; removing Quarkus Arc from the current module without relocating/replacing this default bean breaks compilation or its intended CDI behavior.
- `AdapterRoutingMetricsCollector` uses Micrometer `MeterRegistry`/`Counter`, CDI `@ApplicationScoped`/`@Inject` and MicroProfile `@ConfigProperty`.
- The health contract types themselves do not expose Quarkus or MicroProfile types. `HealthCheck` and `HealthRegistry` currently contain stale/unused imports; `HealthResult` is a simple record but uses an unbounded `Map<String,Object>` and free-form message.
- `ExtensionHealthCheck` is coupled to Framework `Extension`; the other built-in checks are process/host probes. Keep these concrete probes out of a minimal portable contract if they introduce dependencies or inappropriate deployment assumptions.

### Consumer evidence

- The only declared Framework artifact dependency on `andalus-observability` found by POM search is `andalus-observability-otel`.
- The inspected `andalus-observability-otel` POM depends on observability for telemetry/tracing integration; its source inventory does not show use of `tech.kayys.andalus.health`.
- Repository-scoped code search found no `andalus-observability` artifact or `tech.kayys.andalus.health` reference in the `andalus-ai/andalus` Runtime repository. This is search evidence, not proof about unpublished external consumers or consumers outside the searched repository.
- The health package contains no `HealthRegistry` implementation and no in-repository consumers of the registry were found.

### Candidate destination review

- `andalus-extension` has a minimal POM and is a plausible low-level dependency candidate, but its semantic scope and API governance need review before adding service-health contracts.
- `andalus-core` depends on `andalus-extension` and `andalus-spi`; `andalus-spi` directly exposes Mutiny `Uni`/`Multi` in public signatures. Therefore `andalus-core` is not a JDK-only API boundary and should not be described as one.
- `andalus-observability` itself is too dependency-heavy to serve as a minimal portable health API artifact without a broader split.
- No evidence yet proves that an existing module is the right semantic owner. A small dedicated health API artifact is a candidate only if the full source/API and consumer map rules out `andalus-extension` or another existing low-level contract artifact.

### Disposition

Do not remove Quarkus Arc from `andalus-observability` in isolation. Do not move the entire observability package. Preserve the existing health types in place for compatibility while defining an additive portable contract boundary and Runtime adapter. Select the destination only after mapping all imports, public signatures, downstream artifact consumers, service discovery, serialization and release constraints. Keep telemetry implementations and CDI/Quarkus wiring in the observability/integration layer. See ADR-0005.

### Health API surface and compatibility inventory (2026-12-19)

The complete source inventory under `tech.kayys.andalus.health` contains these public types:

| Type | Current public surface | Notes |
|---|---|---|
| `HealthCheck` | `name()`, `check() throws Exception`, default `isEnabled()` | Contract has no stable identity or activation/aggregation distinction. |
| `HealthRegistry` | register/unregister by name; check one/all; timeout; `isHealthy()`/`isReady()` | Interface only; no implementation found in the Framework tree. |
| `HealthResult` | record: `status`, `message`, `details`, `timestamp`; static healthy/degraded/unhealthy/unknown factories | Preserve canonical record constructor and accessors; map is shallow/unbounded and message is free-form. |
| `HealthStatus` | `HEALTHY`, `DEGRADED`, `UNHEALTHY`, `UNKNOWN` | Preserve existing constants and ordinals; new semantics must not silently repurpose them. |
| `ReadinessCheck`, `LivenessCheck` | marker interfaces extending `HealthCheck` | Currently add no methods or policy. |
| `ConnectionHealthCheck`, `DiskSpaceHealthCheck`, `MemoryHealthCheck`, `ExtensionHealthCheck` | public concrete probes with public constructors | These are implementations, not portable contract types. Connection identity is derived from URL; extension probe is coupled to Framework `Extension` and currently always returns healthy. |

All six interfaces/value types and four built-in probes are in one package under `andalus-observability`. The contract source files contain stale imports, but cleanup is intentionally not bundled into a boundary change.

### In-repository reference map

Repository-scoped searches on the current default branch found no references to `tech.kayys.andalus.health` outside the package's own source files, and no external Framework-module use of `HealthRegistry`. The four built-in checks are the only discovered `HealthCheck` implementations in this repository. The Runtime repository search also returned no package references. Treat this as bounded repository search evidence, not a statement that no downstream Maven consumers exist.

The Framework has a separate capability-provider health model under `andalus-spi` (`CapabilityHealth`, `CapabilityHealthChecker`, `CapabilityProviderStatus`) used by `andalus-plugin`. It is scoped to capability-provider routing/availability and is not a replacement for process/service health. Do not merge these concepts or rename either API as part of this work.

### Candidate module comparison

- `andalus-extension` is dependency-light but models extension/resource/descriptor primitives. Adding operational health contracts there would broaden its domain beyond its current extension model.
- `andalus-common` depends on both `andalus-extension` and `andalus-core`; it is not a lower-level dependency boundary.
- `andalus-core` depends on `andalus-spi`, whose public API directly exposes Mutiny `Uni`/`Multi`; it is not a minimal neutral Java contract.
- `andalus-util` is dependency-light but is a generic utility module, not an appropriate owner for a stable service-health API.
- `andalus-observability` has the right broad domain but an unsuitable dependency surface for a minimal API consumer.
 
**Provisional recommendation:** reserve a dedicated, dependency-minimal health contract artifact (for example, `andalus-health-api`) rather than placing the contract in `extension`, `common`, `core` or `util`. This is a design recommendation, not authorization to create the module yet. Before implementation, verify root and nested reactor wiring, publication coordinates/version policy, package compatibility strategy, and the actual resolved dependency graph. Keep existing FQNs and types as compatibility facades/adapters during a planned migration; do not move classes in-place based only on the absence of in-repository references.

### Reactor and publication feasibility check (2026-12-19)

The Framework build is a nested Maven reactor: the repository root `andalus-framework-build` aggregates `framework`, and `framework/andalus-framework-parent` aggregates individual artifacts. A new `andalus-health-api` would therefore be added as a child module in `framework/pom.xml`; it would not be added as a separate root module. Child artifacts inherit group/version and the repository's GitHub Packages distribution management from the root parent chain.

The inspected `.github/workflows/ci.yml` builds/verifies the full Maven reactor, while `.github/workflows/publish.yml` packages and deploys the full reactor to GitHub Packages. The release workflow uses Maven version updates across the reactor. No separate artifact allowlist was found in these workflows. Thus reactor inclusion is mechanically straightforward, but it makes the new artifact part of the published Framework release set and requires normal API/version/release review.

This is a static POM/workflow inspection. The effective POM and resolved dependency tree have not been generated in this audit; no Maven command was run. Confirm those in CI or a clean checkout before implementation. In particular, ensure the proposed health API POM has no accidental inherited compile dependencies and that the compatibility artifact's dependency direction is acyclic.
### Health API module implementation (2026-12-19)

The candidate review was expanded beyond `extension`, `core`, `common` and `util` to existing API/SPI modules:

| Candidate | Observed compile dependencies / ownership | Decision |
|---|---|---|
| `andalus-security-api` | Minimal compile surface; security contracts | Wrong semantic owner |
| `andalus-communication-api` | Minimal compile surface; communication contracts | Wrong semantic owner |
| `andalus-inference-api` | Minimal compile surface; inference contracts | Wrong semantic owner |
| `andalus-runtime-spi` | Depends on core, agent, tool and provider | Too high in dependency graph |
| `andalus-execution-api` | Depends on communication and security APIs | Execution-specific, not cross-cutting health |
| `andalus-state-api` | Depends on SPI, extension and execution APIs | Too high in dependency graph |
| `andalus-agent-network-api` | Depends on communication and security APIs | Wrong semantic owner and dependency direction |
| `andalus-error-spi` | Exposes Jakarta REST API | Transport-coupled |
| `andalus-schemas` / `andalus-schema-core` | Jackson and/or schema/DI dependencies | Serialization/schema concerns, not health contracts |

This review supports a dedicated health artifact rather than adding operational health contracts to an unrelated API. The new `framework/andalus-health-api` module is included in `framework/pom.xml`. Its production POM has no dependencies; JUnit is test scope only. Public production signatures use JDK types only. The existing `tech.kayys.andalus.health` classes remain untouched.

The new package `tech.kayys.andalus.health.api` defines stable namespaced component IDs, independent activation and aggregation policy, component observation states, immutable time-bounded observations with string-only details, and a synchronous probe SPI. No aggregation engine, registry, CDI discovery or Quarkus adapter is included in this first increment.

Static POM inspection confirms no declared production dependencies in the new module. No Maven effective POM or resolved dependency tree was generated in this environment; verify this in CI. The module participates in the full Framework reactor and GitHub Packages publication pipeline, so it is a published artifact/API addition and should receive normal versioning and release review.
