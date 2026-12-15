# Andalus Foundation Consolidation Audit

**Status:** M0 baseline; source-level and repository-metadata review in progress  
**Audit date:** 2026-12-15  
**Repositories:** [andalus](https://github.com/andalus-ai/andalus) and [andalus-framework](https://github.com/andalus-ai/andalus-framework)  
**Default branch baseline:** Runtime `8f57ccfd0c33d8cdd4a0d9d5a61c9b464e26d553`; Framework baseline recorded separately in the paired workstream  
**Decision:** Consolidate existing ownership and behavior before adding new abstractions. No flag-day rewrite.

## 1. Mission and non-goals

Andalus is a neutral, reusable foundation framework and runtime for agentic applications. It must be powerful enough to host production workloads while remaining independent of any one product, model provider, protocol, database, workflow backend, or deployment topology.

The two repositories are one coordinated foundation:

- **andalus-framework** owns portable contracts, stable semantics, reusable domain logic, and implementation-neutral extension points.
- **andalus** owns runtime composition, execution services, persistence, provider and infrastructure adapters, operational controls, deployment, APIs, and CLI applications.

Cifr, Farabi, Kabayan, Dalang, and future applications are independent consumers. They are not modules of Andalus. AQLI, Aljabr, and Gamelan are optional integrations, not mandatory foundation dependencies.

This programme does not authorize a wholesale rewrite, broad dependency upgrade, removal of public APIs, or relocation of persisted contracts without consumer and compatibility evidence.

## 2. Evidence and confidence

This initial baseline is based on the current default-branch repository metadata, root POMs, READMEs, AGENTS.md, development guidance, architecture/governance documents, and the open runtime PRs listed below. It is not yet a complete source, dependency-tree, artifact, security, or deployment audit.

No Maven build or test execution was performed as part of this baseline. GitHub PR descriptions explicitly report that their authors did not run local Maven builds. Do not interpret a test added to a PR as proof that its production behavior is correct or that CI passed.

## 3. Initial verified findings

### 3.1 Repository and documentation drift

- The Runtime README still contains repository links and architecture references using the former `bhangun` owner, while the active repositories are under `andalus-ai`.
- The Framework README also contains former-owner links and describes Java 21+ while the Runtime parent POM currently targets Java 25. These statements need an explicit, tested compatibility policy rather than copied badges.
- The Runtime README describes the product as production-ready, but this audit has not established release-grade evidence for every advertised capability. Public claims must be aligned with tested support and documented limitations.
- The Runtime root POM is version `0.0.1`, targets Java 25, imports Quarkus platform 4.0.1, and contains both active and intentionally commented-out modules. Reactor exclusions must be classified, not silently enabled or treated as dead code.
- Runtime guidance already establishes the intended boundary: portable contracts belong in Framework; CDI/Quarkus, persistence, transport, and deployment wiring belong in Runtime. This needs automated and cross-repository verification.

### 3.2 Execution durability and lifecycle

Previous focused audits identified competing checkpoint/state representations and resume paths, with legacy `AgentContext` involved in resume while newer lifecycle checkpoint state was not yet the sole authority. The documented risks include in-memory defaults, incomplete crash recovery, pause/cancel not necessarily stopping in-flight work, and late completion racing a lifecycle transition.

The current open PRs add valuable tests, but they do not by themselves close the implementation gap:

| PR | Scope | Audit treatment |
|---|---|---|
| [#301](https://github.com/andalus-ai/andalus/pull/301) | PostgreSQL checkpoint restart recovery test | Review the test against actual recovery guarantees; test-only |
| [#299](https://github.com/andalus-ai/andalus/pull/299) | Execution state snapshot validation tests | Retain if compatible; test-only |
| [#298](https://github.com/andalus-ai/andalus/pull/298) | JDBC connection transaction ownership | Review as a focused persistence safety fix |
| [#302](https://github.com/andalus-ai/andalus/pull/302) | Mutiny Vert.x dependency coordinates | Review as a build-resolution fix |
| [#300](https://github.com/andalus-ai/andalus/pull/300) | ANP key-rotation recovery telemetry | Review metric semantics, cardinality, and failure isolation |

A more serious end-to-end gap is now confirmed in the current source:

- `AgentExecutionService.resume()` restores checkpoint context and verifies owner identity, but constructs `DefaultAgentExecution` with `agent = null` and an empty provider list.
- `DefaultAgentExecution.resume()` only changes lifecycle status from PAUSED to RUNNING. It does not restart or continue the ReAct/agent execution loop.
- `DefaultAgentExecution.pause()` changes status and writes checkpoints, but does not coordinate a safe pause point with the active worker; the current worker can continue after the status becomes PAUSED.
- The current PostgreSQL recovery PR #301 test verifies store reconstruction and a direct state-store PAUSED → RUNNING transition. It does not exercise the public `AgentExecutionService.resume()` path or prove that work continues exactly once. The PostgreSQL value-store test creates its table and indexes directly in test setup; the production adapter exposes a `verifySchema()` method, but the reviewed producer does not invoke it. Schema migration/provisioning and startup fail-fast behavior therefore remain unproven.

Therefore, restart persistence and lifecycle status restoration are not equivalent to execution recovery. Treat pause/resume as a **P0 correctness gap** until the runtime can durably reconstruct the agent definition, provider/tool capabilities, execution plan and continuation point, stop at safe pause boundaries, and restart without replaying completed side effects. The test PR should remain a storage-level test and must not be used as evidence that end-to-end resume is complete.

The lifecycle work must converge on one authoritative state machine and one recovery authority. Framework defines portable lifecycle/checkpoint semantics; Runtime owns durable stores, transactions, recovery scheduling, leases, and operational orchestration. The serialized checkpoint schema must be explicit and versioned.

Required guarantees to prove: atomic checkpoint/state correspondence; legal compare-and-set transitions; durable PAUSED/WAITING/FAILED recovery; cancellation propagation and cooperative termination; fencing against stale workers; idempotent resume; tenant/owner revalidation; timeout/deadline semantics; and safe handling of late callbacks.

### 3.3 Dependency and module governance

The Runtime parent currently targets Java 25 and imports Quarkus 4.0.1. Quarkus must remain an optional Runtime integration and must not leak into portable Framework contracts. The root reactor includes API, runtime, feature, tool, and CLI modules, while some modules are explicitly excluded with comments.

Framework governance already specifies staged API compatibility and dependency governance, including report-only dependency evidence and a provisional API surface inventory. Keep those controls evidence-based: do not turn incomplete reports into hard gates, and do not add blanket bans that break explicitly designated adapters.

A focused Runtime Core POM inspection also found that test compilation and Surefire both exclude `**/agent/core/**`. This may be a temporary workaround for legacy tests, but it means the effective test coverage for that package tree is intentionally reduced and must be inventoried before production readiness can be claimed. The same POM pins several dependencies/plugins locally (including AWS SDK KMS, JGit, Caffeine, H2, PostgreSQL/Testcontainers, AssertJ and Jandex) while the parent manages other versions; review this drift and consolidate version ownership without changing versions blindly. The Runtime root POM also retains an `andalus-aqli-sdk` dependency-management entry while current agent guidance says new AQLI integrations use canonical `tech.kayys.aqli` coordinates; verify whether the legacy managed artifact is still consumed before removing it.

A complete resolved dependency graph, duplicate-class scan, package ownership inventory, and Framework-to-Runtime compatibility matrix remain required M0 evidence.

### 3.4 Existing abstraction duplication

Existing guidance explicitly records compatibility copies of inference-planning/runtime classes in `andalus-harness` alongside `andalus-inference-api`. These copies must remain behaviorally aligned until a consumer and artifact migration plan permits consolidation. Do not delete one based only on source similarity.

The previous audit also identified duplicate checkpoint abstractions and overlapping descriptor/execution/registry concepts. Each requires a declaration/implementation/consumer inventory before selecting a canonical owner.

### 3.5 Model orchestration

The existing `docs/architecture/MODEL_ORCHESTRATION.md` establishes Andalus as owner of cross-provider model catalogs, capability matching, routing modes, policy, budgets, multi-model planning, and normalized usage telemetry. AQLI remains an optional execution backend; Aljabr owns reusable compute primitives.

Preserve the distinction between capability routing, model routing, and agent routing. Exact provider/model pins are hard constraints; never silently substitute a different target. Deterministic policy and authorization remain authoritative. Model-assisted proposals are optional, bounded, validated, and advisory.

Before adding more model APIs, reconcile existing Framework inference/catalog contracts and Runtime composition. Do not create a second provider SPI, model registry, capability registry, planner, or workflow DAG.

## 4. Target ownership architecture

```mermaid
flowchart TB
  APP["Independent applications<br/>Cifr · Farabi · Kabayan · Dalang · others"]
  ADAPTER["Integration boundary<br/>SDK · embedded · sidecar · remote · MCP · HTTP"]
  subgraph FW["Andalus Framework — portable and reusable"]
    CONTRACTS["Agent, tool, workflow and execution contracts"]
    LIFECYCLE["Lifecycle, context, checkpoint and event semantics"]
    CAPABILITY["Capability and inference contracts"]
    SECURITY["Policy, authorization and governance contracts"]
    SPI["Extension SPIs and conformance suites"]
  end
  subgraph RT["Andalus Runtime — operational implementation"]
    COMPOSE["Composition and configuration"]
    EXEC["Execution, orchestration and worker lifecycle"]
    ROUTING["Provider/model catalogs and routing"]
    DURABLE["Durable state, checkpoint, queue and recovery"]
    OPS["Security enforcement, telemetry and operations"]
    EDGE["Protocol, API, CLI and deployment adapters"]
  end
  INFRA["Optional infrastructure/provider adapters<br/>DB · broker · model providers · MCP · AQLI · Gamelan"]
  APP --> ADAPTER --> RT
  RT --> FW
  RT --> INFRA
  FW -. "must not depend on" .-> RT
```

Dependency direction is strict: Runtime may depend on Framework; Framework must never depend on Runtime. Vendor, Quarkus, CDI, persistence, transport, and provider SDK types must not leak through portable public contracts.

## 5. Consolidation rules

1. Inventory before moving, merging, renaming, or deleting.
2. Select one canonical contract per semantic responsibility; preserve legacy APIs through explicit adapters and deprecation windows.
3. Keep Framework contracts portable and small. Put operational policy, persistence, schedulers, CDI composition, and infrastructure in Runtime.
4. Keep modules only where they create a meaningful API, dependency, lifecycle, or deployment boundary. Do not merge modules solely to reduce directory count.
5. Remove duplicate implementations only after checking source, binary, serialized, CDI/service-loader, Maven artifact, and downstream consumer usage.
6. Keep optional integrations optional. A missing provider, database, broker, Quarkus extension, or AI model must not prevent unrelated embedded use cases from starting.
7. Make deterministic behavior the default for routing, authorization, budgets, and state transitions. AI-assisted decisions must never grant permissions or bypass hard constraints.
8. Do not weaken tests or change reactor membership just to obtain a green build.
9. Every migration must state compatibility impact, operational impact, rollback strategy, and exact verification evidence.
10. Update documentation and examples only after implementation behavior and support level are verified.

## 6. Work plan and exit criteria

### M0 — Evidence-based inventory

- [x] Count active reactor modules from the current aggregator POMs: Framework has 57 active child modules; Runtime has 24 active modules and 3 explicitly commented-out modules (guardrails runtime, agent runner, agent CLI). Classification by responsibility and dependency graph remains pending.
- [ ] Inventory public packages, exported types, SPIs, DTOs, events, config keys, and persisted schemas.
- [ ] Build direct and resolved transitive dependency graphs; identify cycles, duplicate classes, version skew, optional dependencies, and dependency leakage.
- [ ] Map duplicate descriptors, registries, execution contexts, lifecycle state, checkpoint stores, inference planners, and workflow engines to all callers and implementations.
- [ ] Record open PR and in-flight branch overlap; do not duplicate pending work.
- [ ] Establish build/test baseline for portable Framework modules and Runtime reactor subsets, including exact environment and skipped modules.
- [ ] Produce a Framework/Runtime Java, artifact, API, schema, and release compatibility matrix.

**Exit:** Every critical abstraction has a named owner, consumer map, compatibility classification, and evidence-backed disposition.

### M1 — Canonical contract consolidation

- [ ] Select canonical execution context, lifecycle, checkpoint, cancellation, event, agent descriptor, capability, provider, and registry contracts.
- [ ] Define versioned checkpoint/event representations and conformance tests.
- [ ] Replace duplicate APIs through compatibility adapters, not abrupt deletion.
- [ ] Establish a single lifecycle transition model and explicit failure semantics.

**Exit:** One authoritative contract per responsibility; old consumers continue through tested adapters.

### M2 — Runtime composition and durability

- [ ] Compose Framework implementations once through explicit runtime composition roots.
- [ ] Implement durable checkpoint/state stores and restart recovery.
- [ ] Add worker leases/fencing, idempotency, cancellation propagation, timeout/deadline, and graceful shutdown guarantees.
- [ ] Separate model catalog refresh, provider health, routing, dispatch, and usage reconciliation.
- [ ] Make optional infrastructure and adapters independently selectable.

**Exit:** Restart, concurrency, cancellation, failure-injection, and tenant-isolation tests prove the runtime guarantees.

### M3 — Security and production operations

- [ ] Verify tenant and principal propagation at every async/storage/tool boundary.
- [ ] Verify authorization before every protected side effect; make approval a durable wait/resume boundary.
- [ ] Establish secrets references, audit events, bounded-cardinality telemetry, health/readiness, and operational diagnostics.
- [ ] Verify sandbox/resource isolation and provider/tool timeouts and retry policies.
- [ ] Document data retention, backup/restore, schema migration, and disaster recovery.

**Exit:** Security, operations, and recovery controls are testable and observable; no unsafe defaults remain.

### M4 — Packaging, compatibility and release engineering

- [ ] Define supported Java baseline and tested JDK matrix for Framework and Runtime.
- [ ] Define artifact coordinates, version alignment, release trains, and immutable compatibility matrix.
- [ ] Enforce dependency direction and reactor graph validity.
- [ ] Introduce API compatibility gates only after immutable baselines exist.
- [ ] Produce reproducible builds, SBOM, vulnerability/dependency reports, and release notes.

**Exit:** Clean consumer build from released artifacts, without local source-install assumptions.

### M5 — Integration and scale validation

- [ ] Verify embedded, sidecar, remote-service, and protocol-adapter deployment profiles.
- [ ] Load-test concurrent agent execution, tool dispatch, model routing, queue recovery, and checkpoint throughput.
- [ ] Verify multi-node ownership/fencing, backpressure, quotas, and graceful degradation.
- [ ] Validate SDK and conformance examples from an independent consumer.

**Exit:** Published, reproducible performance and reliability evidence for each supported deployment profile.

## 7. Current decisions and deferred decisions

| Topic | Decision |
|---|---|
| Framework vs Runtime | Preserve two-repository separation and enforce it |
| Product-specific code | Keep outside both foundation repositories |
| AQLI / Aljabr / Gamelan | Optional adapters/integrations |
| Quarkus | Optional Runtime integration; never a Framework-wide requirement |
| Checkpoint authority | One versioned portable contract; durable Runtime implementation |
| Inference compatibility copies | Retain until explicit migration evidence and downstream compatibility |
| Model routing | Deterministic, exact-pin-safe; AI proposal optional |
| Module reorganization | Evidence-led; no directory-only consolidation |
| Breaking API changes | Deferred until consumer and release compatibility inventory exists |

## 8. Verification record

This audit document is not a build or test result. At the time of writing:

- Repository metadata, root POMs, READMEs, agent guidance, and selected architecture/governance documents were inspected.
- Five open Runtime PRs were inspected for metadata and changed-file patches.
- No Maven build, unit test, integration test, native-image build, benchmark, security scan, SBOM, or deployment test was run in this audit session.
- CI runs for PR #301 (run 778), #299 (run 776), #302 (run 779), and #300 (run 777) all failed in the shared shadow-worker verification bootstrap before their target tests ran. The logs show Maven model construction failing in `andalus-vector-pgvector` because `vertx-mutiny-clients` has no managed version. On #301/#299/#300 the unresolved coordinate is `io.vertx:vertx-mutiny-clients`; on #302, which changes only the group ID, the replacement `io.smallrye.reactive:vertx-mutiny-clients` is also missing a managed version. Therefore #302 has not yet resolved the common blocker, and the other PR test changes remain unvalidated by CI. A review comment was added to #302 with the evidence and suggested next checks.
- PR #298 had no visible pull-request workflow run at the time of inspection. Its changes remain unverified by CI.
- Do not merge based on the added tests alone; first fix the common Maven model-resolution blocker, then rerun the affected PRs and inspect their actual test results.

## 9. Next source-audit deliverables

1. Runtime/Framework module and public API inventory.
2. Canonical ownership matrix for lifecycle, checkpoint, context, descriptor, capability, provider, and registry contracts.
3. Resolved dependency and duplicate-class evidence.
4. Cross-repository compatibility matrix and build baseline.
5. Prioritized implementation PRs with focused scope and regression tests.

No production-grade claim should be made until the relevant exit criteria have passing evidence.
