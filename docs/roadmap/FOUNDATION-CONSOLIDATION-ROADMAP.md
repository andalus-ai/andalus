# Andalus Foundation Consolidation Roadmap

**Status:** Active audit and architecture-consolidation programme  
**Created:** 2026-12-24  
**Scope:** `andalus-ai/andalus` and `andalus-ai/andalus-framework`  
**Current baseline:** Both repositories' default branches, inspected 2026-12-24  
**Purpose:** Establish one coherent foundation for multiple independent products while preserving modularity, compatibility, and independent artifact consumption.

> This roadmap is an evidence-led engineering plan. A finding marked **verified** means the referenced source was inspected; it does not mean a build or runtime behavior was executed. No local Maven build, effective-POM generation, dependency-tree resolution, or test suite was run for the findings recorded in this initial entry.

---

## 1. Strategic direction

### 1.1 Product and foundation principle

**One foundation, multiple independent products.**

Andalus should provide reusable agentic contracts, execution semantics, runtime capabilities, security boundaries, extension points, and operational infrastructure. Independent products may extend it with product-owned behavior, domain models, tools, skills, agent strategies, workflows, and user experiences.

The foundation must not absorb product-specific semantics. Product extensions must use explicit extension points and remain subject to Andalus security, authorization, identity, and execution-lifecycle guarantees.

### 1.2 Repository direction

The preferred target is **one Andalus repository containing a modular Maven multi-module foundation**, subject to the source-backed module ownership and migration audit.

This is repository consolidation, not architectural flattening:

- Keep meaningful module and package boundaries.
- Preserve independent Maven artifacts where they provide real API, dependency, release, or consumer value.
- Do not merge modules merely to reduce the module count.
- Keep portable contracts distinct from runtime implementations and infrastructure adapters.
- Keep product repositories independent consumers/extensions.
- Preserve external artifact coordinates and compatibility through a planned migration; do not perform a flag-day move or silently break downstream consumers.

The current two-repository split is a coordination cost, but repository consolidation must not be used to bypass the module-boundary audit.

### 1.3 Agreed platform boundaries

| Area | Foundation responsibility | Explicit boundary |
|---|---|---|
| Agent and execution | Reusable agent contracts, execution semantics, lifecycle and security invariants | Product-specific agent behavior remains product-owned |
| Inference | Provider-neutral contracts and composition points | AQLI and vendor/model integrations remain optional |
| Workflow | Agentic execution integration and reusable contracts | Gamelan remains an independently usable workflow engine |
| Persistence and recovery | Portable state/checkpoint contracts and recovery semantics | Runtime owns durable stores, codecs, leases, fencing and infrastructure |
| UI and business processes | Stable APIs needed by consumers | Wayang owns visual design, BPMN/DMN/EIP and publishing |
| Scientific computation | Generic extension surfaces only | Aljabr owns numerical/scientific semantics |
| Gateway and identity | Trusted execution/security contracts | Iket and deployment-specific identity/gateway wiring remain adapters/integrations |

---

## 2. Baseline findings (2026-12-24)

### FND-001 — Framework and Runtime were separate Maven build/release boundaries (source reactor consolidated; legacy repository archived)

**Status:** Source/build ownership consolidated in the monorepo; package compatibility and full clean-reactor proof remain open  
**Priority:** P0 — build and release integrity

**Updated evidence (2026-12-26)**

- The `andalus-ai/andalus` root POM includes `framework` as its first Maven module, before API, Runtime, feature and CLI consumers.
- The nested `framework/pom.xml` builds Framework modules under the unified root parent.
- The active root publish workflow builds and deploys Framework and Runtime from the unified reactor to `https://maven.pkg.github.com/bhangun/andalus` (the canonical source repository is `andalus-ai/andalus`, but the configured package owner remains `bhangun`).
- GitHub repository metadata confirms that the former `andalus-ai/andalus-framework` repository is archived and read-only. Attempts to create a branch and update files there were rejected by GitHub.
- The archived repository still contains a root POM targeting `https://maven.pkg.github.com/andalus-ai/andalus-framework` and a historical publisher workflow with `main` push and manual-dispatch triggers. Because the repository is archived, do not treat that workflow as an editable or supported release path; do not manually dispatch it.
- Legacy PR #341 and PR #342 remain open in the archived repository. They cannot be merged there; PR #342 is also marked dirty. Their useful policy changes must be revalidated and ported to the active monorepo rather than repaired in the archive.
- The former GitHub Packages endpoint may still contain versions consumed by downstream builds. Package retention, external consumers and compatibility have not yet been inventoried.

**Impact**

The source repository and active publisher are now unambiguous. The remaining risk is package continuity for existing consumers and whether any old coordinates/endpoints are still used outside the monorepo. A single source repository does not justify deleting historical packages or changing artifact coordinates without a migration plan.

**Decision**

Treat `andalus-ai/andalus` as the only canonical source, Maven reactor and publisher for new Framework and Runtime releases. Preserve existing artifact boundaries and coordinates unless a separately reviewed migration changes them. Do not unarchive the old repository just to merge stale PRs. Do not delete old package versions before consumer inventory and compatibility planning.

**Remaining work**

- [ ] Build the complete root reactor from a clean checkout and clean Maven local repository.
- [ ] Generate effective POMs and resolved dependency trees for Framework and Runtime consumers.
- [ ] Inventory Framework artifact consumers in Wayang, Aljabr, AQLI, Gamelan and other external/product repositories.
- [ ] Inventory packages/versions in the archived repository endpoint and identify whether consumers still resolve them.
- [ ] Define a compatibility or migration policy for consumers of the old endpoint; keep old artifacts intact until that plan is proven.
- [ ] Keep the canonical monorepo distribution endpoints and publisher aligned through CI policy validation.
- [ ] Verify all first-party dependencies resolve to intended reactor artifacts rather than stale local or remote artifacts.

**Acceptance criteria**

- One clean checkout builds all supported Framework and Runtime artifacts without preinstalled sibling-repository artifacts.
- CI builds the intended reactor from a clean Maven repository.
- New artifact publication occurs only through the monorepo root publisher.
- Existing consumers of legacy packages have a documented compatibility path.
- Independently consumed artifacts remain publishable without duplicate or ambiguous ownership.
- No module or historical package is deleted solely to reduce module count.

### FND-002 — Quarkus 4.0.2 parent policy conflicts with Quarkus 3.32.2 child pins

**Status:** Verified from current source  
**Priority:** P0 — build/runtime compatibility

**Evidence**

- Runtime root [`pom.xml`](https://github.com/andalus-ai/andalus/blob/main/pom.xml) sets `maven.compiler.release=25` and `quarkus.platform.version=4.0.2`, and imports the Quarkus BOM.
- [`runtime/andalus-tool-runtime/pom.xml`](https://github.com/andalus-ai/andalus/blob/main/runtime/andalus-tool-runtime/pom.xml) explicitly pins multiple Quarkus dependencies and test dependencies to `3.32.2`, including Hibernate Reactive Panache, Hibernate Validator, REST/Jackson, REST Client, Vert.x, OpenAPI, Security, Scheduler, Quarkus JUnit, Mockito integration, test security and PostgreSQL reactive client.
- The child module also overrides Jandex plugin version to `3.1.2`, while the parent plugin management sets `3.2.7`.

**Impact**

The child module can resolve a mixed Quarkus dependency graph rather than consistently inheriting the platform BOM. This risks incompatible extension/runtime combinations, build-time augmentation failures, and behavior that differs from other Quarkus 4 modules. The explicit child Jandex version is also a policy divergence requiring verification.

**Decision**

Quarkus 4.0.2 and Java 25 are the current target policy. Do not downgrade the parent or preserve Quarkus 3 pins as accidental compatibility behavior. Child modules should inherit the parent BOM unless a documented, tested exception is approved.

**Work**

- [ ] Search every POM in both repositories for explicit Quarkus versions, old BOM imports, compiler source/target overrides, and plugin version overrides.
- [ ] Classify each explicit version as intentional exception, stale pin, or independent tool version.
- [ ] Remove stale Quarkus child versions and use parent BOM-managed dependencies.
- [ ] Align Quarkus test extensions with the same platform BOM.
- [ ] Review Jandex and other Quarkus build-time plugin versions for platform compatibility.
- [ ] Generate effective POMs and resolved dependency trees for every Quarkus runtime module.
- [ ] Run module tests and the full reactor on Java 25; record exact CI evidence.

**Acceptance criteria**

- No unintended Quarkus 3.x artifacts appear in the resolved Quarkus 4.0.2 runtime dependency graph.
- Every Quarkus exception has an owner, rationale, compatibility note and test.
- Full reactor CI passes on Java 25 with the declared Quarkus 4.0.2 platform.
- No claim of completion is made from POM edits alone; effective dependency resolution and CI must pass.

### FND-003 — The current audit documentation already contains substantial ownership decisions and must be reconciled, not duplicated

**Status:** Verified  
**Priority:** P1 — audit integrity

**Evidence**

- Runtime: [`docs/architecture/FOUNDATION_CONSOLIDATION_AUDIT.md`](https://github.com/andalus-ai/andalus/blob/main/docs/architecture/FOUNDATION_CONSOLIDATION_AUDIT.md).
- Framework: [`docs/architecture/FOUNDATION_CONSOLIDATION.md`](https://github.com/andalus-ai/andalus-framework/blob/main/docs/architecture/FOUNDATION_CONSOLIDATION.md).
- Framework: [`M0-FOUNDATION-AUDIT.md`](https://github.com/andalus-ai/andalus-framework/blob/main/docs/architecture/M0-FOUNDATION-AUDIT.md).
- Framework: [`CONTRACT_INVENTORY.md`](https://github.com/andalus-ai/andalus-framework/blob/main/docs/architecture/CONTRACT_INVENTORY.md).
- Framework: [`CONTRACT_CONSUMER_MAP.md`](https://github.com/andalus-ai/andalus-framework/blob/main/docs/architecture/CONTRACT_CONSUMER_MAP.md).
- Framework: [`DEPENDENCY_ARCHITECTURE_AUDIT.md`](https://github.com/andalus-ai/andalus-framework/blob/main/docs/architecture/DEPENDENCY_ARCHITECTURE_AUDIT.md).

The Runtime root has no `ROADMAP.md` or `docs/ROADMAP.md` at the inspected paths; this file is the new consolidated roadmap entry point.

**Impact**

Recreating already completed analysis would waste effort and can reintroduce stale findings as current defects.

**Decision**

Keep the existing detailed audit documents as historical/source evidence during consolidation. This roadmap is the cross-repository execution tracker. When the repository consolidation is complete, move or reconcile the source records into one canonical documentation tree and mark superseded evidence explicitly.

**Work**

- [ ] Build a cross-reference index from roadmap items to existing audit sections and ADRs.
- [ ] Revalidate each historical finding against current source before carrying it forward.
- [ ] Mark resolved findings as resolved with commit/PR/test evidence.
- [ ] Mark unverified findings as hypotheses or open evidence requests.
- [ ] Avoid parallel competing architecture documents.

### FND-004 — Execution-context collision is historical; checkpoint representations still need coordinated recovery mapping

**Status:** Historical correction verified in current audit records; complete recovery migration remains open  
**Priority:** P1 — execution correctness

**Evidence**

Framework's [`CONTRACT_INVENTORY.md`](https://github.com/andalus-ai/andalus-framework/blob/main/docs/architecture/CONTRACT_INVENTORY.md) and [`CONTRACT_CONSUMER_MAP.md`](https://github.com/andalus-ai/andalus-framework/blob/main/docs/architecture/CONTRACT_CONSUMER_MAP.md) record that invocation-level `ExecutionContext` and graph-level `GraphExecutionContext` are now distinct. The earlier duplicate-FQN issue must not be reopened without evidence of regression.

The same records distinguish:
- execution checkpoint envelope/store in `andalus-execution-api`;
- state checkpoint representation in `andalus-state-api`;
- legacy `AgentContext` checkpoint contract in `andalus-runtime-spi`;
- engine-local `EngineSnapshotStore`.

These represent different payloads and recovery boundaries; they must not be collapsed by name alone.

**Work**

- [ ] Map every checkpoint writer, reader, codec, persistence entity, serializer and recovery path across both repositories.
- [ ] Establish which representation is authoritative for each recovery boundary.
- [ ] Define lossless adapters and schema/version compatibility where migration is required.
- [ ] Prove that resume restores the agent definition, provider/tool revisions, execution context, identity and continuation state—not only a lifecycle flag.
- [ ] Add restart/recovery integration tests against durable storage and verify idempotency, fencing, ownership and tenant isolation.

**Acceptance criteria**

- Every checkpoint representation has an explicit owner, payload schema, versioning policy and lifecycle purpose.
- Resume tests prove actual continuation of work after process restart, not merely status transition.
- Legacy stores are deprecated only after all consumers and compatibility paths are migrated.

### FND-005 — Framework modules are not uniformly portable despite the Framework's portable-foundation goal

**Status:** Existing source-level finding; revalidation required during unified inventory  
**Priority:** P1 — dependency architecture

**Evidence**

The Framework [`DEPENDENCY_ARCHITECTURE_AUDIT.md`](https://github.com/andalus-ai/andalus-framework/blob/main/docs/architecture/DEPENDENCY_ARCHITECTURE_AUDIT.md) records direct Quarkus/CDI and infrastructure coupling in selected modules, including plugin, graph, observability and HITL. The Framework consolidation record also notes that `andalus-runtime-spi` contains concrete defaults/in-memory implementations despite its SPI-oriented description.

**Impact**

Artifact names and repository placement do not guarantee a portable API boundary. A module may be reusable in practice but still bring Quarkus, Mutiny, CDI, persistence, logging or transport dependencies into consumers.

**Decision**

Classify modules by actual source/API/dependency role. Split contracts from adapters only where that creates a real dependency boundary and preserves public compatibility. Do not create a module merely to relocate a few classes.

**Work**

- [ ] For each module, inspect public/protected types, imports, constructors, method signatures, annotations, service registrations and direct dependencies.
- [ ] Generate resolved dependency trees and identify runtime-specific transitive leakage.
- [ ] Classify each module as contract/API, portable core, adapter/integration, runtime implementation, or application.
- [ ] Review `andalus-observability -> andalus-engine` dependency direction and Quarkus/CDI coupling.
- [ ] Review `andalus-runtime-spi` contents and its actual Runtime consumers before moving or splitting anything.
- [ ] Add Maven Enforcer rules for forbidden dependency edges only after the target classification is approved.

**Acceptance criteria**

- Each artifact has a documented responsibility, non-responsibilities, public API surface, allowed dependency direction and test strategy.
- Portable contract artifacts do not expose runtime/infrastructure types unless explicitly documented as part of their contract.
- No dependency is removed until source usage and downstream consumers are accounted for.

---

## 3. Execution plan

### M0 — Establish the trustworthy baseline (in progress)

- [ ] Record exact default-branch commit SHAs for both repositories at audit time.
- [ ] Inventory actual Maven aggregators, active modules, commented modules and separately built applications.
- [ ] Create the module ownership/dependency/consumer matrix.
- [ ] Reconcile existing architecture audit documents and ADRs.
- [ ] Audit Quarkus/Java/compiler/plugin version drift.
- [ ] Capture current CI status and distinguish unit, integration, E2E and packaging evidence.

**Exit gate:** No module is proposed for deletion, merge, rename or relocation until its consumers, public surface and build/release role are mapped.

### M1 — Canonical ownership and dependency graph

- [ ] Resolve API-versus-implementation ownership for execution, state, inference, plugin, observability, HITL, graph and runtime SPI.
- [ ] Confirm Gamelan, AQLI, provider SDKs and infrastructure adapters remain optional integrations.
- [ ] Approve target module classifications and allowed dependency directions.
- [ ] Identify genuinely duplicate responsibilities and choose one canonical implementation/contract.
- [ ] Record ADRs for material ownership changes.

**Exit gate:** Every public concept has one canonical semantic owner; adapters and compatibility paths are explicit.

### M2 — Unified repository and build

- [ ] Design one parent POM and full Maven reactor.
- [ ] Preserve module boundaries and external artifact compatibility.
- [ ] Align Java 25, Quarkus 4.0.2, compiler, Jandex and plugin policies.
- [ ] Establish one CI matrix and reproducible clean-checkout build.
- [ ] Establish release/version compatibility policy for all artifacts.

**Exit gate:** Clean build, test and publish dry-run work from one checkout without manually installing sibling repository artifacts.

### M3 — Production-readiness validation

- [ ] Durable execution recovery and continuation.
- [ ] Tenant/security isolation across persistence, cache, messaging, tools and asynchronous execution.
- [ ] Provider/tool revision pinning and deterministic replay behavior.
- [ ] Distributed execution, lease ownership and fencing.
- [ ] Observability and bounded-cardinality telemetry.
- [ ] Failure-injection, concurrency, migration and upgrade tests.
- [ ] Security review and representative deployment/E2E evidence.

**Exit gate:** Production claims are tied to repeatable tests, operational documentation and explicit supported deployment profiles.

### M4 — Product-consumer validation

- [ ] Validate an independent consumer using only published Andalus artifacts.
- [ ] Validate an embedded/non-Quarkus usage path where the portable contract promises it.
- [ ] Validate a Quarkus 4 runtime composition.
- [ ] Validate product-owned extensions without foundation forks or security/lifecycle bypasses.
- [ ] Document extension and compatibility guarantees.

**Exit gate:** At least two independently maintained product/consumer shapes can use the foundation without depending on each other's domain code.

---

## 4. Module inventory template

The audit must fill this table from source and build evidence before consolidation decisions are implemented.

| Field | Required evidence |
|---|---|
| Repository/path and artifact coordinates | Aggregator and module POM |
| Responsibility and non-responsibilities | README, public API and implementation source |
| Public packages/types | Source scan and API report |
| Direct/transitive dependencies | POM plus resolved Maven dependency tree |
| Consumers and implementations | Imports, call sites, CDI/service-loader registrations, tests and downstream repositories |
| Runtime assumptions | Quarkus/CDI, Mutiny, persistence, broker, provider SDK, filesystem, native image |
| Compatibility surface | Constructors, methods, serialization, schemas, configuration keys, artifact coordinates |
| Test evidence | Unit, contract, integration, E2E and CI workflow results |
| Disposition | Keep, split, merge, relocate, deprecate, or investigate—with rationale |
| Confidence | Verified, partial, hypothesis, or unverified |

**Important:** A count of POM files is not a count of active Maven modules. Module counts must come from actual aggregator POMs, and commented/excluded modules must be reported separately.

---

## 5. Working rules

1. No flag-day rewrite.
2. No speculative abstraction or generic extension layer during the audit.
3. No product-specific behavior in the foundation.
4. No duplicate public contract or competing runtime implementation without an explicit ADR.
5. No deletion or relocation of public APIs based only on repository-local search.
6. Preserve public constructors, serialized forms, persisted payloads and artifact coordinates through a planned compatibility window.
7. Every architecture finding must include source path, evidence date, confidence, impact, action and acceptance criteria.
8. Every claimed fix must be verified against the current branch; a merged PR or added test is not equivalent to passing CI.
9. Never claim a clean build or production readiness without recorded command/workflow evidence.
10. Update this roadmap as findings are verified, resolved, superseded or blocked.

---

## 6. Immediate next work package

**M0.2 — Source-backed module ownership and dependency matrix**

Start with the actual aggregator POMs in both repositories. For each active module, capture its artifact coordinates, dependencies, public API packages, consumers, tests and runtime assumptions. Then trace the highest-risk dependency clusters: harness/inference, execution/state/checkpoint, plugin/runtime SPI, observability/engine, and graph/HITL.

Do not implement module moves until this evidence map is reviewed. The first implementation slice after M0.2 should address the confirmed Quarkus version drift in `andalus-tool-runtime`, with effective-POM and CI validation.


## 7. M0.2 — Initial aggregator and dependency-boundary inventory (2026-12-24)

**Status:** Partial source/POM inventory completed; source call-site and resolved dependency verification remain open.

### 7.1 Aggregator inventory

The current aggregator POMs declare:

| Repository | Active `<modules>` entries | Additional non-default entries | Notes |
|---|---:|---|---|
| `andalus-framework` | 57 | `andalus-mcp` in `wayang-mcp-compat` profile | Some entries may be aggregators or contain nested modules; 57 is not a leaf-artifact count. |
| `andalus` | 24 | Three commented-out entries: `andalus-guardrails-runtime`, `andalus-agent-runner`, `agent-cli` | `modules/graph`, `modules/rag`, `modules/vector`, `modules/provider` and `modules/tool` include nested aggregator POMs; 24 is not a leaf-artifact count. |

**Evidence**

- Framework aggregator: [`framework/pom.xml`](https://github.com/andalus-ai/andalus-framework/blob/main/framework/pom.xml).
- Runtime aggregator: [`pom.xml`](https://github.com/andalus-ai/andalus/blob/main/pom.xml).

**Important correction:** The earlier repository-wide count of 63 Runtime POM files and 66 Framework POM files was a recursive POM-file count, not a count of active Maven modules. Do not use those counts as the module inventory. The aggregator-entry counts above are more useful for M0, but the final inventory must recursively expand nested aggregators and active profiles.

### 7.2 First high-risk dependency clusters

The following are direct POM dependencies observed in the current default branches. They are not yet resolved transitive dependency graphs.

| Module | Direct dependency evidence | Initial assessment | Next verification |
|---|---|---|---|
| `andalus-harness` | Depends on inference API, extension, core, SPI, tool, workflow, governance, security API, execution API/core, state API/core and knowledge | Broad cross-cutting dependency surface; may be a composition boundary carrying too many responsibilities | Inspect public API and production source to determine whether it is a composition facade, a runtime container, or a second owner of inference/execution planning |
| `andalus-taskqueue-postgres` | Depends directly on `andalus-harness` and PostgreSQL | Potential dependency-direction inversion for a persistence/queue adapter | Trace the exact harness types used; determine whether a narrower task-queue port belongs in a lower-level contract |
| `andalus-observability` | Depends on health API, extension, configuration, resilience, core, Micrometer, OpenTelemetry, CDI, MicroProfile Config, Mutiny, Quarkus Arc, SLF4J and `andalus-engine` | High-risk coupling: telemetry module depends on engine implementation and runtime-specific facilities | Inspect source imports and public signatures; determine whether engine dependency is needed for instrumentation hooks or is accidental ownership inversion |
| `andalus-plugin` | Publishes artifact ID `andalus-plugin-spi`; depends on `andalus-spi`, error SPI, Quarkus Core, Mutiny and JBoss Logging | Artifact naming says SPI while dependency surface suggests runtime-aware implementation or mixed contract/implementation | Inspect all exported types, annotations and consumers; identify portable plugin contract separately from lifecycle/Quarkus implementation only if source proves the boundary |
| `andalus-embedding` | Depends on `andalus-plugin-spi`, Gamelan plugin/executor APIs, AQLI SDK/core/inference SPI, Mutiny, CDI and MicroProfile Config | Optional ecosystem integrations appear in a generic-sounding embedding module | Determine whether this is a generic embedding API or an AQLI/Gamelan adapter bundle; identify provider-neutral contract owner |
| `andalus-hitl` | Depends on validation API, Quarkus Hibernate Reactive/Panache, REST/OpenAPI, Mailer, Vert.x, REST Client, Scheduler and Quarkus test extensions | Infrastructure-heavy module; should not be described or consumed as a portable HITL contract without qualification | Inspect whether a distinct HITL API exists and trace downstream Runtime usage |
| `andalus-graph` | Depends on Quarkus Arc, Jackson and test libraries | CDI is a compile dependency in a domain-looking graph module | Inspect whether CDI is needed by graph contracts or only implementation/discovery; compare with Runtime graph adapters |
| `andalus-runtime-spi` | Depends on core, agent, tool and provider; prior audit inventories 139 production Java sources including concrete defaults and in-memory implementations | Name and content indicate a broad runtime support module rather than a narrow SPI | Map packages, types and actual Runtime consumers; do not move all classes as a single block |
| `andalus-plugin-spi` consumer path | Runtime tool runtime depends on plugin SPI, Gamelan plugin SPI and Gamelan executor SDK | Cross-ecosystem extension boundary needs an explicit adapter contract | Trace plugin lifecycle and classloading semantics across Framework and Runtime |
| `andalus-runtime-core` | Depends on Framework engine, runtime SPI, execution API, agent/tool and multiple Quarkus, AQLI and persistence dependencies | Runtime core is a substantial composition/implementation module | Inspect whether the API/runtime separation is coherent and whether infrastructure can be isolated without multiplying modules |

### 7.3 API and adapter boundary observations

- `andalus-execution-api` has a narrower direct dependency surface than `andalus-execution-core`; the latter adds communication/security implementations and database/test dependencies. This is directionally plausible, but the source and public signatures still need review.
- `andalus-state-api` depends on SPI, extension and execution API; `andalus-state-core` depends on state API. This is a cleaner API/core split at the POM level, though its overlap with execution checkpoint contracts remains an open semantic question.
- `andalus-inference-provider-bridge` is separate from `andalus-inference-provider-bridge-quarkus`; the latter adds Quarkus Arc. This is a useful existing pattern to preserve if source inspection confirms the base bridge is portable.
- `andalus-security-api` and `andalus-security-core` are separate artifacts, and `andalus-execution-api` consumes the security API rather than the security implementation. This is a promising dependency direction to validate.
- Runtime API modules depend on multiple Framework artifacts and runtime adapters. This confirms that a single-repository reactor must preserve artifact boundaries rather than flattening all source into one jar.

### 7.4 Follow-up findings

#### FND-006 — Harness has a broad cross-cutting compile dependency surface

**Status:** Verified POM evidence; semantic ownership unverified  
**Priority:** P1

**Evidence:** [`framework/andalus-harness/pom.xml`](https://github.com/andalus-ai/andalus-framework/blob/main/framework/andalus-harness/pom.xml) declares direct dependencies across inference, workflow, governance, security, execution, state and knowledge.

**Risk:** A broad dependency surface can make the harness a de facto owner of several domains, increase change coupling and complicate embedded consumers.

**Action:** Inspect the harness public API, production packages, provider composition, lifecycle wiring and tests. Keep it if it is the intentional composition root; reduce it only where duplicated domain semantics or infrastructure leakage are proven.

#### FND-007 — Observability depends on the engine implementation

**Status:** Verified POM evidence; dependency necessity unverified  
**Priority:** P1

**Evidence:** [`framework/andalus-observability/pom.xml`](https://github.com/andalus-ai/andalus-framework/blob/main/framework/andalus-observability/pom.xml) directly depends on `andalus-engine`, Quarkus Arc, CDI, Mutiny, Micrometer and OpenTelemetry.

**Risk:** This may invert the expected dependency direction and make telemetry harder to reuse in alternate execution engines or standalone consumers.

**Action:** Trace the engine types imported by observability. If only hooks/events/ports are required, move the narrow abstraction to an existing lower-level contract or introduce one only if no suitable owner exists. Keep backend/CDI wiring in an adapter. Do not split based on the POM alone.

#### FND-008 — Plugin artifact naming and dependency role are inconsistent

**Status:** Verified POM evidence; API semantics unverified  
**Priority:** P1

**Evidence:** [`framework/andalus-plugin/pom.xml`](https://github.com/andalus-ai/andalus-framework/blob/main/framework/andalus-plugin/pom.xml) publishes `andalus-plugin-spi` while declaring Quarkus Core, Mutiny and JBoss Logging dependencies.

**Risk:** Consumers may believe they are depending on a portable SPI while receiving a runtime-oriented dependency surface.

**Action:** Inventory public classes and signatures. Decide whether the current artifact is truly an SPI, a plugin implementation, or a mixed compatibility artifact. Preserve coordinates until consumers and a migration strategy are known.

#### FND-009 — Generic embedding module directly couples to AQLI and Gamelan

**Status:** Verified POM evidence; module role unverified  
**Priority:** P1

**Evidence:** [`framework/andalus-embedding/pom.xml`](https://github.com/andalus-ai/andalus-framework/blob/main/framework/andalus-embedding/pom.xml) directly depends on AQLI SDK/core/inference APIs and Gamelan plugin/executor APIs.

**Risk:** A generic embedding capability may become unavailable to consumers that do not use AQLI or Gamelan, contrary to the optional-integration strategy.

**Action:** Inspect whether the module is actually an AQLI/Gamelan bridge. If so, name/document it as an adapter or move integrations behind optional modules while preserving existing public APIs during migration. If it owns generic embedding contracts, move vendor/runtime-specific calls behind ports.

#### FND-010 — Queue persistence adapter depends on the harness

**Status:** Verified POM evidence; dependency necessity unverified  
**Priority:** P2

**Evidence:** [`framework/andalus-taskqueue-postgres/pom.xml`](https://github.com/andalus-ai/andalus-framework/blob/main/framework/andalus-taskqueue-postgres/pom.xml) depends on `andalus-harness` and PostgreSQL.

**Risk:** An infrastructure adapter depending on a broad composition layer can create an inverted dependency and pull unrelated agent/runtime concerns into persistence consumers.

**Action:** Trace exactly which harness types are used. Prefer an existing narrow queue/task contract if one exists; do not create another abstraction until this usage is proven.

### 7.5 Current inventory limitations

This pass inspected root and selected module POMs, not all Java source files. It did not generate effective POMs or resolved dependency trees, enumerate all public packages, trace all call sites, inspect Maven profiles recursively, or run tests.

Therefore:
- Direct dependency observations are verified.
- Transitive dependency claims are not yet verified.
- Module purpose/disposition remains provisional.
- No module should be merged, split, removed or relocated based only on this section.

### 7.6 M0.2 progress

- [x] Read both root aggregator POMs.
- [x] Record active aggregator entries and separately listed/commented modules.
- [x] Inspect first-pass POM dependencies for key architecture clusters.
- [x] Record initial high-risk dependency-boundary findings.
- [ ] Recursively expand nested aggregator POMs to obtain the actual leaf-module inventory.
- [ ] Inspect source packages, public types, imports, implementations and consumer call sites.
- [ ] Generate effective POMs and resolved dependency trees for both repositories.
- [ ] Map artifact versions and publication/release ownership.
- [ ] Map test suites and current CI status per module.
- [ ] Produce the complete keep/split/merge/relocate/deprecate recommendation matrix.

**Next work package:** M0.2 source-level ownership mapping, starting with harness/inference and observability/engine, then execution/state/checkpoint and plugin/runtime SPI. Keep all module moves blocked until the complete consumer map is available.


## 8. Implementation execution log

### IMP-001 — Align `andalus-tool-runtime` with the Quarkus 4.0.2 parent BOM

**Status:** Implemented on a dedicated branch; build/test verification pending  
**Priority:** P0  
**Branch:** [`fix/quarkus-4-tool-runtime-alignment`](https://github.com/andalus-ai/andalus/tree/fix/quarkus-4-tool-runtime-alignment)  
**Commit:** [`69d857358c3b0d2543ca9f8f494d11ce188eaf88`](https://github.com/andalus-ai/andalus/commit/69d857358c3b0d2543ca9f8f494d11ce188eaf88)

**Changes**
- Removed all 14 explicit Quarkus `3.32.2` version pins from `runtime/andalus-tool-runtime/pom.xml`, including production and test dependencies, so they inherit the root Quarkus 4.0.2 BOM.
- Removed the module-local Jandex `3.1.2` override so the module inherits parent plugin management (`3.2.7`).
- Preserved all dependency declarations, artifact coordinates, Java 25 configuration, and non-Quarkus dependency versions.

**Source verification**
- Re-fetched the file from the implementation branch after commit.
- Confirmed no explicit versions remain on `io.quarkus` dependencies in this POM.
- Confirmed no module-local Jandex version override remains.

**Not yet verified**
- Maven model/effective POM.
- Resolved dependency tree and absence of Quarkus 3.x artifacts.
- Compilation, tests, Quarkus augmentation, packaging, and CI.

**Next action**
- Run the module build under Java 25 with the repository's required sibling artifacts available; inspect effective POM and dependency tree before treating this fix as complete.
- Continue the repository-wide explicit-version scan before applying the same mechanical cleanup elsewhere. Do not mass-edit other POMs until each exception is classified.

### Implementation policy

Each implementation slice must record:
1. The exact source-backed defect and affected module.
2. The smallest compatible code/configuration change.
3. Tests added or updated where behavior warrants them.
4. Static verification and actual build/test/CI results, clearly distinguished.
5. Compatibility and migration impact.
6. A dedicated commit/branch or PR for review.

Audit-only findings remain open until implemented, deliberately accepted with rationale, or disproven by further evidence.

### IMP-002 — Align the skill runtime with the root Quarkus platform and parent

**Status:** Implemented on an open pull request; build/test verification pending  
**Priority:** P0 — platform and Maven parent consistency  
**PR:** [#379 — fix(skill-runtime): inherit Quarkus 4 parent platform](https://github.com/andalus-ai/andalus/pull/379)  
**Commit:** [`391d9e6abaa53c707f62d7a75f22c5ab4b8f9ebd`](https://github.com/andalus-ai/andalus/commit/391d9e6abaa53c707f62d7a75f22c5ab4b8f9ebd)

**Changes**
- Aligned the module's `andalus-parent` version from `1.0.0-SNAPSHOT` to the root POM's `0.0.1`.
- Removed the module-local Quarkus `3.12.3` property and its Quarkus BOM import.
- The module now inherits the root Quarkus `4.0.2` BOM and Java 25 policy.
- Kept the module outside the root reactor; reactor inclusion is not implied by this POM correction.

**Source verification**
- Re-fetched the changed POM from the PR branch.
- Confirmed the parent version matches the current root POM.
- Confirmed the old Quarkus `3.12.3` property and local BOM import are absent.

**Not yet verified**
- Maven parent resolution/effective POM.
- Resolved dependency tree and absence of Quarkus 3.x artifacts.
- Compilation, tests, Quarkus augmentation and packaging on Java 25.

### PR workflow correction

- [PR #378](https://github.com/andalus-ai/andalus/pull/378) was closed without merge because the intended tool-runtime POM content was already present on `main` by the time the PR was created; GitHub reported no diff. Do not count it as a reviewable implementation PR.
- Subsequent implementation changes must be based on a fresh `main` branch, pushed as a non-empty change, and opened as a PR. Report the PR URL and actual verification status.

### FND-011 — Graph adapters referenced a first-party artifact absent from the unified reactor

**Status:** Source-level correction merged in PR #393; clean-reactor verification pending  
**Priority:** P0 — clean-reactor dependency resolution

**Evidence (2026-12-26)**

- The unified root reactor contains `framework/andalus-graph`, whose artifactId is `andalus-graph` and whose source package provides `tech.kayys.andalus.graph.GraphStore`, `Node` and `Relationship`.
- No POM in the inspected root tree declares an `andalus-graph-core` project artifact.
- The graph executor aggregator's dependency management and the InMemory and Neo4j graph adapters refer to `tech.kayys.andalus:andalus-graph-core`; the Neo4j adapter relies on the aggregator's dependency management for its version.
- `runtime/andalus-workflow-runtime` also declares `andalus-graph-core:1.0.0-SNAPSHOT`, while its source imports `GraphStore`, `Node` and `Relationship` from the package provided by `andalus-graph`.
- The Runtime graph integration already declares `andalus-graph` as its API dependency.

**Impact**

These declarations can resolve an unintended stale or externally published artifact, or fail in a clean Maven repository. They also obscure the actual contract owner and defeat the unified reactor's dependency-order guarantee.

**Decision**

Use the existing `andalus-graph` artifact for the graph API contract. Keep graph implementation adapters as separate modules. Do not create a second `andalus-graph-core` artifact merely to satisfy stale coordinates unless a distinct, source-backed contract boundary is demonstrated.

**Work**

- [x] Replace first-party `andalus-graph-core` references with `andalus-graph` and inherit the unified project version (merged as PR #393, merge commit `3496ddf30f8805a1718933e1703a94182c3dc21f`).
- [ ] Build graph API, InMemory and Neo4j adapters together in the root reactor.
- [ ] Run workflow graph integration tests and verify CDI discovery for the selected graph implementation.
- [ ] Search the full repository and release metadata for remaining references to the absent coordinate.

**Acceptance criteria**

- No active first-party POM depends on `andalus-graph-core` unless a real module is introduced through an approved architecture change.
- Graph adapters compile against the canonical Framework graph API from the same reactor.
- Clean-reactor CI proves that no stale local or remote artifact is masking the dependency.

### FND-012 — Canonical Maven publication ownership must be enforced in the active monorepo

**Status:** Policy and CI guard proposed in the active monorepo PR  
**Priority:** P0 — release integrity

**Evidence (2026-12-26)**

- The active monorepo root POM declares both release and snapshot GitHub Packages endpoints as `https://maven.pkg.github.com/bhangun/andalus`.
- The active root `.github/workflows/publish.yml` configures Maven server id `github`, grants `packages: write`, builds the unified reactor and runs `./mvnw deploy`; the root POM currently directs that deployment to `https://maven.pkg.github.com/bhangun/andalus`.
- The archived Framework repository's POM points to a different package endpoint. Its old workflow is not maintainable because the repository is read-only.
- A source-level policy check is being added to ensure the active root POM and publisher continue to agree and do not reintroduce the archived endpoint.

**Decision**

The root monorepo is the single publishing authority. Framework and Runtime remain separate artifacts inside the reactor. Keep the legacy package endpoint only as a compatibility concern; do not publish new versions from the archive or delete historical versions without consumer evidence.

**Work**

- [ ] Merge the canonical publication ownership document, AGENTS guidance, validator and CI test in the active monorepo.
- [ ] Verify the policy validator in CI.
- [ ] Inventory package consumers and decide whether legacy package retention or migration is required.
- [ ] Review the full root release workflow and dry-run publication from a clean reactor before the first canonical release.

**Acceptance criteria**

- CI rejects root POM release/snapshot URLs that differ from the canonical publisher.
- CI rejects a root publisher missing GitHub Packages write permission, Maven server credentials or the deploy invocation.
- New releases have one authoritative source and publisher.
- Legacy packages remain available until consumer migration is demonstrated.


### FND-013 — Explicit Maven child project-version declarations need evidence-led classification

**Status:** Report-only source-POM audit added; effective-model and consumer validation remain open  
**Priority:** P1 — publication and compatibility governance

**Evidence and implementation**

- Added `scripts/audit_maven_project_versions.py`, a standard-library source-POM scanner.
- Added focused unit tests for inherited versions, exact redundant declarations, literal overrides, differing property expressions, standalone roots, and malformed POMs.
- CI runs the scanner and emits JSON/Markdown governance reports. Findings do not fail the build.
- Classifications distinguish root/standalone baselines, inherited versions, exact repeated parent expressions, literal overrides, expression divergence, unresolved parent versions, and invalid POMs.

**Decision**

Do not bulk-normalize child POM versions. A child version may represent a deliberate publication boundary; property expressions cannot be reliably compared from raw XML alone. Preserve all coordinates and declarations until effective-POM output, package publication history, and downstream consumer requirements are reviewed.

**Remaining work**

- [ ] Review the generated report and classify every literal override and expression divergence with owner and rationale.
- [ ] Generate effective POMs for the full supported reactor and compare resolved child/parent versions.
- [ ] Inventory published coordinates and external consumers before any coordinate/version normalization.
- [ ] Add an explicit, reviewed exception manifest only after the initial classifications are understood.
- [ ] Promote selected invariants to blocking CI only when false positives and legitimate independent versions are accounted for.

**Acceptance criteria**

- Every intentional child version override has a documented reason and consumer/publication boundary.
- Every redundant declaration is removed only after compatibility review and build evidence.
- No artifact coordinate or published version changes without a migration plan.
- CI report accurately distinguishes source declarations from Maven's resolved effective model.


### FND-014 — Reactor-wide effective Maven model and resolved dependency evidence must be complete and failure-transparent

**Status:** CI capture tooling added; runtime evidence and review pending  
**Priority:** P0 — build integrity and dependency architecture

**Finding**

The existing workflow captured a root-only effective POM and used shell fallbacks that suppressed failures from effective-POM/dependency-tree generation. This made it difficult to distinguish a complete resolved model from a partial or failed report. The source-level first-party dependency graph is useful but does not expand dependency management, properties, or transitive resolution.

**Implementation**

- Added `scripts/capture_maven_dependency_governance.py` to invoke `help:effective-pom` and `dependency:tree` from the root reactor independently.
- Captures verbose output for Maven origin comments and dependency mediation details.
- Writes a JSON manifest with exact commands, output sizes and each command's exit code.
- Writes a README explaining report interpretation and limitations.
- Added tests for successful capture, non-zero Maven exit codes, and executable failures.
- Updated CI to use the capture script instead of the previous root-only effective-POM command and failure-masking shell block.

**Evidence boundary**

The capture step remains non-blocking during baseline review. A report file does not prove all modules resolved; the manifest's exit codes and the Maven output must be inspected. No effective-POM or dependency-tree execution is claimed until CI artifacts are available.

**Remaining work**

- [ ] Verify CI actually emits effective-POM and dependency-tree output for every expected default reactor module.
- [ ] Review Quarkus platform alignment, Java compiler/toolchain settings, first-party artifact versions, dependency mediation, exclusions and optional edges from the resolved output.
- [ ] Identify unresolved artifacts and dependencies that are supplied only by stale Maven Local or undeclared external repository state.
- [ ] Compare resolved first-party dependencies with the source-level module ownership graph.
- [ ] Run a clean-repository build and repeat resolution without relying on pre-existing local artifacts.
- [ ] Inventory downstream consumers before changing public artifact versions or dependency contracts.

**Acceptance criteria**

- Both Maven evidence commands exit successfully for the supported reactor.
- Every expected default reactor module is represented in the generated reports.
- All unresolved first-party artifacts and unintended Quarkus/platform drift have an owner and remediation decision.
- No dependency edge is removed or rewritten solely from source-POM heuristics.


### FND-015 — External consumer inventory exposes publication/version drift and optional-backend coupling

**Status:** Source-level consumer inventory recorded; producer publication and resolved dependency evidence remain open  
**Priority:** P0 — release compatibility and dependency boundaries

**Evidence**
- See [External Consumer and Publication Inventory](../governance/EXTERNAL_CONSUMER_AND_PUBLICATION_INVENTORY.md), inspected 2026-12-27.
- Wayang's `wayang-adapter-andalus` consumes `tech.kayys.andalus:andalus-engine` and `tech.kayys.andalus:andalus-plugin-spi` at `andalus.version=0.0.1`.
- Wayang independently publishes to its own GitHub Packages endpoint and declares Gamelan 0.1.1.
- The inspected Gamelan root POM publishes `tech.kayys.gamelan:gamelan-parent:0.1.1` to its own endpoint.
- Andalus root POM currently declares Gamelan 1.0.0-SNAPSHOT; this differs from the inspected Gamelan root and Wayang consumer baselines.
- `framework/andalus-embedding` directly declares Gamelan and AQLI artifacts, contrary to the intended neutral optional-backend boundary unless source-level review demonstrates these are narrowly isolated/optional dependencies.
- AQLI and Aljabr build/publication ownership was not established by the inspected Maven POM sample.

**Impact**
A repository can be consolidated while downstream artifact compatibility remains broken or ambiguous. In particular, a mutable/unpublished Gamelan snapshot and generic Framework coupling to optional backends can make a clean release dependent on unpublished sibling artifacts or pull backend implementations into unrelated consumers.

**Decision**
Preserve current artifact coordinates, package endpoints and versions until producer publication history, consumer builds and resolved dependency graphs are verified. Keep Gamelan/AQLI/Aljabr independently owned. Review generic embedding coupling before changing module boundaries; any extraction must be additive and preserve APIs/behavior.

**Work**
- [ ] Verify producer tags, publication workflows and GitHub Packages versions for every first-party dependency.
- [ ] Inspect AQLI and Aljabr root build systems and publication models.
- [ ] Resolve Andalus' Gamelan 1.0.0-SNAPSHOT versus Gamelan 0.1.1 baseline with producer evidence.
- [ ] Trace every AQLI/Gamelan dependency from Framework source imports and public API signatures.
- [ ] Separate backend adapters only if source and consumer analysis proves a real boundary; retain compatibility facades during migration.
- [ ] Build Wayang against the intended published Andalus and Gamelan artifacts from a clean Maven repository.

**Acceptance criteria**
- Every external first-party artifact has a verified producer, version, repository endpoint and consumer compatibility range.
- No release depends on mutable SNAPSHOT artifacts unless the release policy explicitly allows and pins the exact producer commit.
- Generic Framework consumers can omit AQLI and Gamelan without classpath linkage or startup failures.
- Wayang and other consumers compile against published artifacts, not developer-local installations.


### FND-016 — Embedding module mixes neutral service, AQLI provider and Gamelan executor

**Status:** Source-level boundary confirmed; additive extraction pending consumer and binary-compatibility inventory  
**Priority:** P0 — release dependency closure and optional backend architecture

**Evidence**
- See [Embedding Module Dependency-Boundary Review](../architecture/EMBEDDING-DEPENDENCY-BOUNDARY-REVIEW.md).
- Provider-neutral service, provider SPI, request/response, configuration, cache, tenant strategies and built-in providers have no AQLI/Gamelan imports in the inspected source.
- `AqliEmbeddingProvider` imports AQLI SDK/SPI types and uses CDI optional lookup through `Instance<AqliSdk>`.
- `EmbeddingNodeExecutor` imports Gamelan engine task/result/error and executor SDK types.
- The module POM declares three AQLI dependencies and two Gamelan dependencies as ordinary compile dependencies.
- Configuration defaults provider name to `aqli`, while service tests demonstrate built-in deterministic providers.

**Impact**
Consumers needing only provider-neutral embedding must still resolve AQLI and Gamelan artifacts. Runtime optional lookup does not make Maven compile dependencies optional. Gamelan workflow integration is also coupled to the generic embedding module.

**Decision**
Target three boundaries: neutral embedding core, optional AQLI provider adapter and optional Gamelan executor adapter. Preserve the existing `andalus-embedding` coordinate and public class compatibility during migration. Do not mechanically change the default provider/model; that requires a separate behavior and vector-compatibility decision.

**Work**
- [ ] Complete repository-wide and external consumer reference inventory for embedding public types.
- [ ] Inspect generated effective POM/dependency tree and CDI bean discovery behavior.
- [ ] Confirm AQLI/Gamelan producer versions and package availability.
- [ ] Design compatibility packaging for existing artifact consumers, including direct-JAR users if any.
- [ ] Extract adapters additively and test core-only classpath operation plus adapter combinations.
- [ ] Verify Wayang and all internal consumers against published artifacts.

**Acceptance criteria**
- Core embedding artifact has no AQLI/Gamelan dependency or type reference.
- AQLI and Gamelan integrations can be installed independently.
- Existing artifact coordinate and public class compatibility are retained through a tested migration path.
- CDI startup succeeds with neither optional adapter installed.
- No existing embedding capability, provider, node definition or test is silently removed.


### FND-017 — Embedding consumer map identifies cross-module API and unresolved POM edges

**Status:** Focused consumer map recorded; exhaustive source/API and external-consumer inventory remains open  
**Priority:** P0 — compatibility-safe adapter extraction

**New evidence (2026-12-27)**
- `framework/andalus-knowledge` directly depends on `andalus-embedding`; `VectorKnowledgeSource` imports and invokes `EmbeddingProvider`.
- `runtime/andalus-rag-runtime` directly depends on `andalus-embedding`; `EmbeddingServiceRagEmbedder` uses `EmbeddingService`, `EmbeddingRequest` and `EmbeddingResponse`.
- `runtime/andalus-memory-runtime` and `runtime/andalus-runtime-core` also declare direct POM dependencies, but the focused source sample did not establish corresponding use of the newer embedding package. These edges are unresolved, not proven unused.
- The embedding artifact registers both an Andalus `NodeProvider` and a Gamelan `NodeExecutor` through `META-INF/services`; discovery compatibility is part of the migration surface.
- `AqliEmbeddingProvider` and `EmbeddingNodeExecutor` remain the concrete AQLI/Gamelan integration classes in the generic artifact.

**Decision**
Do not move shared embedding API classes or change artifact contents yet. Preserve the existing package names, public signatures, artifact coordinate and both service registrations. Complete the exhaustive source/test reference map and inspect effective dependencies before an additive adapter extraction.

**Remaining work**
- [ ] Confirm every main/test source reference to `tech.kayys.andalus.embedding` across the repository; code-search index results were incomplete and cannot prove absence.
- [ ] Resolve whether the memory-runtime and runtime-core POM edges are used, test-only, or stale.
- [ ] Inventory external artifact, direct-JAR and non-Maven consumers.
- [ ] Record public/protected signatures and service-loader contracts before extraction.
- [ ] Add adapter registration tests and core-only classpath tests before changing module packaging.

### FND-018 — AQLI publication path and Gamelan version lines are not yet reconciled

**Status:** Producer configuration inspected; remote package availability and consumer resolution unverified  
**Priority:** P0 — release and dependency integrity

**Evidence (2026-12-28)**
- AQLI root is Gradle-only in the inspected tree, uses group tech.kayys.aqli and version 0.1.0-SNAPSHOT, and maps the embedding dependencies to :sdk:aqli-sdk, :sdk:aqli-sdk-core and :spi:aqli-spi-inference.
- AQLI root publication config creates Maven publications but configures mavenLocal() only. The inspected workflow inventory has a CLI release workflow and no artifact publication workflow. Remote Maven availability is therefore unproven.
- Gamelan Maven POMs declare 0.1.1; Gamelan Gradle root defaults to 0.1.0; its Gradle publisher workflow defaults to 1.0.0-SNAPSHOT.
- Andalus uses Gamelan 1.0.0-SNAPSHOT, while Wayang uses 0.1.1. Gamelan's Maven modules inspected for the embedding adapter inherit 0.1.1.

**Decision**
Treat these as unresolved producer/publication inconsistencies, not as permission to switch versions. Preserve current dependency declarations until package existence, generated POMs and clean consumer resolution establish the supported line.

**Remaining work**
- [ ] Identify and document the authoritative remote publication workflow for AQLI Maven coordinates, or explicitly mark them as local-development-only until one exists.
- [ ] Inspect GitHub Packages versions and generated POMs for all three AQLI artifacts used by Andalus.
- [ ] Establish whether Gamelan Maven and Gradle publishers produce the same artifact coordinates, API surface and dependency metadata.
- [ ] Inspect actual package versions for gamelan-plugin-spi and gamelan-sdk-executor-core at both version lines.
- [ ] Build Andalus and Wayang against the selected exact artifacts using empty Maven local repositories.
- [ ] Record CI evidence and runtime/CDI discovery tests before extracting AQLI/Gamelan adapters.

### FND-019 — Upstream artifact publication is not a release-quality validation gate

**Status:** Producer workflow configuration inspected; remote package contents and clean consumer resolution remain unverified  
**Priority:** P0 — release dependency integrity

**Evidence (2026-12-30)**

- AQLI root Gradle publishing config creates Maven publications for Java subprojects, but the inspected publication repository is only mavenLocal(). No remote Maven/GitHub Packages publisher appears in the inspected current workflow tree.
- Gamelan's Gradle publisher installs JDK 25 and Gradle 9.6.0, publishes with -Pgamelan.version=1.0.0-SNAPSHOT, and explicitly excludes tests with -x test.
- Gamelan Maven POMs declare 0.1.1 and its Gradle root default is 0.1.0. The Gradle publisher override does not itself prove parity with Maven module artifacts.
- Producer publication configuration and successful publication are not equivalent to test evidence, package availability, generated-POM correctness, or downstream runtime compatibility.

**Decision**

Do not change Andalus dependency coordinates or versions based on this evidence. Keep AQLI/Gamelan independent. Treat remote AQLI artifact resolution as unproven and Gamelan publication as separate from test validation.

**Remaining work**

- [ ] Establish an authoritative remote publication workflow for AQLI or document a supported alternative distribution contract.
- [ ] Inspect AQLI generated Maven artifact IDs and POMs for the exact three coordinates used by Andalus.
- [ ] Ensure Gamelan publication is gated by required successful CI tests; verify repository branch protection/rules and workflow dependencies.
- [ ] Inspect actual GitHub Packages versions and download generated POMs/checksums for both Gamelan publication lines.
- [ ] Resolve all required dependencies in empty local Maven repositories and build Andalus plus Wayang against the exact intended artifacts.
- [ ] Record producer CI and consumer CI evidence independently.

**Acceptance criteria**

- Every external first-party artifact has an authoritative immutable remote publication source and generated metadata.
- Gamelan publish cannot be mistaken for test validation; required tests are green before release publication.
- Andalus and Wayang resolve and build against the exact published artifact set from clean repositories.
- No existing module, API, service registration, or dependency is removed as part of this verification-only phase.

### FND-020 — Embedding compatibility surface and optional-adapter extraction contract

**Status:** Focused source/consumer surface inventoried; exhaustive repository scan and binary/runtime verification remain open  
**Priority:** P0 — safe optional-backend boundary

**Evidence (2026-12-30)**

- The artifact is `tech.kayys.andalus:andalus-embedding`; the README's former `andalus-embedding-core` name did not match its POM artifactId.
- Provider-neutral API includes `EmbeddingProvider`, `EmbeddingService`, request/response, registry, config/runtime, cache, batch pipeline and tenant strategy types.
- Built-in hash, TF-IDF and character-ngram providers have tests.
- `AqliEmbeddingProvider` imports AQLI types directly; CDI `Instance<AqliSdk>` does not remove compile-time linkage.
- `EmbeddingNodeExecutor` imports Gamelan task/result/error and executor SDK types; its service descriptor shares the artifact with the Andalus NodeProvider descriptor.
- Knowledge's `VectorKnowledgeSource` consumes `EmbeddingProvider` directly. RAG's `EmbeddingServiceRagEmbedder` consumes service/request/response and has behavior tests.
- Both `runtime/andalus-memory-runtime/pom.xml` and `runtime/andalus-runtime-core/pom.xml` directly declare `tech.kayys.andalus:andalus-embedding:${project.version}`; this is now verified from their complete current POMs.
- Focused Memory implementation files use a distinct memory-local SPI, so the reason for its direct artifact edge remains unresolved until a complete main/test source scan and effective dependency model are available.
- Runtime Core's direct POM edge is confirmed, but its exact source/call-site requirement has not yet been mapped. Do not describe this dependency as absent or stale.
- Jandex/CDI/service-loader behavior is part of compatibility. Existing tests do not yet prove core-only startup or all adapter combinations.

**Decision:** No extraction or dependency removal in this phase. Target neutral core + optional AQLI adapter + optional Gamelan executor adapter, preserving the existing artifact coordinate, public packages and legacy service behavior through a tested compatibility path.

**Remaining work**
- [ ] Complete whole-repository main/test import scan and resolve Memory dependency usage.
- [ ] Generate public/protected binary API report.
- [ ] Add ServiceLoader and Quarkus CDI tests for no adapters, each adapter independently, and both together.
- [ ] Prove core-only classpath has no AQLI/Gamelan linkage.
- [ ] Choose compatibility packaging based on binary/deployment tests.
- [ ] Migrate Knowledge/RAG only after new artifacts and compatibility path are proven.
- [ ] Build all consumers from clean repositories and verify published artifacts.

**Acceptance criteria:** Core boots without AQLI/Gamelan; each adapter installs and registers independently; old public APIs, artifact coordinate and service behavior remain available during migration; no dependency is removed without source/test/effective-model evidence.


### FND-021 — Reproducible embedding consumer source inventory

**Status:** Scanner and CI report step added; first verified execution and semantic review pending  
**Priority:** P1 — compatibility evidence before dependency extraction

- Added `scripts/audit_embedding_consumers.py` to inventory lexical references to `tech.kayys.andalus.embedding` across all main/test Java sources and resources in Memory Runtime and Runtime Core.
- The report includes per-module file counts, line-level matches, resource references and direct `andalus-embedding` POM declarations in JSON and Markdown formats.
- Added unit coverage for imports, fully-qualified/textual references, service/resource descriptors, POM declarations and report rendering.
- Added a report-only CI step; generated output is included in the existing governance artifact upload.
- The scanner is deliberately not a compiler or Maven resolver. It cannot establish absence of reflection, generated-source, CDI/Jandex or transitive dependency use. The report must be inspected, and the effective model plus clean builds remain separate gates.
- No dependency, class, module, service descriptor, API, artifact coordinate or version was changed.

**Next:** Obtain a successful CI run and inspect its JSON/Markdown artifacts. Then perform semantic call-site/CDI review and public/protected binary API inventory before considering any dependency or packaging change.


---

## 3. Production and enterprise readiness audit (2026-12-30)

**Audit report:** [Production & Enterprise Readiness Audit](PRODUCTION-ENTERPRISE-READINESS-AUDIT-2026-12-30.md)  
**Audited main baseline:** `c21c03195e6c8e600a4b985b0d439ac8d3e0eace`

**Decision: NO-GO for production release and NO-GO for enterprise-ready claims.**

This is based on live repository and CI evidence, not the architecture roadmap alone. The audit was remote/source/CI based; it did not execute a local clean Maven build, runtime deployment, load test or penetration test.

### Verified P0 findings

- **AND-REL-001 — CI governance test failure:** Main Build & Test run `52754997762` fails in `test_scans_main_test_resources_and_direct_pom_edge`. Resource/configuration references are classified as Java textual references because the scanner checks the package text before resource context. The failure blocks later CI steps.
- **AND-REL-002 — Jakarta extension parent mismatch:** Both Jakarta Agentic AI extension POMs declare `andalus-parent:0.0.1`, while the root POM is `0.1.2-SNAPSHOT`. Their focused CI verification fails with a non-resolvable parent POM.
- **AND-REL-003 — Publication ownership mismatch:** Historical roadmap text described a mismatch between `AGENTS.md` and the root POM. The current `AGENTS.md`, root POM and publication verifier now agree on `https://maven.pkg.github.com/bhangun/andalus`; keep the package inventory and consumer-resolution work open.
- **AND-REL-004 — Full supported reactor unproven:** The current required CI paths fail before the full `clean verify -Pci` reactor build; no green full-reactor evidence is available in this snapshot.
- **AND-REL-007 — Tenant isolation and durable recovery not certified:** Source changes exist, including tenant-scoped checkpoint work, but hostile cross-tenant, process-restart, side-effect replay and concurrent recovery evidence is still required.

### Additional P1 findings

- No GitHub Releases were present at audit time; root project version remains `0.1.2-SNAPSHOT`.
- The repository's dependency-graph report records 129 Maven modules and 302 internal dependency declarations. This is not itself a defect, but makes module ownership, dependency direction, API compatibility and build-cost governance essential.
- The supported release matrix must explicitly cover modules excluded from the default root reactor, including the agent runner and CLI modules.

### Required next sequence

1. Restore the governance test suite.
2. Align stale Jakarta extension parent declarations and inventory all POM parent versions.
3. Reconcile canonical Maven publication ownership and downstream consumers.
4. Prove the complete supported reactor from a clean checkout and clean local repository.
5. Certify tenant isolation, durable pause/resume, crash recovery, cancellation, concurrency and side-effect idempotency.
6. Establish reproducible release artifacts, compatibility/upgrade checks, SBOM/provenance and operational runbooks.

Do not mark a finding complete because code was changed or a PR merged. Update readiness only when the corresponding CI, integration, security or deployment evidence passes.
### FND-023 — Source repository and Maven package owner are distinct

**Status:** Current configuration verified; package inventory and migration remain open  
**Priority:** P0 — release continuity

**Evidence (2027-01-01 refresh; original ownership decision 2026-12-30)**

- The canonical source repository is `andalus-ai/andalus`.
- The current root POM (version `0.1.3-SNAPSHOT` at inspection on 2027-01-01) declares both release and snapshot destinations as `https://maven.pkg.github.com/bhangun/andalus`.
- The same root POM sets `maven.compiler.release=25` and `quarkus.platform.version=4.0.2.1`; these are source configuration values, not proof of a successful Java 25/Quarkus build.
- The root publisher workflow uses Maven server id `github` and invokes `./mvnw deploy`; the root POM determines the destination.
- `scripts/verify-canonical-publication.py` expects `https://maven.pkg.github.com/bhangun/andalus`, matching the current root POM.
- PR #48 added `docs/governance/MAVEN-PUBLICATION-OWNERSHIP-CLARIFICATION.md` and was merged as `5b4d4d8677874a92c0a8744aa275b2ff567d8762`.

**Correction:** Earlier roadmap statements that the active publisher currently targets `maven.pkg.github.com/andalus-ai/andalus` were inaccurate. The source repository owner and Maven package owner are distinct.

**Decision:** Preserve the current `bhangun/andalus` endpoint. Do not rename it to `andalus-ai/andalus` merely for naming consistency. First inventory actual package versions, generated POMs, consumer usage and clean-repository resolution; then design a compatibility migration if needed.

**Evidence limits:** The root POM and publication verifier were re-inspected on 2027-01-01, but no authenticated package inventory, historical artifact download, clean Maven resolution, Wayang consumer build or CI execution was performed for this correction. The empty GitHub Releases API response does not establish absence of tags or package versions. No POM, workflow, coordinate or production module changed.

### FND-024 — Tenant identity is carried by recovery plans; durable tenant recovery remains blocked

**Status:** Partial contract hardening implemented; durable recovery not enabled  
**Priority:** P0 for multi-tenant production

**Evidence (2027-01-01)**

- Tenant-scoped recovery assessment and planning use tenant-scoped checkpoint lookup.
- RecoveryAssessment and RecoveryPlan now carry the tenant coordinate for values created through the tenant-scoped coordinator. Their legacy constructors remain source-compatible and create unscoped values.
- Tenant-scoped planning rejects an unscoped or cross-tenant assessment, including when checkpoint IDs and sequence numbers collide across tenants. Tenant-scoped execution rejects a legacy unscoped plan and a plan whose tenant does not match the authenticated caller before invoking the recovery manager.
- RecoveryManager has an additive tenant-scoped recovery method whose default fails closed. DefaultRecoveryManager intentionally does not bridge it to execution-ID-only persistence APIs.

**Remaining blockers**

- ExecutionAttemptStore lookup, latest, lineage and list operations are execution-ID/attempt-ID scoped without a tenant contract.
- ExecutionStateStore load/version and durable state identity are not tenant-scoped.
- LeaseManager and FencedLeaseManager key lease rows and fencing generations by execution ID only; the JDBC lease schema is likewise tenantless.
- Recovery execution still needs one tenant-bound transaction/consistency design across checkpoint selection, attempt lineage, durable state, lease/fencing, restoration and failure reconciliation.
- Required evidence remains cross-tenant integration tests, stale-fencing rejection, concurrent recovery tests, process-restart tests and side-effect reconciliation.

**Decision:** Keep tenant-scoped recovery execution unavailable until all listed stores and lease/fencing adapters enforce the same tenant scope. Do not infer production readiness from plan identity propagation or in-memory tests.

