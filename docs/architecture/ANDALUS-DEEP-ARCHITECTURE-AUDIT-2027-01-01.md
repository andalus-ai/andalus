# Andalus deep architecture audit and consolidation

**Status:** Active, source-backed audit; no production refactor authorized by this document alone  
**Baseline:** `main`, tree `8dd60857a1a5491b7256889f6207710c851a580`  
**Audit date:** 2027-01-01  
**Repository:** `andalus-ai/andalus`  
**Target:** A modern, extensible, reliable, enterprise-grade Java AI-agent foundation with a small canonical architecture and independently selectable integrations.

> This is a refreshed static-source and repository-structure audit. It is not a claim that the reactor builds, tests pass, runtime behavior is correct, or production readiness has been proven. No local Maven build was run during this audit tranche.

## 1. Executive assessment

Andalus has substantial capability and meaningful architectural work already in place, but the repository is not yet demonstrably a coherent, production-ready foundation. Its principal risk is not a lack of features. It is the cost and ambiguity of coordinating a large number of modules, overlapping contracts, broad composition modules, optional integrations, and historical architecture documents.

The correct next move is **consolidation of ownership and proof of behavior**, not adding more SPIs or managers.

The target architecture should retain modularity where it provides an actual consumer, dependency, lifecycle, compatibility, or release boundary. It should not require consumers to understand every internal module. The public programming model should be much smaller than the implementation.

### Initial repository facts

| Measure | Observed on audited tree |
|---|---:|
| Tracked files | 8,019 |
| Maven POM files | 130 |
| Java files under `framework/andalus-harness` | 910 |
| Java files under `framework/andalus-knowledge` | 836 |
| Java files under `framework/andalus-execution-api` | 389 |
| Java files under `runtime/andalus-runtime-core` | 412 |
| Root `AGENTS.md` | 114,826 bytes |
| Architecture Markdown files under `docs/architecture` | 46 |
| Open PRs at snapshot | #24 (audit PR) |

Counts are complexity indicators, not proof that a module or file is wrong. Module consolidation decisions require package, symbol, caller, dependency, persistence and external-consumer evidence.

## 2. High-confidence findings

### A-01 — Runtime Core is a broad composition and infrastructure boundary

**Priority:** P0 architecture / P1 implementation  
**Evidence:** `runtime/andalus-runtime-core/pom.xml`

The module directly depends on the canonical execution API, engine, harness, provider, plugin bridge, A2A, memory and embedding modules, as well as Quarkus REST, OpenAPI, health, Vert.x, Hibernate ORM/Panache, AWS KMS, JGit, Caffeine and Mutiny. It also declares an optional AQLI SDK dependency.

This is broader than a narrowly scoped execution host. It combines agent orchestration, provider/tool composition, HTTP clients and API-related concerns, persistence, security/identity integration and other operational capabilities.

**Decision:** Do not split it mechanically yet. Treat Runtime Core as a likely over-centralized composition root. Trace packages and callers, then move responsibilities only to already-existing, justified Runtime modules or a small number of proven boundaries. The base Runtime distribution must not force optional engines, providers, stores or transports onto every consumer.

### A-02 — Harness and Knowledge are high-risk ownership hotspots

**Priority:** P0 audit  
**Evidence:** `framework/andalus-harness/pom.xml`, `framework/andalus-knowledge/pom.xml`, tree inventory

- `andalus-harness` contains 910 Java files and directly depends on inference API, extension, core, SPI, tool, workflow, governance, security, execution API/core, state API/core and knowledge. That dependency surface is inconsistent with its POM description of abstract base/envelope classes and core infrastructure with no external dependencies.
- `andalus-knowledge` contains 836 Java files and depends on extension, core, project, RAG, embedding and execution API. Its POM description is generic copied text and its displayed name is "Wayang", which is a product-identity/documentation defect in the Andalus foundation.

These modules may contain legitimate domain capabilities, but their size and dependency fan-in suggest blurred ownership and possible catch-all behavior.

**Decision:** Produce package-level inventories and identify the real owners of context, memory, knowledge, RAG, project, harness/governance and agent orchestration. Do not relocate or delete code until every public type and consumer is mapped. Correct misleading module metadata as a low-risk separate fix once verified.

### A-03 — Framework portability is not consistently reflected in dependency boundaries

**Priority:** P0 architecture  
**Evidence:** POMs for `andalus-plugin`, `andalus-engine`, `andalus-spi`, `andalus-knowledge`

Observed examples:
- `andalus-plugin` directly depends on Quarkus Core, Mutiny and JBoss Logging.
- `andalus-engine` directly depends on CDI API.
- `andalus-spi` directly depends on Mutiny.
- `andalus-knowledge` has a provided CDI API dependency.

Some CDI annotations or reactive contracts may be justified, but the Framework cannot be described as uniformly portable until each dependency is classified as contract-essential, optional integration, or misplaced runtime wiring.

**Decision:** Establish a dependency policy by module and public signature. Keep the minimal agent/execution contracts plain Java where practical. Quarkus/CDI composition, provider SDKs, transport, persistence and vendor implementations should be opt-in. Do not mass-remove dependencies: inspect public signatures, runtime behavior and downstream consumers first.

### A-04 — Multiple execution models exist and must not become competing lifecycle authorities

**Priority:** P0 correctness  
**Evidence:** `docs/architecture/EXECUTION_OWNERSHIP_CONSOLIDATION.md`, source/POM inventory

The repository has distinct models:
- `andalus-execution-api`: portable invocation and lifecycle contracts.
- `andalus-execution-core`: reusable default invocation pipeline.
- `andalus-engine`: graph/node scheduling and a legacy/general execution facade.
- `andalus-runtime-core`: host orchestration, concrete execution and durable recovery.
- Gamelan integration: external workflow-engine execution, with Gamelan independently usable.

These are not automatically duplicates. Invocation, graph scheduling and external workflow execution are different responsibilities. The risk is that each becomes an authoritative agent lifecycle or recovery engine.

**Decision:** Preserve the existing distinctions and public compatibility. There must be one canonical authorized agent invocation/lifecycle contract, one reusable default invocation pipeline, and one Runtime authority for durable host execution/recovery. Graph scheduling and Gamelan remain explicit adapters and must not own a competing agent lifecycle.

### A-05 — Recovery and checkpoint ownership remains fragmented

**Priority:** P0 correctness/security  
**Evidence:** `docs/architecture/CONTRACT_INVENTORY.md`, `docs/architecture/REST-DELEGATION-TRUST-BOUNDARY.md`, execution/recovery source inventory

Existing records distinguish agent-context snapshots from lifecycle/phase checkpoints; they are not safe to merge solely because both are called checkpoints. The current source audit records parallel stores and resume behavior that still uses the AgentContext snapshot path. Durable tenant-scoped recovery is not proven across leases/fencing, execution state, attempts and restoration.

**Decision:** Do not add more recovery abstractions. First select and document the canonical durable recovery transaction and data model, then adapt existing stores with compatibility. Tenant-scoped recovery remains fail-closed until every authoritative persistence and fencing boundary enforces the same tenant identity. Do not make a legacy execution-ID-only method a fallback.

### A-06 — Build and release model is not yet a clean consumer contract

**Priority:** P0 release integrity  
**Evidence:** root `pom.xml`, `framework/pom.xml`, root README, current tree

- Root parent version is `0.1.3-SNAPSHOT`, Java release is 25, and Quarkus platform version is `4.0.2.1`.
- Framework is a nested logical aggregator and parent under the root reactor.
- API/CLI projects exist in the repository but are not all in the default root reactor; some are profile-gated as legacy.
- The root POM uses a legacy GitHub Packages publishing endpoint under `bhangun/andalus` even though `andalus-ai/andalus` is the canonical source repository.
- The current repository has 130 POM files; source-level module count does not prove all artifacts are buildable, publishable or supported.

Older architecture documents still contain prior version and reactor statements. PR #22 adds a report-only source-POM dependency-version audit, but that is not a substitute for effective POMs, resolved dependency trees or external consumer builds.

**Decision:** Establish one explicit support matrix: default reactor, optional/profile builds, unsupported/legacy projects, publishable artifacts and consumer dependencies. Do not publish a BOM or change coordinates/endpoints until versions and external consumers are inventoried and a clean external consumer test passes.

### A-07 — Repository guidance and architecture documentation are too diffuse

**Priority:** P1 maintainability  
**Evidence:** root `AGENTS.md` (113,526 bytes), 44 architecture Markdown files, overlapping inventory/audit documents

There are multiple inventories and audits for execution, provider composition, plugin lifecycle, ownership, platform neutrality, recovery, REST/gRPC boundaries and module/BOM policy. Several documents carry historical snapshots or repeat conclusions with different dates. Root AGENTS is too large to function as concise repository-wide guidance.

**Decision:** Create a short root guide containing only invariants and navigation. Keep detailed rules in scoped docs and module READMEs. Establish a single architecture index and a finding register with status, evidence date, source references, confidence and owner. Historical documents remain available but must be labeled superseded or historical rather than silently treated as current truth.

### A-08 — Product neutrality has known source-level leaks

**Priority:** P1 architecture  
**Evidence:** `docs/architecture/PLATFORM-NEUTRALITY-AUDIT.md`, `framework/andalus-knowledge/pom.xml`, root POM

The platform-neutrality audit records backend-specific SDK coupling in the general SDK, developer-workspace and AQLI CLI assumptions in gRPC model/provider discovery, and mutable external `main` checkouts in CI/publishing. The Knowledge POM's "Wayang" name is another product-identity leak.

**Decision:** Andalus owns generic agent contracts, execution semantics, security boundaries, extension APIs and runtime composition. Products own their business semantics. AQLI, Gamelan, Jakarta Agentic AI, MCP, database/vector stores, providers and transports remain opt-in integrations. CI/release should use immutable upstream versions or published immutable artifacts, with scheduled compatibility jobs separated from release gates.

## 3. Canonical ownership target

| Concern | Canonical owner | Explicit non-owner |
|---|---|---|
| Agent definition and portable agent contracts | Framework agent module(s), after public API inventory | Runtime host and products |
| Authorized agent invocation and lifecycle contract | `andalus-execution-api` | Graph scheduler, Gamelan |
| Default invocation pipeline | `andalus-execution-core` | Runtime duplicate pipelines |
| Graph/node scheduling | `andalus-engine` during compatibility period | Durable agent recovery |
| Durable execution, checkpoint transaction, lease/fencing and recovery | Runtime execution host | Framework in-memory stores |
| Workflow engine execution | Explicit workflow adapter; Gamelan remains external/optional | Andalus-owned second general workflow engine |
| Inference contract | `andalus-inference-api` / reviewed canonical provider contract | Provider-specific SDKs |
| Provider activation, credentials and lifecycle | Runtime composition boundary | Mutable application-scoped provider state |
| Tools and tool schemas | Canonical Framework tool contract; Runtime adapters | Product-specific tool orchestration in core |
| Memory / knowledge / RAG | Ownership to be resolved by package-level audit | Harness catch-all |
| Security policy contracts | Framework security API | Identity-provider-specific implementation |
| Authentication, tenant resolution, durable enforcement | Runtime/deployment boundary | Trusting caller-supplied tenant metadata |
| Observability contracts | Framework observability | Exporter/vendor dependencies in core |
| HTTP/gRPC/CLI | API/CLI modules | Portable Framework contracts |
| Jakarta Agentic AI | Optional compatibility extension | Native Andalus agent API |
| Product workflows and UI | Product repositories (Wayang etc.) | Andalus foundation |

This is a target ownership map, not an instruction to rename or move modules immediately.

## 4. PR and branch handling at refreshed baseline

PRs #20–#23 have since merged into main:

| PR | Result | Consolidation consequence |
|---|---|---|
| #20 — tenant-scoped recovery ownership ports | Merged; adds tenant overloads to lease, state and attempt contracts | These are now part of main. They remain fail-closed defaults until concrete adapters implement them. Do not expand the contract surface further until canonical recovery/storage design is reviewed. |
| #21 — inference plugin credential lifecycle audit | Merged; documentation and AGENTS guidance | Retain its source findings and consolidate them into the provider security register; do not duplicate the audit. |
| #22 — first-party Maven reactor dependency-version audit | Merged; report-only CI governance script | Useful static check, but not a substitute for effective POMs, resolved dependency trees or external consumer builds. |
| #23 — Jakarta workflow-scope destruction fix | Merged | Focused lifecycle fix is now on main; its CI evidence must still be checked before treating the behavior as fully verified. |

The initial audit PR #24 was closed as superseded because its branch fell behind main. Refreshed PR #25 was created from the current main baseline and contains the same audit with updated repository metrics and PR dispositions. No implementation branch or module was deleted as part of this process.

## 5. Consolidation rules

1. **No new abstraction by default.** Reuse the canonical existing contract. A new type/module/SPI needs a concrete consumer, a distinct lifecycle or dependency boundary, and a testable benefit.
2. **One canonical owner per concept.** Compatibility adapters may exist; competing authorities may not.
3. **Separate API from implementation only when it buys a real consumer boundary.** Do not split every interface into a module.
4. **Optional means actually optional.** Base Framework/Runtime consumers must not inherit AQLI, Gamelan, a vendor provider, database, vector store, transport or Quarkus deployment dependencies unless they select that integration.
5. **Security invariants cross all layers.** Tenant, principal, authorization, deadlines, cancellation and execution identity must survive async boundaries and be enforced at storage/provider boundaries.
6. **Durability claims require failure evidence.** Restart, replay, duplicate delivery, stale fencing, concurrent workers, partial failure, migration and recovery must be tested.
7. **No speculative module creation or module-count targets.**
8. **No destructive cleanup without a symbol/caller/consumer/persistence inventory and compatibility plan.** Preserve files, classes, methods, fields, imports, serialized formats and artifact coordinates unless explicit approval and migration are present.
9. **Docs follow verified code.** Mark source inspection, test execution, CI, and production validation separately.
10. **Performance claims require repeatable benchmarks.** No optimization by intuition alone.

## 6. Prioritized audit and implementation sequence

### M0 — Establish trustworthy baseline (now)
- Record current tree SHA and open PRs.
- Inventory default/profile Maven reactor and every POM's parent, coordinates, module status and publication eligibility.
- Refresh stale architecture findings; distinguish implemented, partial, planned, blocked and unverified.
- Run clean Java 25 Maven validation and resolve failures by cause, not by broad exclusion.

### M1 — Resolve canonical ownership (before refactors)
- Package/type/call-site maps for harness, knowledge, execution API/core, engine, runtime core, state, memory, RAG, provider, plugin, extension and workflow.
- Public API and external consumer inventory, including product repositories.
- Dependency graph and effective POM/dependency convergence reports.
- Choose minimal canonical contracts and adapter seams.

### M2 — Consolidate the agent execution path
- One authorized invocation path.
- One lifecycle authority.
- One durable checkpoint/recovery transaction.
- Explicit graph and workflow adapters.
- End-to-end tenant/security/cancellation/deadline propagation.

### M3 — Simplify provider, tool and extension composition
- One provider registration/activation authority.
- Invocation-scoped credentials and secret lifetime.
- Explicit plugin trust, compatibility, lifecycle, rollback and shutdown.
- Keep ServiceLoader/programmatic wiring lightweight; CDI only in optional runtime integration.
- No arbitrary executable plugin downloads or untrusted in-process loading.

### M4 — Make build/release and operations enterprise-grade
- Reproducible immutable dependency train.
- Supported artifact matrix, BOM after inventory, clean external consumer fixtures.
- Migration and rollback tests.
- SLO-oriented telemetry, bounded cardinality, audit trails and secret-safe logs.
- Failure-injection, concurrency, security, performance and compatibility suites.
- Release evidence report tied to exact commit and CI runs.

## 7. Acceptance gates

Andalus must not be called enterprise-ready solely because it compiles or has many features. Required evidence includes:

- Clean checkout build from the supported JDK/Maven toolchain with no manually preinstalled sibling artifacts.
- Deterministic, immutable external dependency resolution.
- Public consumer fixtures using only published artifacts.
- API and serialized-data compatibility policy with tested migrations.
- Tenant isolation tests across REST, async work, checkpoints, leases, attempts, providers and tools.
- Durable restart/recovery and concurrency tests against the supported database.
- Cancellation/deadline propagation and no-late-side-effect tests for tools/providers.
- Extension failure, rollback, shutdown and compatibility tests.
- Security tests for authentication, authorization, secret isolation, prompt/tool input trust and audit integrity.
- Repeatable performance baselines for agent invocation, tool dispatch, context assembly, persistence and streaming.
- Operational documentation for deployment, backup/restore, migrations, health, telemetry, incident response and upgrades.

## 8. Explicit non-goals

- Rewriting the entire codebase.
- Deleting modules to make a smaller number on paper.
- Replacing working APIs with fashionable abstractions.
- Making Gamelan, AQLI, Jakarta Agentic AI, Quarkus, a database or a model provider mandatory.
- Claiming enterprise readiness without test, security, operational and consumer evidence.

**Next action:** finish the symbol/call-site and effective dependency inventories, then produce a small, prioritized consolidation PR with only evidence-backed changes. Keep tenant-scoped durable recovery blocked until the canonical path is proven end to end.
