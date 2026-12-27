# Andalus Foundation Consolidation Audit

**Status:** M0 evidence reconciliation in progress; source-level audit and current CI baseline refreshed 2026-12-16  
**Audit date:** 2026-12-16  
**Repositories:** [andalus](https://github.com/andalus-ai/andalus) and [andalus-framework](https://github.com/andalus-ai/andalus-framework)  
**Default branch baseline:** Runtime `0a4092dcff723440b21c64763ac7c3b7fab2a4a5` (main inspected 2026-12-16); Framework current main is Quarkus 4.0.2-aligned (see Framework CI evidence below)  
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
| [#302](https://github.com/andalus-ai/andalus/pull/302) | Mutiny Vert.x dependency coordinate correction | Merged; the later PR #304 replaced the aggregate coordinate with the concrete PostgreSQL Mutiny client artifact. |
| [#303](https://github.com/andalus-ai/andalus/pull/303) | Runtime foundation audit baseline | Documentation-only; no source build or tests. |
| [#304](https://github.com/andalus-ai/andalus/pull/304) | Replace aggregate Mutiny clients POM with concrete PostgreSQL client artifact | Merged; CI #794 passed shadow-worker verification and later exposed a separate unresolved gRPC API facade mismatch. |
| [#306](https://github.com/andalus-ai/andalus/pull/306) | Protect PostgreSQL checkpoint JDBC transaction ownership | Merged; regression test was subsequently fixed by PR #309, and current-main CI #811 is the validation run. |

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

The Runtime parent currently targets Java 25 and imports Quarkus 4.0.2. Quarkus must remain an optional Runtime integration and must not leak into portable Framework contracts. The root reactor includes API, runtime, feature, tool, and CLI modules, while some modules are explicitly excluded with comments.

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

### 3.6 Dependency and Quarkus 4.0.2 alignment — merged

Runtime PR #304 merged the concrete `io.smallrye.reactive:smallrye-mutiny-vertx-pg-client` dependency. Current main's `modules/vector/andalus-vector-pgvector/pom.xml` uses that artifact directly for the `io.vertx.mutiny.pgclient.PgPool` API. The previous unmanaged `vertx-mutiny-clients` coordinate is no longer present in the current module POM.

Runtime PR #307 and Framework PR #323 both merged Quarkus platform BOM 4.0.2. Framework PR #323 CI run #697 and targeted contract build #623 succeeded. Runtime PR #307 CI run #802 failed during Maven model construction against its earlier branch/base snapshot, which still contained the old Mutiny coordinate; it is not a valid test of the corrected current main.

**Interpretation:** Quarkus 4.0.2 BOM alignment is complete in both repositories. Runtime Quarkus 4 compatibility is not complete: the current Runtime CI must pass its dependency bootstrap, focused tests, full Maven reactor, and executable/native paths before the migration can be called validated.

### 3.7 Checkpoint JDBC transaction ownership — merged, regression test compile pending

Runtime PR #306 merged the guard that rejects a borrowed JDBC connection when auto-commit is already disabled, protecting host-managed transaction ownership in both checkpoint `save()` and `delete()` paths.

Runtime push CI run #808 on commit `50a41124754aa0853877dc1a59f7b835171f47e5` reached Runtime Core test compilation and failed because `PostgresExecutionCheckpointValueStoreConnectionOwnershipTest` lacked an import for `ExecutionCheckpointEnvelopeCodec`. Runtime PR #309 merged the missing import. The next main run #812 on `0a4092dcff723440b21c64763ac7c3b7fab2a4a5` passed bootstrap, Framework dependency installation, shadow-worker verification and the checkpoint test compilation, then failed compiling `andalus-api-grpc` due unresolved legacy packages/types in `AndalusGrpcService` (`tech.kayys.andalus.client`, `command`, `workbench`; `AndalusAqliSdk`, `AndalusPlatformApi`, `AndalusCommandApi`, `WorkbenchCommandQuery`). This confirms the checkpoint import blocker is cleared but the full Runtime reactor is still red on a separate gRPC API facade mismatch.

Runtime PR #309 is merged. The follow-up current-main CI run #811 has completed external dependency/bootstrap steps, Framework dependency installation and the shadow-worker protocol/codec/engine/process verification. Its all-modules Build and Test step is currently in progress; the final result is not yet available. Do not treat the transaction fix as fully validated until those steps pass.

### 3.8 Quarkus 4 compatibility exit criteria

Both Runtime and Framework now declare Quarkus 4.0.2 and Java 25. The remaining compatibility review is substantive, not a BOM update:

- Review Vert.x 5 and reactive SQL client source usage, including `PgPool`, Mutiny wrappers, connection lifecycle and transaction behavior.
- Review Jackson 3 package/API changes, CDI `JsonMapper` injection/customizers, serializer compatibility, explicit Jackson 2 dependencies and persisted JSON formats. Keep versioned checkpoint/event codecs stable rather than relying on mapper defaults.
- Review Jakarta REST 4, REST client response handling, gRPC transport/server integration, TLS and HTTP/2 deployment assumptions.
- Review Hibernate ORM 8 / Hibernate Reactive 5.1 and persistence/schema behavior for every active persistence module.
- Build and test REST, gRPC, CDI, reactive PostgreSQL/vector and the optional Framework Quarkus bridge on Java 25; run native-image builds for supported executable profiles.
- Verify container base images, health/readiness, metrics/tracing and deployment configuration.
- Preserve the Framework boundary: portable Framework modules must build and be consumable without Quarkus; only the explicit Quarkus bridge may depend on Quarkus APIs.

### 3.9 gRPC API surface compile follow-up

Earlier Runtime PR #304 CI run #794 passed the shadow-worker verification step but failed later in `andalus-api-grpc` compilation. The compiler reported missing packages/types imported by `AndalusGrpcService`: `tech.kayys.andalus.client`, `tech.kayys.andalus.command`, and `tech.kayys.andalus.workbench`, including `AndalusAqliSdk`, `AndalusPlatformApi`, `AndalusCommandApi` and `WorkbenchCommandQuery`.

Source inventory shows the current in-repository SDK entry point is `tech.kayys.andalus.sdk.client.AndalusClient`, with a different API surface. The gRPC service imports an older/different facade. The active `andalus-api-grpc/pom.xml` does not declare an explicit dependency for the old package facade, and the CI bootstrap publishes AQLI artifacts under `tech.kayys.aqli`, not the missing `tech.kayys.andalus.*` package namespace.

Do not fix this by blindly adding `andalus-sdk` or an arbitrary AQLI dependency: the package and API mismatch must first be resolved against the intended product contract. Decide whether the gRPC service should be rewritten against the current `andalus-sdk` APIs, or whether a separately versioned compatibility artifact is an intentional dependency. Preserve existing RPC behavior and add a compile-level contract test. Current-main CI #812 after PR #309 reached the gRPC module and confirmed the separate facade mismatch remains.

### 3.10 Current Runtime CI state

- Runtime push CI run #808 on `50a41124754aa0853877dc1a59f7b835171f47e5` completed external bootstrap and failed in `andalus-runtime-core` test compilation due the missing codec import described above. The all-module build step was skipped.
- Runtime PR #309 merged the missing import. Current-main CI run #812 passed bootstrap and shadow-worker verification, then failed compiling `andalus-api-grpc` on unresolved legacy facade packages/types. The checkpoint import failure is cleared; the full reactor remains red.
- Framework Quarkus 4.0.2 PR CI run #697 and targeted contract build #623 succeeded.
- No successful current-main full Runtime reactor, native-image build, publish, Javadoc or deployment validation is established by this evidence.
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

Current evidence as of 2026-12-16:

- Runtime main inspected at `50a41124754aa0853877dc1a59f7b835171f47e5`; Runtime root POM declares Quarkus 4.0.2 and Java 25.
- Framework PR #323 merged Quarkus 4.0.2; CI run #697 and targeted contract build #623 succeeded.
- Runtime PRs #304, #306 and #307 merged. The pgvector module now uses the concrete Mutiny PostgreSQL client artifact; the checkpoint JDBC transaction-ownership guard is present; Runtime BOM is 4.0.2.
- Runtime push CI #808 failed in test compilation due a missing import in `PostgresExecutionCheckpointValueStoreConnectionOwnershipTest`. PR #309 merged the import fix; current-main CI #812 has passed bootstrap and shadow-worker verification but failed in `andalus-api-grpc` compilation on the separate legacy facade mismatch.
- Runtime PR #304 CI #794 also recorded a later gRPC compile failure due unresolved older `tech.kayys.andalus.client`, `command`, and `workbench` APIs. This remains a separate source/API alignment task; current-main CI has not yet reached that module after the latest changes.
- The public `AgentExecutionService.resume()` path still does not reconstruct the agent definition/provider set or restart the ReAct loop; `DefaultAgentExecution.resume()` remains a status-only transition. Pause still lacks a cooperative safe-point protocol.
- Framework no longer contains the former engine/Runtime-SPI checkpoint FQN collision. Runtime still writes lifecycle and legacy AgentContext checkpoint representations sequentially and retains a legacy fallback read path.
- No local Maven build/test, full current-main Runtime reactor pass, integration test, native-image build, benchmark, security scan, SBOM or deployment test was run in this audit session.

Do not claim production readiness until the relevant M0–M5 exit criteria have passing, reproducible evidence.
## 9. Next source-audit deliverables

1. Runtime/Framework module and public API inventory.
2. Canonical ownership matrix for lifecycle, checkpoint, context, descriptor, capability, provider, and registry contracts.
3. Resolved dependency and duplicate-class evidence.
4. Cross-repository compatibility matrix and build baseline.
5. Prioritized implementation PRs with focused scope and regression tests.

No production-grade claim should be made until the relevant exit criteria have passing evidence.


### 3.11 Durable execution recovery design — next P0 implementation baseline

Runtime source was re-inspected after PRs #309 and #310 merged. The confirmed execution gap is unchanged: `AgentExecutionService.resume()` still reconstructs with a null `AgentDefinition` and empty provider list; `DefaultAgentExecution.resume()` still only changes PAUSED to RUNNING; `pause()` still checkpoints without a cooperative safe point. The REST `AgentResource` still exposes run/stream but no resume endpoint.

The new design baseline is `docs/architecture/DURABLE_AGENT_EXECUTION_RECOVERY_DESIGN.md`. It defines the required immutable execution descriptor, continuation cursor, write-ahead tool invocation protocol, cooperative pause, fencing, resume algorithm, failure-injection test matrix and staged implementation sequence. This is a design/documentation change, not an implementation or proof of recovery.

Important boundary decision: the REST module's `AgentDefinitionResolver` is transport-facing and must not become a Runtime Core dependency. Before adding a recovery resolver, map the authoritative agent-definition persistence/revision owner and current provider/tool version sources. Add a Framework contract only if the portable lifecycle semantics are genuinely missing; keep durable resolution, leases, invocation ledger and recovery scheduling in Runtime.

**Current validation:** no source code or runtime behavior changed in this design step. Runtime CI #811 remains in progress; publish run #384 is in progress; Javadoc run #384 was cancelled. No full Runtime reactor, PostgreSQL restart-resume, fencing, or no-duplicate-side-effect validation is established.


### 3.12 Recovery reconstruction source map — R0 partial

The follow-up source map narrows the unresolved reconstruction problem:

- `RuntimeAgentClient` calls CDI `AgentDefinitionResolver` for new runs. The repository contains the resolver interface in the REST module, but no in-repository implementation or versioned persistent store for the `tech.kayys.andalus.core.AgentDefinition` used by `AgentExecutionService` was found in the Runtime source tree.
- The separate `runtime/andalus-runtime/AgentRegistry` is a generic registry for `tech.kayys.andalus.definition.AgentDefinition`; it is a different type and is not the execution definition repository.
- `AgentExecutionService.create()` gathers the current CDI `Provider` beans on each new execution. It does not persist a provider configuration revision or immutable provider-set identity in the lifecycle checkpoint.
- Tool execution is injected through `AgentToolExecutor`; the inspected checkpoint metadata does not contain a versioned tool capability manifest or durable per-invocation intent/outcome ledger.
- The request is carried in `AgentContext`, but recovery substitutes `ExecutionBudget.balanced()` instead of restoring the effective budget/deadline/retry state.
- The lifecycle envelope records attempt identity, status, phase, iteration, context and metadata; the inspected path has no durable ReAct continuation cursor or execution-worker fencing generation.

This is a Runtime repository source-inventory result, not proof that host applications lack external agent-definition persistence. The next implementation must define a host-owned revision-aware resolver seam without creating a Runtime Core → REST dependency or confusing the legacy generic AgentRegistry with the execution definition owner.


### 3.13 R1 Framework contract reconciliation — source-level decision

The paired Framework source audit has identified existing contracts and explicitly rejected a new generic checkpoint/recovery SPI:

- Reuse Framework `ExecutionCheckpoint` and `CheckpointStore` as the portable immutable envelope/store port. Runtime owns the agent-specific versioned payload DTO, codec and durable adapter.
- Do not use generic `ExecutionDurableState`/`ExecutionCursor` as a substitute for ReAct conversation and tool continuation state.
- Do not conflate `ExecutionLifecycle`, `ExecutionLifecycleState`, `ExecutionState` and `ExecutionStatus`; their scopes differ and a canonical persisted mapping is not yet approved.
- `CheckpointRestorer` is a generic restoration seam, not a complete agent resume service.
- `ResourceLease` is scoped to a physical resource, not an execution-worker fencing generation.
- `ModelDeploymentRegistry` and `ToolResolver` resolve current runtime objects; neither supplies immutable historical provider/tool revisions or side-effect idempotency.
- Framework `AgentDefinition` is a value object, not a revision repository. A host-owned tenant-scoped immutable revision resolver is required.

The detailed evidence and contract dispositions are in Framework PR documentation: `docs/architecture/EXECUTION-RECOVERY-CONSUMER-MAP.md` section 12. R1 is a documentation/source-audit decision only; no public Framework or Runtime API changed. Runtime implementation remains blocked on host-owned agent-definition and provider-configuration revision sources.


### 3.14 Current-main CI #812 — checkpoint import cleared, gRPC facade blocker confirmed

Runtime CI run #812 (main commit `0a4092dcff723440b21c64763ac7c3b7fab2a4a5`) passed the external dependency bootstrap, Framework dependency installation and shadow-worker protocol/codec/engine/process tests. It progressed beyond Runtime Core test compilation, confirming that PR #309's missing import is no longer the active blocker. The all-modules build then failed at `api/andalus-api-grpc` because `AndalusGrpcService` imports absent legacy packages/types:

- `tech.kayys.andalus.client`
- `tech.kayys.andalus.command`
- `tech.kayys.andalus.workbench`
- `AndalusAqliSdk`, `AndalusPlatformApi`, `AndalusCommandApi`, `WorkbenchCommandQuery`

This is a separate gRPC contract/facade alignment task, not evidence of a Quarkus 4 or checkpoint storage defect. Do not fix it by adding an arbitrary dependency. First decide whether the gRPC service should adapt to the current `andalus-sdk` client API or depend on a deliberately versioned compatibility facade, then preserve RPC semantics with compile-level and behavior tests.


### 3.15 R2 host-owned definition revision resolver — implementation gate

R1 established that Framework does not own agent-definition persistence. Runtime source confirms the REST `AgentDefinitionResolver` returns only `Optional<AgentDefinition>`; it does not return immutable revision identity or content digest. No in-repository implementation or versioned persistent store for the execution `core.AgentDefinition` was found.

The next source change must define a Runtime integration resolver with two operations: resolve the exact current revision at execution creation and resolve the exact captured revision at recovery. The returned snapshot must carry tenant ID, agent ID, immutable revision ID, canonical content digest, exact definition object and source identity. The current resolver result and executed definition must be the same snapshot; a later lookup of "latest" is not acceptable.

Provider configuration revisions and tool version/idempotency manifests remain separate requirements. Existing CDI provider beans and Framework `ToolResolver` are current-dispatch mechanisms, not historical recovery records.

**No source implementation is approved yet:** the authoritative host repository and its revision/deletion/tenant semantics have not been identified. A default resolver backed by mutable in-memory state would create false durability. Executions without an immutable revision source must be marked non-resumable; legacy authenticated checkpoints must fail closed.


## 12. M1 durable agent recovery and post-merge CI reconciliation (2026-12-19)

### Merged persistence changes — validation remains incomplete

- Runtime PR [#304](https://github.com/andalus-ai/andalus/pull/304) is merged. Its associated CI run [#49800434049](https://github.com/andalus-ai/andalus/actions/runs/49800434049) failed during the all-module build at `andalus-api-grpc` compilation. The compiler cannot resolve `tech.kayys.andalus.client`, `tech.kayys.andalus.command`, `tech.kayys.andalus.workbench`, and related facade types used by `AndalusGrpcService`. The focused shadow-worker tests in that run passed, but the full reactor did not.
- Runtime PR [#306](https://github.com/andalus-ai/andalus/pull/306) is merged. Its associated CI run [#49800816461](https://github.com/andalus-ai/andalus/actions/runs/49800816461) failed in the shadow-worker verification step before reaching the Runtime build. At that historical PR-head revision, Maven model validation reported an unmanaged `io.smallrye.reactive:vertx-mutiny-clients` dependency in `andalus-vector-pgvector` (POM line 49). The current main POM has since been corrected to the concrete `smallrye-mutiny-vertx-pg-client` artifact, and the current main CI run no longer reports this POM model error. Treat the #306 CI failure as historical evidence, not a current blocker.
- The current Runtime main CI run [#50429597992](https://github.com/andalus-ai/andalus/actions/runs/50429597992), inspected 2026-12-19, still fails compiling `andalus-api-grpc` because its Framework facade packages/types are absent from the compile classpath. The blocker is therefore current, not merely historical PR CI.
- Merge status is not build evidence. Neither PR #304 nor #306 is considered fully verified by these workflow results.

### M1 recovery finding remains P0

The current source still constructs resumed `DefaultAgentExecution` instances with a null `AgentDefinition` and an empty provider list, then calls a status-only `resume()`. The normal `execute()` entry point expects PENDING → RUNNING and is not a continuation path after PAUSED → RUNNING. The ReAct loop is not restarted. The existing codec stack is valuable and must be reused, but no lossless adapter to the Framework execution checkpoint envelope and no complete continuation cursor have been confirmed.

The proposed Runtime implementation contract is documented in [DURABLE_AGENT_EXECUTION_RECOVERY.md](DURABLE_AGENT_EXECUTION_RECOVERY.md). It deliberately reuses the Framework `andalus-execution-api` checkpoint envelope and store, and keeps ReAct continuation, runtime resolvers, fencing, persistence and tool-side-effect reconciliation in Runtime. No new generic Framework recovery SPI is proposed.

### M1 sequencing

1. Repair the current Runtime build baseline: fix the gRPC Framework dependency/bootstrap closure. The pgvector aggregate Mutiny dependency failure seen on the #306 PR head is no longer present in the current main POM.
2. Add characterization tests for the actual public resume path, safe pause ordering, dual-store partial failure and callback races.
3. Reuse the current AgentContext codecs and implement the Runtime-to-Framework checkpoint adapter with schema, sequence, integrity and migration tests.
4. Resolve immutable agent-definition and provider/model/tool revisions through host-owned resolvers; do not persist live objects or secrets.
5. Implement cooperative safe points, tool invocation reconciliation and execution-worker fencing.
6. Prove process restart recovery against the declared durable store before advertising durable resume.

No Runtime production behavior was changed by the M1 design document.



### 12.1 Post-merge clarification — gRPC facade is a cross-transport ownership gate (2026-12-19)

The follow-up inspection of the Framework repository and the decoded CI job log narrows the gRPC failure diagnosis. Runtime CI run [#50437624954](https://github.com/andalus-ai/andalus/actions/runs/50437624954), associated with the M1 design PR head, completed the Framework/schema/AQLI/Gamelan bootstrap and the focused shadow-worker verification successfully, then failed in the all-module Maven build. The compiler reports that `tech.kayys.andalus.client`, `tech.kayys.andalus.command` and `tech.kayys.andalus.workbench` do not exist on the `andalus-api-grpc` compile classpath.

This is not safely repaired by adding the orphan `andalus-command` artifact or restoring `tech.kayys.andalus:andalus-aqli-sdk`:

- `AndalusGrpcService` imports the legacy client/platform/command/workbench facade. The current Runtime `andalus-sdk` is a different API surface and is not a drop-in replacement.
- REST `PlatformResource` and `CommandResource`, plus the Runtime CLI, consume the same legacy facade family. A gRPC-only dependency fix would leave the other transports unresolved or semantically divergent.
- Framework `framework/andalus-command` is not included in the default Framework reactor. Its POM declares a parent version that does not match the parent reached by its relative path, has no dependencies for its imported client/workbench types, and its sources refer to legacy types whose declarations were not found in the current Framework source tree.
- The current Framework command helper is not an authoritative command registry or host application service. Its discovery utility filters a supplied workbench model; it does not own command registration, tenant scope, persistence or authorization.

**Corrected implementation order:** treat this as a cross-transport application-boundary migration. First freeze REST/protobuf/CLI compatibility evidence and identify historical artifact ownership and supported consumers. Then identify transport-neutral semantic owners for Runtime status/readiness, host-owned product catalog/profile metadata, SDK-boundary metadata and host command/workbench discovery. Define only the minimal application ports in their owning layer, then migrate REST, gRPC and CLI together with parity, authorization, tenant-isolation and unavailable/empty-state tests. Do not add the old SDK, activate the orphan command module, invent compatibility classes or remove existing wire contracts as a CI workaround.

This correction supersedes item 1 in the earlier **M1 sequencing** list above: the current CI blocker is not a simple missing Framework dependency/bootstrap entry. It is gated on resolving the shared legacy facade's source and semantic ownership. M1.0 characterization work may proceed independently, but full-reactor green status remains a separate prerequisite before recovery implementation is merged.

**Validation:** decoded workflow job logs for run #50437624954; inspected Runtime gRPC POM/service and root POM; inspected Framework command POM/source/README and default reactor; reviewed the existing REST/gRPC/CLI ownership audit. Documentation only; no Maven build or tests are claimed.
