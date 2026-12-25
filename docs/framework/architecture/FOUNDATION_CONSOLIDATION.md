# Framework Side of Andalus Foundation Consolidation

**Status:** M0 coordinated audit  
**Date:** 2026-12-15  
**Companion plan:** [Runtime foundation consolidation audit](https://github.com/andalus-ai/andalus/blob/main/docs/architecture/FOUNDATION_CONSOLIDATION_AUDIT.md)

## 1. Framework mission

Andalus Framework is the portable foundation used by the Andalus Runtime and independent consumers. It owns stable, transport-neutral contracts and reusable semantics. It is not the deployment runtime, a product framework, or a mandatory Quarkus application.

The Framework must remain usable in embedded Java applications and alternative runtimes without requiring Andalus Runtime, Quarkus, CDI, a particular provider SDK, a database, a broker, AQLI, Aljabr, or Gamelan.

## 2. Ownership rules

| Concern | Framework ownership | Runtime ownership |
|---|---|---|
| Agent, tool, workflow and execution contracts | Canonical portable contracts and semantics | Composition and operational execution |
| Execution lifecycle/checkpoint | Versioned values, transition semantics, conformance tests | Durable stores, transactions, recovery workers, leases and fencing |
| Context and identity | Portable context/identity contracts | Authentication binding, tenant resolution and propagation |
| Capability | Capability identity, descriptors and portable routing semantics | Registration lifecycle, provider health and operational selection |
| Inference | Provider-neutral request/response and planning contracts | Provider/model catalog refresh, credentials, routing policy, dispatch and usage reconciliation |
| Policy/security | Portable policy and authorization contracts | Identity integration, enforcement wiring, audit persistence and secrets |
| Events | Versioned event contracts and compatibility semantics | Outbox/inbox, delivery, retries, retention and transport |
| Extensions | Narrow SPIs and conformance suites | Discovery, lifecycle management, composition and adapter implementations |
| Observability | Optional portable telemetry abstractions | Concrete metrics/tracing backends and operational dashboards |

## 3. Existing consolidation constraints

- Reuse the existing ExecutionGraph/ExecutionNode/ExecutionEdge and WorkflowEngine; do not introduce a parallel plan graph or workflow engine.
- Preserve the distinct meanings of the existing agent-turn and knowledge-reasoning `DecisionEngine` APIs. Do not add a third unqualified `DecisionEngine`.
- Reuse CapabilityRegistry/CapabilityRouter for capability selection; keep capability, model, and agent routing distinct.
- Reuse InferenceProvider and the existing inference-planner/catalog contracts. Do not create a second provider invocation SPI or model catalog.
- Keep exact provider/model identity, provider pins, unknown metadata, provenance, and deterministic candidate ordering intact.
- Existing inference planner/runtime compatibility copies in `andalus-harness` and `andalus-inference-api` must remain behaviorally aligned until a reviewed source/binary/artifact migration is approved.
- Framework public contracts must not expose Quarkus, CDI, database, transport, or provider SDK types.
- Preserve public constructors, serialized forms, and legacy behavior with adapters and deprecation windows where needed.

## 4. Current checkpoint source state (2026-12-15)

The earlier same-FQN collision between the engine and Runtime-SPI `tech.kayys.andalus.execution.CheckpointStore` declarations is no longer present in current Framework source. The former engine declaration path is absent; the engine-local snapshot port is now `tech.kayys.andalus.engine.snapshot.EngineSnapshotStore`. Do not repeat that completed rename or describe the historical collision as a current source defect.

Several distinct checkpoint/state contracts remain and must not be conflated:

- `andalus-execution-api`: portable `ExecutionCheckpoint` persistence contract with atomic sequencing semantics.
- `andalus-state-api`: state-layer checkpoint persistence contract.
- `andalus-runtime-spi`: legacy `AgentContext` snapshot contract still consumed by Runtime.
- `andalus-engine`: engine-local `ExecutionSnapshot` port under the distinct `EngineSnapshotStore` name.

Runtime currently has a compatibility path that prefers its lifecycle `ExecutionCheckpointStore` and falls back to the legacy `AgentContext` store when no lifecycle checkpoint exists. This means the Framework ownership migration is partially complete, while Runtime recovery still has two representations. The next task is writer/reader/codec/store mapping and a coordinated migration decision—not another Framework checkpoint interface.

## 5. Focused dependency-boundary evidence

A direct inspection of the current module POMs confirms that the Framework repository is not uniformly plain-Java/portable today:

| Module | Current POM evidence | Required treatment |
|---|---|---|
| `andalus-spi` | Direct dependency on `io.smallrye.reactive:mutiny:2.1.0` | Inspect whether reactive types appear in public SPI signatures. Remove or isolate the dependency only if the public contract can remain source/binary compatible. |
| `andalus-plugin` | Depends on `quarkus-core`, Mutiny and JBoss Logging | Classify this as runtime/plugin implementation unless the actual source surface can be separated into portable API and optional Quarkus adapter. |
| `andalus-observability` | Depends on `andalus-engine`, Quarkus Arc, Mutiny, Micrometer, OpenTelemetry, CDI and MicroProfile Config | High-priority dependency-direction review. Observability should not need the engine implementation; separate portable telemetry contracts from backend/CDI wiring where source usage permits. |
| `andalus-graph` | Direct dependency on Quarkus Arc | Determine whether CDI is used only for discovery/wiring and can be moved to an adapter module. |
| `andalus-hitl` | Includes Quarkus REST, Hibernate Reactive/Panache, mailer, scheduler, Vert.x and related integration dependencies | Treat as an infrastructure integration module, not a portable HITL contract artifact. Consider extracting contracts only after public API and consumer mapping. |
| `andalus-runtime-spi` | Depends on Framework core, agent, tool and provider artifacts; prior audit inventories 139 production Java sources including concrete defaults and in-memory implementations | Correct the artifact description/ownership classification; do not move all implementation classes wholesale. |

These are POM-level findings, not proof that each dependency leaks into public signatures. The source/API inventory must distinguish dependencies required by public types from dependencies used only by internal implementation. The `andalus-spi` hard-coded Mutiny 2.1.0 also needs alignment review against the Framework/Runtime platform BOMs.

## 6. M0 source inventory

The current Framework nested aggregator lists 57 active child modules. This is a substantial modular surface; do not merge modules merely to reduce the count. First identify which modules provide stable contracts, coherent implementations, optional adapters, or redundant boundaries.

The source audit must enumerate, for each module:

- Artifact ID, packaging, Java baseline, direct dependencies, transitive dependencies and downstream consumers.
- Public packages and public/protected types; SPI implementers and extension points.
- Duplicate or overlapping types by semantic responsibility, not just matching names.
- Serialization formats, schema versions, configuration keys and compatibility expectations.
- Runtime-specific dependencies, service-loader/CDI discovery assumptions, reflection and native-image requirements.
- Test coverage, contract/conformance coverage, and optional infrastructure requirements.

The initial review has already identified the need to investigate `andalus-runtime-spi` and `andalus-spi` as possible contract-boundary candidates. Their names are not evidence that their dependency surfaces are portable. Inspect their actual dependency trees and consumers before moving or merging anything.

## 7. M1 contract consolidation sequence

1. Map each contract declaration to all implementations, adapters, callers, tests, and published artifacts.
2. Choose one canonical owner based on semantics and dependency direction.
3. Define compatibility adapters for existing implementations and consumers.
4. Add contract conformance tests, including lifecycle, cancellation, concurrency, timeout, resource cleanup, serialization, and error mapping.
5. Update Runtime in a paired change and validate against the exact Framework revision/artifact.
6. Deprecate duplicate contracts only after downstream adoption is demonstrated.
7. Remove legacy contracts only in an explicitly versioned breaking release with migration notes.

## 8. Quality gates

- Framework core/API modules compile and test without Quarkus or Runtime artifacts on the classpath.
- Dependency graph is acyclic and follows the published module ownership policy.
- Public API and persisted/transported schema changes have compatibility evidence.
- Every public SPI has documented lifecycle, thread-safety, nullability, errors, cancellation and resource ownership.
- Contract tests are deterministic and do not require live model providers or production infrastructure.
- Runtime implementations pass the Framework conformance suite in cross-repository CI.
- API compatibility tooling remains report-only until a valid immutable release baseline exists.

## 9. Out of scope

Do not move application workflows or product-specific behavior into Framework. Do not make the Framework a Quarkus extension-only library. Do not add a second plugin system, capability registry, workflow engine, provider SPI, inference planner, checkpoint API, or general-purpose decision engine to work around unfinished consolidation.


## 10. R1 durable agent recovery contract reconciliation (2026-12-17)

R1 has completed a source-level review of the existing checkpoint, lifecycle, mobility, provider and tool contracts. The disposition is recorded in [Execution Recovery and Lifecycle Consumer Map, section 12](EXECUTION-RECOVERY-CONSUMER-MAP.md).

- Reuse `andalus-execution-api`'s `ExecutionCheckpoint` and `CheckpointStore` as the portable immutable checkpoint envelope/store port. Runtime owns its versioned agent execution payload codec and durable implementation.
- Do not add a second generic checkpoint API or new recovery SPI at this stage.
- Do not conflate `ExecutionLifecycle`, `ExecutionLifecycleState`, `ExecutionState`, `ExecutionStatus`, `ExecutionDurableState` or `ExecutionCursor`; their scopes and consumers differ.
- Generic mobility cursor/state and physical `ResourceLease` are not substitutes for a ReAct continuation cursor or execution-worker fencing generation.
- Current model/tool registries resolve live deployments and tools; they do not establish immutable historical provider/tool revisions or side-effect idempotency.
- A host-owned revision-aware agent-definition resolver and provider configuration revision source are required. These are not Framework database responsibilities.
- Framework source/API changes are not approved by R1. Reopen a contract change only when Runtime implementation evidence identifies a portable, multi-consumer gap that cannot be addressed with the existing envelope and Runtime adapters.


## 11. Health contract boundary audit and disposition (2026-12-19)

The existing health package in `andalus-observability` is the canonical starting point, but the artifact itself is not a portable health-contract module. Its POM pulls in `andalus-engine`, `andalus-core`, `andalus-extension`, `andalus-configuration`, `andalus-resilience`, Quarkus Arc, CDI, MicroProfile Config, Mutiny, Micrometer and OpenTelemetry. The health interfaces and value types do not need most of those dependencies; other classes in the same artifact do.

### Confirmed source evidence

- `DefaultProvenanceStore` uses Quarkus `@DefaultBean`, CDI `@ApplicationScoped` and Mutiny `Uni`.
- `AdapterRoutingMetricsCollector` uses Micrometer, CDI injection and MicroProfile Config.
- `HealthCheck`, `HealthRegistry`, `HealthResult`, `HealthStatus`, `ReadinessCheck` and `LivenessCheck` themselves do not expose Quarkus or MicroProfile types. `HealthRegistry` has no implementation or in-repository consumer in the inspected tree.
- `andalus-observability-otel` is the only declared Framework artifact consumer found. Its POM uses observability for OTel integration; no health package usage was found in its inspected source.
- Runtime repository code search found no references to the observability artifact or health package. This does not establish that no external or unpublished consumers exist.
- `andalus-extension` is dependency-light. `andalus-core` depends on `andalus-spi`, and `andalus-spi` exposes Mutiny types in public signatures, so `andalus-core` is not a JDK-only contract boundary.

### Decision

Do not remove Quarkus Arc from `andalus-observability` in isolation; doing so would break the existing CDI default provenance implementation. Do not move the entire observability module. Keep current health types in place for compatibility and treat the health package as the canonical API to evolve additively. A narrow health-contract extraction is a candidate, but the destination is not yet selected: first complete the full public API/import, consumer, service-discovery, serialization and release compatibility map. Prefer an existing low-level artifact if it is semantically suitable and acyclic; introduce a dedicated artifact only if evidence shows no existing module is appropriate.

The extracted/portable contract must not expose Quarkus, CDI, MicroProfile Health, Mutiny, Micrometer or OpenTelemetry types. Existing HealthCheck.name()/isEnabled() and HealthResult constructor/accessors remain compatibility-sensitive; add stable identity, activation, aggregation policy and freshness without silently changing their meanings. Concrete probes and CDI/Quarkus wiring remain in implementation/adapter layers.

See [ADR-0005 — Health contract boundary](ADR-0005-health-contract-boundary.md). This is a boundary decision and evidence record, not approval to create a new module or remove dependencies yet.
### Health contract extraction — initial implementation

A dedicated `andalus-health-api` artifact has now been added to the nested Framework reactor after reviewing the other low-dependency API candidates. Existing security, communication and inference APIs have the wrong semantic ownership; runtime/execution/state SPIs sit too high in the dependency graph or depend on broader contracts. The new module keeps its production surface JDK-only and does not pull in Quarkus, CDI, MicroProfile, Mutiny, metrics or tracing.

The new `tech.kayys.andalus.health.api` package introduces stable namespaced IDs, separate activation and aggregation policy, component observation states, immutable time-bounded observations and a synchronous probe SPI. The existing `tech.kayys.andalus.health` package remains unchanged as the compatibility surface. No duplicate registry, aggregator, MicroProfile endpoint or runtime adapter is introduced in this increment.

The POM has no production dependencies by static inspection; resolved dependency and build validation remain pending CI. See [ADR-0005 — Health contract boundary](ADR-0005-health-contract-boundary.md).
