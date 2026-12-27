# Andalus Foundation Consolidation Plan

Status: active implementation plan
Scope: Framework and Runtime layers within `andalus-ai/andalus`; Aljabr and downstream products excluded
Baseline: `main` at `8a29d6aba2b5023716f63fcd4aeb7ccbdea7bac0`
Date: 2026-12-25

## Objective

Consolidate Andalus as one modular foundation in a single repository. Framework owns portable contracts and reusable domain-neutral capabilities under `framework/`; Runtime owns deployment, CDI, persistence, provider adapters and operational orchestration under the corresponding Runtime modules. The repository is unified, while logical module boundaries, dependency direction and independently consumable Maven artifacts remain explicit. Aljabr and downstream product repositories are outside this workstream.

Andalus remains a neutral agent/runtime foundation. It must not absorb product-specific workflows or become coupled to Cifr, Farabi, Dalang, Kabayan, AQLI, or Aljabr as mandatory dependencies.

## Operating constraints

1. Keep public API changes additive wherever possible.
2. Do not delete or relocate compatibility classes until source consumers, constructor calls, CDI injection points, service-loader declarations, reflection/native-image metadata, configuration keys, serialized forms, Maven coordinates and published artifact usage are mapped.
3. Keep Framework-owned portable contracts distinct from Runtime implementations and adapters. Change the owning module and validate the root Maven reactor; do not reintroduce a second Framework checkout.
4. Do not change Aljabr or downstream product repositories in this workstream.
5. Do not claim a full cross-layer build is green while an artifact, reactor or downstream compatibility gate remains unverified. Run focused module validation and the root Maven reactor; record external artifact and downstream compatibility gates separately.
6. Prefer small PRs grouped by one architectural concern, with coordinated additive changes where a contract and its implementation must change together, including tests and rollback/migration notes.

## Workstreams

### M1.1 — Runtime ownership and duplicate-contract consolidation

- Reconcile `docs/architecture/CONTRACT_INVENTORY.md` with current source and package ownership.
- Trace every runtime compatibility copy to direct imports, constructor calls, CDI injection points, service-loader declarations, reflection/native-image metadata, configuration keys and serialized payloads.
- Classify each copy as canonical runtime implementation, compatibility facade, deprecated adapter, or removable duplicate.
- Add a source-parity/duplicate-contract check with explicit scope and intentional-adapter allowlisting.
- Remove only copies proven unused and outside a published compatibility surface. Prefer delegating facades over duplicate logic.

Acceptance: every retained copy has an owner and documented reason; every removed copy has zero in-repository consumers and an explicit compatibility decision.

### M1.2 — Plugin lifecycle and capability registration

- Trace actual plugin install/activate/deactivate/uninstall paths and every registry implementation.
- Ensure activation and capability publication are one coherent lifecycle operation, with rollback/cleanup on partial failure.
- Depend on registry interfaces rather than concrete default implementations.
- Make duplicate plugin/capability identity handling deterministic and observable.
- Add lifecycle tests for install, activation failure, repeated activation, deactivation, uninstall, capability cleanup and registry replacement.

Acceptance: install cannot report success while declared capabilities remain undiscoverable; deactivation cannot leave stale capabilities; custom registry implementations can replace the default through the public seam.

### M1.3 — Execution context, checkpoint and lifecycle boundary

- Read `docs/architecture/DURABLE_AGENT_EXECUTION_RECOVERY_DESIGN.md` and the Framework execution-recovery consumer map before changing pause/resume behavior.
- Keep execution phase telemetry distinct from lifecycle status; a status transition alone is not execution recovery.
- Map all checkpoint stores, codecs, writers, readers and legacy fallbacks. Select one authoritative recovery record without silently removing compatibility paths.
- Identify the authoritative agent-definition revision store, provider/model configuration identity, tool manifest/version source, ReAct continuation state and transaction boundaries. Framework R1 contract reconciliation is documented in `framework/docs/architecture/EXECUTION-RECOVERY-CONSUMER-MAP.md` section 12; it found no need for a new generic Framework SPI.
- Persist a versioned immutable execution descriptor and committed continuation cursor; resolve exact revisions on recovery and reject incompatible or unavailable capabilities.
- Implement cooperative pause safe points, current-claim authorization revalidation, tool invocation intent/outcome reconciliation, lease-generation fencing and crash-window handling.
- Reuse Framework `ExecutionCheckpoint`/`CheckpointStore` as the portable envelope/store; do not add a second generic checkpoint or recovery SPI. Preserve checkpoint serialization and Runtime API compatibility through versioned readers/migrations.
- Add service-level and PostgreSQL end-to-end tests for restart continuation, duplicate-side-effect prevention, concurrent resume, cancellation, authorization and partial failure.

Acceptance: a fresh Runtime process can resume a multi-step agent from a committed safe point with the exact compatible execution plan; completed side effects are not replayed; concurrent/stale workers are fenced; unsupported legacy or incompatible plans fail closed. Storage reconstruction or PAUSED/RUNNING status tests alone do not satisfy acceptance.

### M1.4 — Integration and deployment seams

- Preserve embedded/in-process, sidecar and remote runtime deployment modes.
- Keep MCP and A2A as interoperability options, not mandatory internal call paths.
- Keep transport, CDI, persistence and provider-specific code in runtime adapters; keep portable semantics in existing Framework contracts.
- Avoid a new generic plugin, registry, tool or agent abstraction where an existing one can be reused.

Acceptance: neutral runtime contracts can be hosted in-process or remotely without product-specific dependencies.


### M1.5 — Platform REST/gRPC application ownership

- The gRPC POM removed its `andalus-aqli-sdk` dependency on 2026-12-10 while its legacy service imports remained; REST still declares that artifact. Verify the historical artifact's actual contents/ownership before restoring or replacing the dependency.
- The artifact producer audit found no `andalus-aqli-sdk` module in the Andalus Maven reactor or current source tree, despite dependencies in `api/andalus-sdk`, REST and CLI. The historical GitHub Packages owner changed from `workkayys/andalus` to `andalus-ai/andalus`; the old repository is unavailable for source verification. The authoritative current AQLI repository (`andalus-ai/aqli`) is a Gradle build using `tech.kayys.aqli` coordinates, publishes snapshots only to Maven Local in its inspected CI workflow, and contains no legacy Andalus facade source or publication target. The historical artifact may survive as a private/legacy binary, but its producer and class inventory remain unverified. See the publication audit in `PLATFORM_REST_GRPC_API_OWNERSHIP.md`.
- The Framework command helper module was already excluded as `wayang-command` before the namespace rename, with the same parent-version mismatch. Resolve its stale/orphaned status rather than treating the problem as a rename regression.
- Historical Wayang source before the 2026-07-19 reorganization confirms a prior `WayangPlatformApi` facade, SDK-owned readiness/catalog/boundary operations, shared platform JSON envelopes, and a parallel `WayangCommandApi` envelope boundary. The reorganization removed that facade while current Wayang `WayangClient` still references it and current REST/gRPC adapters retain an older package import; treat that snapshot as lineage evidence, not a buildable dependency. See the historical lineage section in `PLATFORM_REST_GRPC_API_OWNERSHIP.md`.
- The Framework A2UI module also sits outside the default Maven reactor and has an unresolved parent coordinate. Its `tech.kayys.andalus:andalus-aqli-sdk` dependency is distinct from AQLI's current Gradle `tech.kayys.aqli` SDK; verify the separate artifact's producer and publication before treating it as a usable integration or a source for legacy platform facade types.

- Use `docs/architecture/PLATFORM_REST_GRPC_API_OWNERSHIP.md` as the source-level migration gate for the legacy platform and command facade.
- Trace REST and gRPC consumers together; the two transports currently share legacy client/command/workbench types that are not present in the current Runtime source tree.
- Include the CLI as a third compatibility consumer: `andalus-cli` directly depends on `tech.kayys.andalus:andalus-aqli-sdk`, and its platform/workbench commands call `AndalusClient.platform()` and `.commands()`. Migrate CLI behavior with REST/gRPC rather than removing the dependency or facade in isolation.
- Locate historical artifact/source ownership and identify authoritative status/readiness contributors, product catalog/profile owner, SDK-boundary metadata source and host command registry. Recover the historical profile source/validation/report semantics from the pre-reorganization snapshot, but do not reuse its six component IDs as current Runtime identities; see the profile-contract recovery section in `PLATFORM_REST_GRPC_API_OWNERSHIP.md`. The current Runtime contributor inventory is recorded in `PLATFORM_REST_GRPC_API_OWNERSHIP.md`; the follow-up source scan found ten readiness response names across Runtime Core and Memory Runtime, including overlapping checks and status-dependent identity. MicroProfile Health remains the operational source; stable component IDs, capability enablement, optional/diagnostic semantics and profile policy remain unresolved. The proposed identity and aggregation contract is now recorded in `READINESS_COMPONENT_IDENTITY_AND_POLICY.md`; its IDs remain provisional and no implementation/module placement is approved. Framework's existing `andalus-command` facade/filtering helpers are not themselves an authoritative registry SPI. The module is absent from the default Framework reactor, its child POM parent version is inconsistent with the inspected reactor parent, and its POM declares no dependencies for imported client/workbench types; resolve intended publication/build status and missing type ownership before reuse.
- Define only the smallest shared application services/ports required by both transports. Keep REST/gRPC as adapters and do not make Runtime Core depend on transport modules or the current Java client SDK.
- Use the operation-by-operation compatibility map in `PLATFORM_REST_GRPC_API_OWNERSHIP.md` as the implementation gate: status/readiness, host product surfaces/profiles, SDK-boundary metadata and command/workbench discovery have distinct owners. Reuse one authoritative source per semantic domain; REST, gRPC and CLI are adapters, not registries. Preserve existing REST/protobuf/CLI contracts until compatibility fixtures pass.
- Preserve REST paths and protobuf identities; add equivalent behavior, authorization, tenant-isolation and failure-state tests before deprecating any old surface.

Acceptance: every retained REST/gRPC operation has one identified semantic owner, both transports use the same application behavior where appropriate, and generated clients plus endpoint compatibility tests pass. A compile-only fix or synthetic catalog/command response does not satisfy acceptance.
## Execution order

1. Complete M1.1 evidence map and automated guardrails.
2. Implement M1.2 plugin lifecycle correctness using existing interfaces.
3. Complete M1.3 recovery evidence map and agree the Framework/Runtime contract boundary.
4. Implement the durable descriptor, safe-point cursor, invocation ledger and fencing in small validated increments.
5. Expose public resume operations only after service-level recovery works end to end.
6. Tighten module boundaries and dependency declarations only after consumer maps exist.
7. Validate embedded and remote integration seams, then update architecture diagrams and compatibility matrix.

## Validation policy

For each PR, record exact Maven Wrapper commands, tests actually executed, externally blocked build gates, API/binary compatibility impact, and migration/rollback notes.

A source audit, targeted test or successful compile does not prove the complete repository reactor or downstream compatibility matrix is green.


### Readiness identity and capability contract (2026-12-19)

- **Decision:** stable readiness component identities and capability/aggregation policy are framework-neutral contracts; Quarkus Runtime adapts registered MicroProfile Health observations into that contract. Runtime Core must not own a second CDI registry or derive stable IDs from response names.
- **Contract boundary:** Framework owns immutable component descriptors, capability activation, observation/evaluation value types and aggregation policy primitives. Runtime owns discovery of MicroProfile Health checks, source-name mapping, CDI/Quarkus lifecycle, health execution and redaction. Hosts own deployment capability configuration and product-specific profiles. REST/gRPC/CLI remain projections of one application result.
- **Policy modes:** REQUIRED blocks readiness when enabled and unhealthy/unavailable; OPTIONAL is reported but does not block; DISABLED is explicitly excluded and is not reported as healthy; DIAGNOSTIC_ONLY is observable but never changes readiness. Activation is separately ENABLED, DISABLED or UNKNOWN.
- **Observation states:** UP, DOWN, UNKNOWN, UNAVAILABLE and NOT_APPLICABLE. A required enabled component without a registered/collectable observation is UNAVAILABLE and fails closed. An explicitly disabled component is NOT_APPLICABLE. Do not coerce UNKNOWN or UNAVAILABLE to UP.
- **Identity:** component IDs are stable, namespaced, versioned identifiers owned by the capability descriptor (for example andalus.execution.checkpoint-store), not a Java class, CDI bean or health response name. Descriptors declare source mappings and aggregation semantics; source labels may change independently.
- **Duplicate/overlap:** one component may consume multiple raw observations, and one raw observation must not be counted twice. The Memory Runtime combined DB+Redis check is an aggregate diagnostic over the database and Redis checks, not a third independent capability. The feedback-evidence check's status-dependent response names map to one stable component ID.
- **Profiles:** product profiles and their source/validation lifecycle remain host-owned. Runtime exposes the neutral descriptor catalogue and observed state; no historical default, production, minimal, contracts or catalogs profile is restored without a host definition and explicit current component bindings.
- **Tenant/security:** operational health is not tenant-scoped by default. Tenant-specific readiness requires an explicit authenticated tenant context and a separately authorized query; never leak global health details through tenant-facing APIs. Public health output contains bounded reason codes and safe metadata, not exception messages, SQL, endpoint, credentials or stack traces.
- **Freshness:** observations carry collection time and optional validity/freshness policy. Stale observations become UNKNOWN/UNAVAILABLE according to explicit policy; a cached UP must not remain healthy indefinitely.
- **Compatibility:** preserve existing raw MicroProfile Health endpoints and historical CLI golden files. Aggregate report compatibility is a separate adapter concern and must be fixture-tested across REST, gRPC and CLI before replacing legacy outputs.
- **Implementation gate:** inspect Framework for an existing neutral health/readiness contract; add the missing contract there first if none exists. Then implement a Runtime adapter over MicroProfile Health, map every current check exactly once, and add unit/Quarkus integration tests for activation, duplicate/overlap, unknown/unavailable, freshness, redaction and optional integrations before exposing an aggregate endpoint.

This is an architecture decision and implementation contract, not a claim that the Framework API, Runtime adapter or aggregate endpoint already exists. See docs/architecture/adr/ADR-READINESS-IDENTITY-CAPABILITY-CONTRACT.md.


### Framework health abstraction audit (2026-12-19)

Framework already contains initial HealthCheck, HealthRegistry, HealthResult, HealthStatus, ReadinessCheck and LivenessCheck contracts in andalus-observability. The repository-wide search found no HealthRegistry implementation and no in-repository consumer of that registry. Its current name/isEnabled model and four result states do not express stable component IDs, capability activation/policy, unavailable/not-applicable states or freshness. The module POM also declares Quarkus Arc directly. Therefore the readiness contract must evolve from this existing surface (or be separated only after a dependency-boundary review); do not create a parallel registry or assume the existing registry is already wired. Public contract signatures must remain free of MicroProfile Health and Quarkus types. Preserve existing raw MicroProfile Health endpoints while the adapter is introduced.


## Monorepo consolidation decision (2026-12-25)

The Framework source has been moved into `andalus/framework/`. The accepted target is one modular Maven monorepo, not one giant module:

- Root `pom.xml` is the only Maven reactor entry point and includes `framework/` before Runtime/API consumers.
- `framework/pom.xml` remains a nested aggregator and Framework child-module parent. It inherits the root `andalus-parent:0.0.1`; its child artifacts retain the existing Framework parent coordinates for this migration.
- Shared dependency management and Java/Quarkus version policy live at the root. Framework must remain portable; inheriting dependency management does not mean Framework modules should declare Quarkus dependencies.
- CI and publish workflows must build Framework modules from the root reactor and must not checkout/install a second Framework repository.
- Public artifact coordinates and existing module directories are preserved in this phase. Do not rename parent/artifact IDs or collapse modules until consumer, publication and compatibility evidence is available.
- The first consolidation change updates root and nested Maven parent wiring, adds Framework to the root reactor, removes external Framework bootstrap steps from CI/publish, and updates repository guidance. Full Maven verification is still required before merge.

This consolidation is additive: it does not authorize deleting modules, public APIs, tests, compatibility copies, or product integration points. Module ownership reduction remains a separate source-backed audit and implementation sequence.


## Graph adapter ownership correction (2026-12-25)

The Framework already owns the graph contract in `framework/andalus-graph`. The in-memory and Neo4j adapters and the workflow graph telemetry service consume that package, but three POMs referenced the unresolved `andalus-graph-core:1.0.0-SNAPSHOT` coordinate. The implementation aligns those dependencies with `andalus-graph:${project.version}` and adds a targeted CI build for the graph adapter reactor.

This is a dependency-ownership correction, not a new graph API or module consolidation. No modules, source files or public contracts are removed. See `docs/architecture/GRAPH_ADAPTER_SPI_ALIGNMENT.md`.

The Framework graph contract POM was also made dependency-neutral: its source uses only JDK APIs, so Quarkus Arc, Jackson Databind and Jandex indexing were removed from that contract artifact. Quarkus/Jandex remain on the concrete graph adapter/runtime side.
## Module ownership and BOM audit (2026-12-25)

The initial source/POM audit is recorded in `docs/architecture/MODULE_OWNERSHIP_AND_BOM_AUDIT.md`. Decision:

- Keep `andalus-parent` as the internal monorepo parent/reactor; do not require downstream products to inherit it.
- Add a consumer-facing `tech.kayys.andalus:andalus-bom` after the active artifact inventory and version alignment are complete.
- The neutral BOM manages explicitly supported first-party Andalus library artifacts only. It must not import Quarkus BOM or pull all modules into consumers.
- Evaluate a separate optional Quarkus alignment artifact only if downstream integration evidence justifies it.
- Current version overrides (including observed `andalus-schema-core:1.0.0-SNAPSHOT` and graph-core references) block a safe BOM release until producer coordinates are reconciled.
- No modules, public APIs, compatibility adapters, tests, or product integration points are deleted by this audit.

Next: generate the complete reactor artifact/dependency inventory, classify publishable versus internal/orphaned modules from source and release evidence, then implement the BOM with a clean external-consumer resolution test.


## Maven inventory and ownership audit update (2026-12-25)

- Added a standard-library Maven reactor inventory script at `scripts/audit_maven_reactor.py`, with unit tests and CI execution.
- First CI-generated inventory: 127 standard POM descriptors; 97 default root-reactor POMs; 1 profile-only POM; 29 POMs outside the root reactor; zero missing declared module paths; zero duplicate literal GAVs. The repository tree also contains an auxiliary `local-pom.xml`, explaining the separate 128-path raw scan.
- The 29 outside-reactor POMs are classified as unresolved support states, not deletion candidates. They include A2UI, command/audit/guardrails, disabled tool/provider modules, several Runtime modules, agent-cli, examples and a gRPC contract proof.
- The first focused ownership audit is the tool subsystem: Framework owns portable tool contracts; Runtime should own CDI/persistence/REST/security execution adapters. The active Runtime tool-runtime POM currently contains Java-content files with `.txt` extensions (107 main and 12 test), so Maven ignores the implementation. The excluded MCP module has substantial Java sources/tests but an inconsistent parent and missing runtime/Gamelan dependency wiring.
- The inventory is syntactic POM evidence. Property expressions remain literal; Maven effective-POM and dependency-tree reports remain necessary for resolved versions and transitive edges.
- No modules or source files were removed, renamed, or reactivated. Next gate: resolve the tool-runtime source-extension and missing artifact ownership blockers, then restore compilation and tests before integrating any excluded MCP code.

See `docs/architecture/MODULE_OWNERSHIP_AND_BOM_AUDIT.md` for source evidence and the full classification.
