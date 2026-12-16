# Andalus Foundation Consolidation Audit

**Status:** M0 evidence reconciliation in progress; source-level audit and current CI baseline refreshed 2026-12-16  
**Audit date:** 2026-12-16  
**Repositories:** [andalus](https://github.com/andalus-ai/andalus) and [andalus-framework](https://github.com/andalus-ai/andalus-framework)  
**Default branch baseline:** Runtime `639b1cec22c1a85cbbc73c8caa8ed30b14c17b82`; Framework `6ec2d680ed931c9a5ada8e6584a17345b8d57f7f`  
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

The focused PRs identified in the initial baseline have since been merged. Their merge status must not be confused with successful validation:

| PR | Merged change | Audit treatment |
|---|---|---|
| [#298](https://github.com/andalus-ai/andalus/pull/298) | JDBC connection transaction ownership | Focused safety improvement; author reported no local test run, and no workflow was visible when opened. |
| [#299](https://github.com/andalus-ai/andalus/pull/299) | Execution state snapshot validation tests | Useful characterization tests; CI did not reach the target tests in the recorded failed run. |
| [#300](https://github.com/andalus-ai/andalus/pull/300) | ANP key-rotation recovery telemetry | Review metric semantics/cardinality; author reported tests were not executed locally. |
| [#301](https://github.com/andalus-ai/andalus/pull/301) | PostgreSQL checkpoint restart recovery test | Storage/adapter reconstruction test only; it does not prove public agent-loop resume. |
| [#302](https://github.com/andalus-ai/andalus/pull/302) | Mutiny Vert.x dependency coordinate correction | Merged, but the current main CI still fails on the replacement coordinate because it has no managed version. |
| [#303](https://github.com/andalus-ai/andalus/pull/303) | Runtime foundation audit baseline | Documentation-only; no source build or tests. |
| [#304](https://github.com/andalus-ai/andalus/pull/304) | Replace aggregate Mutiny clients POM with concrete PostgreSQL client artifact | Draft; CI run #794 passed shadow-worker verification, then failed compiling the active gRPC API module due unresolved Andalus contract/client symbols. |
| [#306](https://github.com/andalus-ai/andalus/pull/306) | Protect PostgreSQL checkpoint JDBC transaction ownership | Draft; CI run #796 failed before target tests because its branch is based on main and still encounters the un-managed aggregate Mutiny dependency. |

Framework's paired ownership baseline was merged as [Framework PR #321](https://github.com/andalus-ai/andalus-framework/pull/321).

A more serious end-to-end gap is now confirmed in the current source:

- `AgentExecutionService.resume()` restores checkpoint context and verifies owner identity, but constructs `DefaultAgentExecution` with `agent = null` and an empty provider list.
- `DefaultAgentExecution.resume()` only changes lifecycle status from PAUSED to RUNNING. It does not restart or continue the ReAct/agent execution loop.
- The reconstructed `DefaultAgentExecution` receives `agent = null` and an empty provider list. Its normal `execute()` path begins with a PENDING → RUNNING transition; after `resume()` has already changed PAUSED → RUNNING, calling `execute()` cannot serve as a continuation and fails the expected transition. The restored object therefore has neither the execution configuration nor a valid restart path.
- The inspected REST `AgentResource` exposes execute and stream operations but no resume endpoint. The public Java service resume method is not currently exposed through that REST resource.
- Existing `DurableAgentLifecycleTest` reconstructs a `DefaultAgentExecution` and asserts PAUSED/RUNNING status changes only; it never invokes the ReAct execution loop, provider, or tool. `AgentExecutionServiceCheckpointFallbackTest` tests the pure checkpoint-context selection helper, not the service's public resume method. The PostgreSQL recovery test likewise reconstructs the store/state and transitions status directly. None is an end-to-end resume test.
- `DefaultAgentExecution.pause()` changes status and writes checkpoints, but does not coordinate a safe pause point with the active worker; the current worker can continue after the status becomes PAUSED.
- The current PostgreSQL recovery PR #301 test verifies store reconstruction and a direct state-store PAUSED → RUNNING transition. It does not exercise the public `AgentExecutionService.resume()` path or prove that work continues exactly once. The PostgreSQL value-store test creates its table and indexes directly in test setup. The production adapter exposes `verifySchema()`, and `PostgresExecutionCheckpointReadinessCheck` invokes it as a read-only readiness probe; neither component creates or migrates the schema. The migration must be applied externally before deployment, and startup migration/provisioning remains the deployment's responsibility.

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

**Checkpoint FQN correction:** the old same-FQN declaration in `andalus-engine` has been removed from current Framework main. The engine snapshot port is now `tech.kayys.andalus.engine.snapshot.EngineSnapshotStore`; the Runtime-SPI `tech.kayys.andalus.execution.CheckpointStore` remains a distinct legacy `AgentContext` store. Do not report the historical engine/Runtime-SPI FQN collision as a current source defect. The unresolved issue is semantic overlap and Runtime's dual checkpoint write/read path, which requires writer/reader/codec/store mapping and a migration decision.

Other descriptor, execution-context, registry and inference-planner overlaps still require declaration/implementation/consumer inventories before selecting canonical owners.

### 3.5 Model orchestration

The existing `docs/architecture/MODEL_ORCHESTRATION.md` establishes Andalus as owner of cross-provider model catalogs, capability matching, routing modes, policy, budgets, multi-model planning, and normalized usage telemetry. AQLI remains an optional execution backend; Aljabr owns reusable compute primitives.

Preserve the distinction between capability routing, model routing, and agent routing. Exact provider/model pins are hard constraints; never silently substitute a different target. Deterministic policy and authorization remain authoritative. Model-assisted proposals are optional, bounded, validated, and advisory.

Before adding more model APIs, reconcile existing Framework inference/catalog contracts and Runtime composition. Do not create a second provider SPI, model registry, capability registry, planner, or workflow DAG.

### 3.6 Current CI and dependency-resolution blocker (2026-12-16)

The current Runtime main commit `639b1cec22c1a85cbbc73c8caa8ed30b14c17b82` has failing GitHub Actions evidence:

- CI run **#793** on main completes repository checkout, Java 25 setup, Framework schema bootstrap, AQLI/Gamelan dependency bootstrap, and Framework dependency installation.
- The `Verify shadow worker protocol, codec, engine, and process transport` step then fails while Maven constructs the project model for `modules/vector/andalus-vector-pgvector`.
- Exact error: `io.smallrye.reactive:vertx-mutiny-clients` has no managed version. The full Runtime build/test step is skipped.
- Publish run **#379** fails in the all-modules build; Javadoc run **#379** fails while installing the Runtime reactor. Neither is release evidence.
- PR #302 changed the group ID from `io.vertx` to `io.smallrye.reactive`, but did not correct the missing version-management problem.
- Source inspection shows `PgVectorStore` imports `io.vertx.mutiny.pgclient.PgPool`. The direct dependency should be the concrete PostgreSQL Mutiny client artifact, not the aggregate `vertx-mutiny-clients` POM. A focused draft fix is proposed in [PR #304](https://github.com/andalus-ai/andalus/pull/304), replacing it with `io.smallrye.reactive:smallrye-mutiny-vertx-pg-client`.

**Validation status:** PR #304 is draft. CI #794 verifies that the shadow-worker protocol/codec/engine/process step now passes on that branch, but the full Runtime build fails later in andalus-api-grpc because generated/contract types including AndalusClient, AndalusPlatformApi, AndalusCommandApi, and WorkbenchCommandQuery cannot be resolved. The original Maven model blocker is bypassed on the PR branch, but the Runtime reactor remains red. Inspect gRPC contract generation/dependency wiring separately; do not classify this later failure as a Quarkus 4 regression without evidence.

### 3.7 Checkpoint JDBC transaction ownership

A second JDBC transaction-ownership issue is confirmed in the active PostgreSQL checkpoint adapter:

- `PostgresExecutionCheckpointValueStore.save()` and `delete()` borrow a connection from the configured `DataSource`.
- Both paths read the previous auto-commit state, unconditionally call `setAutoCommit(false)`, and then commit.
- If the borrowed connection already has auto-commit disabled because it belongs to a host-managed transaction, the checkpoint store can commit work outside its ownership boundary.
- This is separate from Runtime PR #298, which fixed the analogous problem in `JdbcAgentRuntimeRegistrationStore`; that change does not cover this checkpoint adapter.

Treat this as a **P1 persistence safety issue**. Draft [PR #306](https://github.com/andalus-ai/andalus/pull/306) applies the same fail-closed ownership rule to both checkpoint save and delete and adds a Docker-independent regression test. The test must prove rejection happens before SQL, commit, rollback, or auto-commit mutation. CI must verify the change before it is considered resolved. CI #796 currently fails before reaching this test because the branch still contains the old un-managed Mutiny coordinate; rerun after PR #304 is integrated or stack the fix on the corrected dependency branch.

### 3.8 Quarkus 4 compatibility and platform alignment

A repository-wide POM inventory confirms that the Quarkus 4 migration is already partially present; this is not a first-time 3.x-to-4.x version bump:

- Runtime root pom.xml declares quarkus.platform.version=4.0.1 and maven.compiler.release=25.
- Framework root pom.xml also declares Quarkus 4.0.1 and Java 25. Framework has an explicit andalus-inference-provider-bridge-quarkus module using quarkus-arc; portable Framework contracts must remain free of Quarkus APIs and runtime dependencies.
- Runtime's Quarkus-facing modules include the REST adapter (quarkus-rest-jackson), gRPC adapter (quarkus-grpc), CDI runtime adapter (quarkus-arc), and PostgreSQL vector adapter (quarkus-reactive-pg-client plus Mutiny client APIs). The agent runner exists but is commented out of the active root reactor.
- Runtime and Framework CI bootstrap already uses Java 25/GraalVM 25. The Quarkus 4 minimum is Java 21; Java 25 is the recommended baseline.
- POM inspection found explicit Jackson 2 coordinates (jackson-databind, and in the agent runner jackson-datatype-jsr310) in Runtime and the Framework provider bridge. This is a migration-review item, not proof of incompatibility: Quarkus 4's platform uses Jackson 3, so inspect imports, serializers, CDI mapper injection, persisted JSON formats, and any intentional Jackson 2 isolation before changing APIs or dependencies.
- The pgvector module's aggregate io.smallrye.reactive:vertx-mutiny-clients coordinate is not version-managed under the current platform. PR #304 changes it to the concrete PostgreSQL Mutiny client artifact. Its CI run #794 passed the shadow-worker verification step but the full reactor later failed compiling andalus-api-grpc because several Andalus gRPC contract/client symbols were unresolved. Therefore the POM/model blocker is bypassed on that branch, but the full build remains red and Quarkus compatibility is not yet established.
- PR #306 is based directly on main, so CI run #796 still fails at Maven model construction on the old aggregate Mutiny coordinate before reaching the transaction-ownership test. Re-run it after the pgvector dependency correction is integrated or explicitly stack it on the corrected dependency branch.

Quarkus 4.0.2 was released on 2026-12-10 as the current 4.0 maintenance patch. Draft alignment PRs were opened independently in both repositories: Runtime #307 (https://github.com/andalus-ai/andalus/pull/307) and Framework #323 (https://github.com/andalus-ai/andalus-framework/pull/323). They change only the platform BOM version from 4.0.1 to 4.0.2; no source/API migration is implied, and both require their respective CI validation.

**Required Quarkus 4 exit evidence (not yet complete):**

1. All active Maven reactor modules resolve against one aligned Quarkus 4.0.x platform BOM; no unmanaged Vert.x/Mutiny coordinates or hand-pinned transitive platform versions remain without an explicit reason.
2. Review Vert.x 5 and reactive SQL client source usage, especially PgPool, Mutiny wrappers, connection lifecycle, and reactive transaction behavior.
3. Review Jackson 3 package/API changes, CDI JsonMapper injection/customizers, serialization compatibility, and explicit Jackson 2 dependencies. Preserve persisted checkpoint/event formats through versioned codecs rather than incidental mapper defaults.
4. Review Jakarta REST 4, gRPC's move onto the main HTTP server/port, TLS configuration, REST client response handling, and API compatibility.
5. Review Hibernate ORM 8 / Hibernate Reactive 5.1 and persistence schema behavior for every active persistence module.
6. Build and test REST, gRPC, CDI, reactive PostgreSQL/vector, and optional Quarkus bridge modules on Java 25; run native-image builds for supported executable profiles.
7. Verify container base-image assumptions, health/readiness, metrics/tracing, and deployment configuration against the Quarkus 4 runtime.
8. Keep Quarkus optional at the Framework boundary. The portable Framework modules must build and be consumable without a Quarkus runtime; only the explicit Quarkus bridge may depend on Quarkus APIs.

The Quarkus 4 migration must be treated as a dedicated M0/M4 compatibility workstream. Do not mark it complete because the root BOM says 4.x.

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

This audit document is not a build or test result. Current evidence as of 2026-12-16:

- Runtime default branch inspected at `639b1cec22c1a85cbbc73c8caa8ed30b14c17b82`; Framework default branch inspected at `6ec2d680ed931c9a5ada8e6584a17345b8d57f7f`.
- Runtime PRs #298–#303 and Framework PR #321 are merged. Merge status is recorded separately from test/CI validation.
- Current Runtime CI run #793 fails at the shadow-worker verification step during Maven model construction because `io.smallrye.reactive:vertx-mutiny-clients` has no managed version. The full build/test step is skipped.
- Current Runtime publish run #379 fails during the all-modules build; Javadoc run #379 fails while installing the Runtime reactor. No successful release/package/Javadoc evidence is established.
- Draft PR #304 proposes the concrete `smallrye-mutiny-vertx-pg-client` dependency based on the actual `PgPool` import. CI run #794 passed the shadow-worker protocol/codec/engine/process verification step but failed later compiling `andalus-api-grpc`; the full Runtime build/test is not green.
- Draft PR #306 addresses the separate PostgreSQL checkpoint JDBC transaction-ownership defect. CI run #796 failed at Maven model construction on the un-managed aggregate Mutiny dependency before reaching the target test; this is a branch-baseline blocker, not validation of the transaction fix.
- Source-level inspection confirms the public resume path restores context and verifies checkpoint ownership, but constructs the execution with no restored `AgentDefinition` and an empty provider list. `DefaultAgentExecution.resume()` only transitions PAUSED → RUNNING; it does not restart the ReAct loop. Pause also does not coordinate a cooperative safe point with in-flight model/tool work.
- Framework current source no longer contains the former engine/Runtime-SPI `tech.kayys.andalus.execution.CheckpointStore` FQN collision. Runtime still writes both lifecycle and legacy AgentContext checkpoint representations sequentially and retains a legacy fallback read path.
- No local Maven build, unit test, integration test, native-image build, benchmark, security scan, SBOM, or deployment test was run in this audit session. CI failures must not be represented as passing tests.

Do not claim production readiness until the relevant M0–M5 exit criteria have passing, reproducible evidence.

## 9. Next source-audit deliverables

1. Runtime/Framework module and public API inventory.
2. Canonical ownership matrix for lifecycle, checkpoint, context, descriptor, capability, provider, and registry contracts.
3. Resolved dependency and duplicate-class evidence.
4. Cross-repository compatibility matrix and build baseline.
5. Prioritized implementation PRs with focused scope and regression tests.

No production-grade claim should be made until the relevant exit criteria have passing evidence.
