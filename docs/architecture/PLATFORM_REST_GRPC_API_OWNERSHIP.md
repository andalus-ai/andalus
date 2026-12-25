# Platform REST and gRPC API ownership audit

**Status:** source-level audit and migration gate; no endpoint implementation or protobuf change is made by this document.
**Date:** 2026-12-17
**Scope:** `andalus-api-rest`, `andalus-api-grpc`, `andalus-sdk`, Runtime CLI and current Runtime source tree.

## Executive decision

Preserve the existing REST paths and gRPC service/method identities while their consumers and authoritative service owners are mapped. Do not repair the gRPC compile failure by adding a legacy AQLI SDK dependency, inventing compatibility classes, or replacing the old platform facade with the current Java SDK.

The source audit shows that the platform and command APIs are shared across REST and gRPC, but their current implementation dependency is not present in the Runtime source tree and is not provided by the current `andalus-sdk` facade. The next implementation must establish transport-neutral application ports and their authoritative providers before adapting either transport.

This is a cross-transport ownership problem, not a gRPC-only import problem.

## Source evidence

### Existing wire contract

`api/andalus-api-grpc/src/main/proto/andalus_api.proto` declares the `AndalusService` RPCs:

| RPC | Existing request/reply | Existing behavior represented in source |
|---|---|---|
| `GetStatus` | `StatusRequest` → `StatusReply` | Platform boundary/adapter status JSON |
| `GetReadiness` | `ReadinessRequest` → `ReadinessReply` | Aggregate platform readiness JSON |
| `GetReadinessProfile` | `ReadinessProfileRequest` → `ReadinessReply` | One readiness profile |
| `GetProductCatalog` | `CatalogRequest` → `CatalogReply` | Product surface catalog JSON |
| `GetProfilesForSurface` | `SurfaceProfilesRequest` → `ProfilesReply` | Product profiles filtered by surface |
| `GetProfileDetail` | `ProfileDetailRequest` → `ProfileDetailReply` | Product profile detail |
| `GetSdkBoundaryCatalog` | `BoundaryCatalogRequest` → `BoundaryCatalogReply` | SDK boundary catalog |
| `GetSdkBoundaryDetail` | `BoundaryDetailRequest` → `BoundaryDetailReply` | One SDK boundary |
| `DiscoverCommands` | `CommandQueryRequest` → `CommandDiscoveryReply` | Command discovery JSON |
| `IndexCommands` | `CommandQueryRequest` → `CommandIndexReply` | Command index JSON |
| `WorkbenchCommands` | `CommandQueryRequest` → `WorkbenchReply` | Workbench command JSON |

The proto uses package `andalus.api` and Java package `tech.kayys.andalus.api.grpc`. RPC names, message names, field numbers, package identity and response semantics are compatibility-sensitive. This audit does not change them.

### REST shares the same legacy facade

- `PlatformResource` exposes `/api/v1/platform/status`, `/readiness`, `/readiness/{profileId}`, `/catalog`, `/surfaces/{surfaceId}/profiles`, `/profiles/{profileId}`, `/boundaries` and `/boundaries/{boundaryId}`.
- `CommandResource` exposes `/api/v1/commands/discover`, `/index` and `/workbench`.
- Both resources initialize `Andalus.local()` and delegate to `AndalusClient.of(sdk).platform()` or `.commands()`.
- `AndalusGrpcService` follows the same delegation pattern and imports the same legacy package family.

Therefore a gRPC-only fix would leave the REST resources coupled to the unresolved facade.

### CLI is a third in-repository consumer

The CLI is not independent of this legacy client boundary:

- `cli/andalus-cli/pom.xml` directly declares `tech.kayys.andalus:andalus-aqli-sdk` using `${andalus-aqli-sdk.version}`. Its POM comment describes `andalus-tui` as retained for the transitive chain `andalus-aqli-sdk → andalus-agent`.
- `AndalusPlatformCommands` imports `tech.kayys.andalus.client.AndalusClient`, `AndalusPlatformApi`, and `AndalusPlatformStatus`. Its commands expose status/readiness, product surfaces/policies/profiles, SDK boundaries, and readiness-profile registry/validation/provider diagnostics.
- `AndalusWorkbenchCommands` uses `AndalusClient.commands()` for command discovery/index and workbench model rendering. The CLI therefore consumes the same platform and command facade families as the REST/gRPC adapters.
- `AndalusCliContext` explicitly resolves an `AndalusClient` and documents that CLI domain access is through SDK facades. `AndalusPlatformCommandsTest` constructs `AndalusAqliSdk.local()` and verifies platform/readiness/profile/boundary commands.

This expands the compatibility inventory: the legacy facade is consumed by REST, gRPC, and the CLI. Do not remove or replace the REST dependency in isolation, or treat the CLI dependency as proof that every legacy type is correctly supplied by the declared artifact. The CLI POM's dependency and source imports must be migrated together with the transport adapters after artifact ownership and current CLI behavior are established.

### Current SDK and Framework command module are different surfaces

The current `api/andalus-sdk` source exposes `tech.kayys.andalus.sdk.client.AndalusClient`, created from an `AndalusAgent` and workspace `Path`. Its public groups are providers, models, inference, projects, sessions, executions, sandboxes and artifacts. It is not a drop-in replacement for the platform facade.

The Framework repository does contain `framework/andalus-command` sources for `AndalusCommandApi` and `AndalusCommandDiscoveryService`. Their current responsibilities need to be distinguished:

- `AndalusCommandApi` is a facade that directly holds `AndalusAqliSdk`, calls `sdk.commandDiscovery(query)` / `sdk.workbench(query)`, and serializes the result. It is not an independent host registry port.
- `AndalusCommandDiscoveryService` filters a caller-supplied `List<WorkbenchCommand>` / `AndalusWorkbenchModel`. It does not own command registration, persistence, tenant scope, authorization, or the source of the workbench model.
- The module README explicitly tells the host application to implement the discovery service and expose its result. That makes the host's command registry/workbench composition authoritative.
- The inspected Framework source tree did not contain the declaration for `AndalusAqliSdk` or `WorkbenchCommandQuery`; their source/artifact ownership and the module's actual reactor/dependency wiring still need verification.
- The Framework repository's default reactor is rooted at `pom.xml` and includes only the `framework` module; `framework/pom.xml` does not list `andalus-command` among its child modules. The command module therefore is not built by the default reactor as currently declared.
- `framework/andalus-command/pom.xml` declares parent `andalus-framework-parent:1.0.0-SNAPSHOT`, while the inspected `framework/pom.xml` inherits the root build version `0.0.1`; its `../pom.xml` relative parent is therefore inconsistent with the declared parent version. The module POM also declares no dependencies that supply its imported `tech.kayys.andalus.client` and `tech.kayys.andalus.workbench` types.
- Repository code search found these imports/usages in the command module but did not locate source declarations for `AndalusAqliSdk` or `WorkbenchCommandQuery` elsewhere in the Framework repository. This does not rule out a historical or externally published artifact, but no current default-reactor dependency path is evidenced.
- The Framework top-level README lists `andalus-command` as a module, which does not match the default reactor module list. Treat this as repository metadata drift until the module owner confirms whether it is intentionally external/legacy or should be restored as a supported module.

Therefore Framework has command-discovery models/utility and a legacy SDK facade, but the audit has not found a portable command-registry SPI or an authoritative host registry implementation. Do not infer that the existence of `AndalusCommandApi` solves the Runtime transport integration.

### Dependency and history evidence

- On 2026-10-16, both `andalus-api-rest` and `andalus-api-grpc` declared `tech.kayys.andalus:andalus-aqli-sdk`; their resource/service source at that point already imported the legacy `tech.kayys.andalus.client`, `.command`, and `.workbench` types.
- On 2026-12-10, commit `bae2c2c30a2b52b05b830fc93e940216fc166f32` removed `andalus-aqli-sdk` from the gRPC POM only. The same commit did not migrate `AndalusGrpcService` imports or its `AndalusAqliSdk` field. The current gRPC POM still has no direct AQLI SDK dependency, while the REST POM still declares it. This is a concrete dependency/source mismatch and a likely direct cause of the current gRPC compile blocker; it does not establish that the AQLI artifact actually owns every legacy type.
- The inspected `bhangun/aqli` repository is an inference engine repository; its current recursive source tree contains no `andalus-aqli-sdk` Maven module and no declarations for `AndalusAqliSdk`, `AndalusPlatformApi`, or `WorkbenchCommandQuery`. This bounded source finding cannot rule out a separately published historical artifact.
- The current `andalus-framework` root POM still manages `tech.kayys.andalus:andalus-aqli-sdk` at `1.0.0-SNAPSHOT`; `framework/a2ui/andalus-a2ui/pom.xml` declares that artifact using `${project.version}`. A2UI source consumes `tech.kayys.andalus.aqli.sdk` run-query/result types (for example, `AgentRunHistoryQuery`, `AgentRunEvents`, and `AgentRunStatus`). This confirms an active Framework-side SDK consumption path, but it does not prove that the artifact contains the separate legacy `tech.kayys.andalus.client` / `workbench` facade types required by REST/gRPC and `andalus-command`. The Framework root reactor itself still lists only the `framework` aggregator, so the A2UI module's actual publication/build path must be checked separately.
- The A2UI dependency is not the current AQLI SDK artifact. In `andalus-ai/aqli`, the SDK is built as Gradle projects `:sdk:aqli-sdk-api` and `:sdk:aqli-sdk-core`, with group `tech.kayys.aqli`, version `0.1.0-SNAPSHOT`, and canonical packages under `tech.kayys.aqli.sdk`. A2UI instead imports `tech.kayys.andalus.aqli.sdk` and declares `tech.kayys.andalus:andalus-aqli-sdk:1.0.0-SNAPSHOT`. The AQLI repository's current tree contains no Maven module producing that Andalus-coordinate artifact and no declarations for the A2UI run-query/status types or `WayangAqliSdk`; organization code search finds the artifact coordinate only in the Framework root POM and A2UI POM. This establishes that the current AQLI SDK build is not the producer for the A2UI artifact. It does not rule out a separately published historical/private artifact, whose package contents still need verification.
- The A2UI Maven parent chain is also unresolved: `framework/a2ui/pom.xml` declares parent `andalus-parent:1.0.0-SNAPSHOT` but its `../pom.xml` resolves to `framework/pom.xml`, whose artifact is `andalus-framework-parent:0.0.1`. Further, the default root reactor includes only `framework`, and `framework/pom.xml` does not include `a2ui`; the A2UI modules are therefore outside the default reactor. Do not treat their dependency declaration as proof of a currently buildable or published artifact.
- The Framework command module was already an orphan before the Wayang-to-Andalus rename: at parent commit `3375cc7718098ab14371d436b6a2ff94f1ca792a` (2026-09-20), it existed as `framework/wayang-command`, declared the same `1.0.0-SNAPSHOT` parent mismatch, and was absent from `framework/pom.xml`'s module list. The 2026-09-21 rename carried it forward as `framework/andalus-command`; the exclusion and parent mismatch were not introduced by that rename.

This narrows the diagnosis: the gRPC POM change removed a previously declared dependency without migrating its legacy imports, while the command helper module was already excluded and incomplete before the rename. Restore neither dependency nor module membership blindly; first identify the artifact and semantic owners, then migrate both transports coherently.


The Runtime repository's recursive source tree contains the REST resources and gRPC service, but no source declarations for `AndalusPlatformApi`, `AndalusAqliSdk`, `AndalusCommandApi` or `WorkbenchCommandQuery`. The Framework repository contains `AndalusCommandApi` and `AndalusCommandDiscoveryService`, but those sources still refer to the legacy client/workbench types described above. The current Runtime SDK source contains only the new `tech.kayys.andalus.sdk.client` entry point for the inspected client class.

This is a bounded source-tree finding, not proof that no historical or externally published artifact ever supplied the missing types. The build, branch and artifact history must be checked before removing any compatibility surface.

## Ownership map and implementation gates

| API family | Intended semantic owner | Transport responsibility | Gate before implementation |
|---|---|---|---|
| Runtime status | Runtime operational/application services | REST/gRPC map an immutable status view | Identify registered status contributors and define degraded/unavailable behavior; do not invent a static status payload |
| Runtime readiness | Runtime readiness checks and profile evaluation | REST/gRPC map report and profile detail | Reuse the authoritative readiness registry/report; establish profile source and authorization |
| Product catalog and product profiles | Consuming application or optional product integration, unless a genuinely neutral capability catalog is proven | Transport maps an application-provided catalog view | Do not move product surfaces/policies into neutral Runtime by default; identify actual consumers and host extension point |
| SDK boundary catalog | Versioned architecture/SDK metadata owner | Transport serializes the same catalog | Identify canonical metadata source and versioning policy; do not duplicate a second handwritten catalog in each transport |
| Command discovery/index/workbench | Host application owns the command registry and workbench model; Framework currently supplies command value/discovery helpers, not an authoritative registry | Transport validates filters and maps host-authorized discovery results | Resolve the Framework module's reactor/parent/dependency mismatch and missing type ownership before reuse; then identify registry SPI, command identity/version, tenant scope and authorization; do not scan developer workspaces or invent commands |
| Current agent/provider/project/session SDK APIs | `andalus-sdk` and its owning Runtime/Framework contracts | Client SDK surface; not a platform-health or product-catalog implementation | Keep this distinct from the legacy platform facade |

The semantic owner must be transport-neutral. REST and gRPC should be thin adapters over the same application service/port where behavior is shared. Framework changes are required only if an existing portable contract is missing; do not create a duplicate Framework SPI to solve an application service composition problem.

## Recommended migration sequence

1. **Confirm consumers and compatibility.** Inventory generated gRPC clients, REST callers, CLI consumers, release artifacts and published versions. Record which endpoints/RPCs are externally supported versus internal/experimental.
2. **Locate historical implementation and artifact ownership.** Inspect prior tags/branches and Maven dependency metadata for the legacy facade. Establish whether the types were intentionally removed, moved, or are supplied by a separately published artifact. Do not add that artifact as a blind compile fix.
3. **Resolve semantic owners.** For status/readiness, identify Runtime's actual contributors and report types. For product profiles and commands, establish whether the authoritative registry belongs to Runtime, an optional integration, or a consuming product. For SDK boundaries, identify one canonical metadata source.
4. **Define the smallest application ports.** Add ports only for semantics that are genuinely needed by more than one transport. Keep them in the application/runtime layer that owns the data; do not make Runtime Core depend on REST, gRPC, or the client SDK.
5. **Implement shared application services and adapters.** Migrate REST and gRPC together. Preserve REST paths, gRPC RPC/message identity, response meaning and structured failure behavior. Validate authorization and tenant scope before returning application data.
6. **Add contract and behavior tests.** Cover empty, unavailable, failed and partial states; invalid filters/profile IDs; authorization; tenant isolation; and equivalent REST/gRPC results for shared semantics. Compile generated protobuf clients against the unchanged descriptor.
7. **Reconcile CLI and documentation.** Migrate CLI consumers to the authoritative application/client surface or clearly classify them as optional legacy commands. Update the API compatibility matrix and release notes before deprecating any public surface.

## Non-goals and prohibitions

- Do not add `tech.kayys.andalus:andalus-aqli-sdk` to the gRPC module as a compile workaround. Repository guidance already states that the gRPC module does not need it and that new AQLI integrations use canonical `tech.kayys.aqli` coordinates.
- Do not use the current `AndalusClient` SDK as a substitute for platform status/readiness or product command discovery.
- Do not add synthetic providers, profiles, commands, readiness checks or boundary entries merely to satisfy non-null responses.
- Do not silently remove RPCs, REST paths, generated types, or CLI commands.
- Do not place transport dependencies in Framework contracts or make Runtime Core depend on REST/gRPC.
- Do not claim the migration is complete based on compilation alone; semantic ownership, authorization, tenant scope and behavior parity are acceptance requirements.

## Current blocker

The recorded Runtime CI failure in `AndalusGrpcService` is consistent with unresolved legacy package imports. This audit establishes that the REST platform/command resources share the same legacy facade, while the current SDK is not API-compatible. A safe code fix is blocked until the historical implementation/artifact and authoritative semantic owners are identified.

**Validation:** documentation/source audit only. No Maven build or tests are claimed by this document.


## Historical Wayang SDK lineage (source snapshot before the 2026-07-19 reorganization)

The original Wayang repository provides a concrete historical source for the platform/command facade shape. At parent commit `6e13700e67f23636aef7745d436da0c9b509ba83` (the parent of reorganization commit `e477a494f671bb9b652af603ff105d466600db30`), the repository contained the following in `api/wayang-client`:

- `WayangPlatformApi`, a transport-neutral client facade over `WayangGollekSdk` and `WayangWireApi`. It grouped status, readiness, product surfaces/policies/profiles, SDK boundaries, code-agent extension discovery and readiness-profile registry/validation operations.
- `WayangPlatformEnvelopes` and `WayangPlatformStatus`, plus `ProductSurface`, `ProductSurfacePolicy` and `ProductProfile` value/catalog types. The facade owned JSON envelope construction/serialization rather than making REST or gRPC each define the payload.
- `WayangGollekSdk` default operations for platform readiness, readiness-profile discovery/validation, product-profile lookup and SDK-boundary catalog/validation. These methods delegated to SDK-owned readiness/catalog components.
- `WayangCommandApi` and `WorkbenchCommandQuery`/envelope types. The command facade delegated `workbench(query)` and `commandDiscovery(query)` to the configured SDK and exposed shared discovery/index/workbench envelopes.

This is evidence that the earlier design separated SDK semantics and JSON projection from transport adapters. It is not evidence that every historical Wayang behavior should be copied into Andalus: product-surface catalogs and workbench commands still require an explicit owner in the consuming application, while Runtime readiness/status must be backed by current Runtime contributors.

### Reorganization caveat

The Wayang current-main snapshot is not a safe dependency or build reference for these types. The 2026-07-19 reorganization commit removed the historical `api/wayang-client/.../WayangPlatformApi.java` (298 lines). In the current recursive tree, `core/wayang-client/.../WayangClient.java` still constructs and returns `WayangPlatformApi`, but no `WayangPlatformApi.java` declaration is present. The current REST and gRPC adapter sources also import `tech.kayys.wayang.gollek.sdk.*`, while the current client SDK sources inspected are declared under `tech.kayys.wayang.client`. This indicates unresolved source/package drift in the current Wayang snapshot; it must not be treated as a complete, compilable source of truth without further repair/history inspection.

The migration evidence therefore supports recovering the *boundary pattern* (SDK-owned semantic operations + one shared envelope mapper + thin REST/gRPC adapters), not restoring an old Wayang artifact or mechanically copying the former API. For Andalus, implement only the operations whose semantic owners and current data sources are established. Preserve the existing Andalus wire identities and keep product/command catalogs host-owned unless a real neutral registry is demonstrated.

**Historical source references:** [Wayang reorganization commit](https://github.com/n90d1n9/wayang/commit/e477a494f671bb9b652af603ff105d466600db30), [pre-reorganization Wayang SDK facade](https://github.com/n90d1n9/wayang/blob/6e13700e67f23636aef7745d436da0c9b509ba83/api/wayang-client/src/main/java/tech/kayys/wayang/client/WayangPlatformApi.java), [pre-reorganization SDK contract](https://github.com/n90d1n9/wayang/blob/6e13700e67f23636aef7745d436da0c9b509ba83/api/wayang-client/src/main/java/tech/kayys/wayang/client/WayangGollekSdk.java).


### Artifact publication and producer audit (2026-12-17)

A further audit of the Andalus build and publication history narrows the artifact question:

- The root POM defines `andalus-aqli-sdk.version=1.0.0-SNAPSHOT` and manages `tech.kayys.andalus:andalus-aqli-sdk`, but the current Maven reactor has no `andalus-aqli-sdk` module. The current source tree likewise has no module directory producing that artifact.
- The same dependency is declared by `api/andalus-sdk`, `api/andalus-api-rest`, and `cli/andalus-cli`. The CLI POM comment also describes an expected transitive chain `andalus-aqli-sdk → andalus-agent`. This dependency graph is therefore broader than the HTTP/gRPC transport adapters.
- The current `api/andalus-sdk` source has a separate public entry point at `tech.kayys.andalus.sdk.client.AndalusClient`; it groups provider/model/inference/project/session/execution/sandbox/artifact APIs. It does not expose the legacy `tech.kayys.andalus.client.AndalusClient` platform/command facade used by the REST and CLI sources. The similarly named client classes are not interchangeable.
- The Andalus root publication history shows the package destination changed from `maven.pkg.github.com/workkayys/andalus` to `maven.pkg.github.com/andalus-ai/andalus` in commit `56b10425e258` (2026-11-25). The root publish workflow publishes the root Maven reactor; there is no reactor module for `andalus-aqli-sdk`. The old `workkayys/andalus` repository lookup is currently unavailable, so it cannot establish the historical producer.
- The current AQLI repository builds `tech.kayys.aqli:aqli-sdk-api` and `aqli-sdk-core` as Gradle modules; it is not a producer of `tech.kayys.andalus:andalus-aqli-sdk`. Public organization code search also finds the latter coordinate only in the Andalus/Framework POM declarations, not a producer source module.

**Conclusion:** within the repositories and public build configuration inspected, `tech.kayys.andalus:andalus-aqli-sdk:1.0.0-SNAPSHOT` is a referenced external artifact with no identified current source producer or reactor publication path. Its historical binary may exist in a private/legacy GitHub Packages namespace or a developer-local Maven repository; public source inspection cannot prove whether it was ever published or what exact classes a given binary contains. Do not remove it, recreate it, or add it back to gRPC based on coordinate inference alone. The next decisive evidence would be an authenticated package listing/download or the original publishing repository/workflow plus the exact binary's class/package inventory.

**Build lineage references:** [initial Andalus build/publish setup](https://github.com/andalus-ai/andalus/commit/337e5e793bca), [AQLI SDK dependency alignment](https://github.com/andalus-ai/andalus/commit/05d7146d4656), [GitHub Packages owner correction](https://github.com/andalus-ai/andalus/commit/56b10425e258), [current root POM](https://github.com/andalus-ai/andalus/blob/main/pom.xml), [current Andalus SDK entry point](https://github.com/andalus-ai/andalus/blob/main/api/andalus-sdk/src/main/java/tech/kayys/andalus/sdk/client/AndalusClient.java).


### Follow-up: authoritative AQLI repository inspection (2026-12-18)

The repository identified by the project owner, [andalus-ai/aqli](https://github.com/andalus-ai/aqli), has now been inspected directly. This removes ambiguity about which current AQLI source repository is relevant, but it does not identify it as the producer of the legacy Andalus artifact:

- The repository is a Gradle multi-project build (aqli-engine), not a Maven reactor. Its root build sets group = "tech.kayys.aqli" and version 0.1.0-SNAPSHOT for subprojects.
- The current SDK modules are :sdk:aqli-sdk-api, :sdk:aqli-sdk-core, and :sdk:aqli-sdk; the public API module declares tech.kayys.aqli.sdk.api.AqliClient. The SDK README and consolidation decision identify that as the canonical AQLI client contract.
- The repository tree contains no AndalusAqliSdk, no tech.kayys.andalus.aqli.sdk source package, and no source declaration for the legacy platform/command/workbench facade types used by Andalus REST/CLI consumers.
- Root Gradle publication config creates a mavenJava publication for Java subprojects but configures only mavenLocal() as a publication repository. The CI workflow's snapshot job is explicitly named “Publish Snapshot to Maven Local” and runs ./gradlew --no-daemon publishToMavenLocal -x test. The inspected CI and release workflows do not configure a GitHub Packages Maven destination for this artifact.
- The repository's SDK contract consolidation document explicitly distinguishes the public AQLI client contract from server resources, server runtime composition, CLI presentation and transport implementations. It also records multiple AQLI-local compatibility APIs still under consolidation; none are the missing Andalus platform facade.

**Updated conclusion:** andalus-ai/aqli is the authoritative current AQLI source repository, but its inspected current build and source do not produce tech.kayys.andalus:andalus-aqli-sdk:1.0.0-SNAPSHOT. The current AQLI SDK is a separate tech.kayys.aqli product/API family. Do not solve the Andalus dependency by renaming coordinates, adding a dependency on an arbitrary AQLI module, or importing AQLI's inference client as a substitute for platform status/readiness/command semantics. The historical Andalus-coordinate binary may still exist in GitHub Packages or another Maven repository; resolving that requires an authenticated package listing/download or the original publisher's source/workflow and binary class inventory.

**AQLI source references:** [AQLI root build](https://github.com/andalus-ai/aqli/blob/main/build.gradle.kts), [AQLI SDK module map](https://github.com/andalus-ai/aqli/blob/main/framework/sdk/README.md), [canonical AQLI client API](https://github.com/andalus-ai/aqli/tree/main/framework/sdk/aqli-sdk-api/src/main/java/tech/kayys/aqli/sdk/api), [SDK contract consolidation](https://github.com/andalus-ai/aqli/blob/main/docs/architecture/SDK_CONTRACT_CONSOLIDATION.md), [CI snapshot publication workflow](https://github.com/andalus-ai/aqli/blob/main/.github/workflows/ci.yml).

**Validation:** public source/build/workflow inspection only. No AQLI build, package download, or Andalus Maven build was run for this follow-up.


### Follow-up: Runtime readiness contributor inventory (2026-12-18)

This inventory narrows the aggregate-readiness migration gate to checks actually present in the current Runtime source tree. It is not a claim that the legacy readiness profile registry or its report implementation has been recovered.

| Runtime contributor | Registration/activation semantics | What it establishes | Aggregation rule |
|---|---|---|---|
| `AgentRuntimeRegistrationReadiness` | CDI application-scoped state holder; exposes a MicroProfile `@Readiness` check. Initial state is `NOT_CONFIGURED`. | Distributed agent registration lifecycle state. `NOT_CONFIGURED` is deliberately treated as ready; STARTING, DEGRADED and STOPPED are down. | Include when the distributed-registration capability is enabled; do not make an unused registration subsystem a platform prerequisite. |
| `PostgresExecutionCheckpointReadinessCheck` | CDI `HealthCheck`, `@Readiness`, and build-property-gated by `andalus.execution.checkpoint-store=postgres`. | Read-only verification of the PostgreSQL checkpoint schema through the configured store. | Include only for the explicitly selected PostgreSQL checkpoint backend. It does not represent all checkpoint-store implementations. |
| `FeedbackEvidenceReadinessCheck` | CDI `HealthCheck` and `@Readiness`; resolves a `DataSource` through CDI `Instance`. | Read-only verification of the durable feedback evidence ledger schema; missing/ambiguous datasource or database/schema failure is down. | Treat as a required capability only when feedback evidence is enabled/required by the host deployment. The current check itself has no build-property gate in the inspected source. |
| `ShadowEvaluationTrustReadinessCheck` | CDI `HealthCheck` and `@Readiness`; requires unique datasource, manifest verifier, key resolver, byte-only artifact resolver and execution boundary. | Verifies trust registry schema and requires container or micro-VM isolation for evaluator execution. | Treat as required when shadow evaluation is enabled/required. Do not silently downgrade the isolation requirement. |

#### Important distinctions

- These checks use MicroProfile Health and are operational contributors. They are not interchangeable with the legacy `AndalusReadinessReport`, readiness-profile descriptors, profile validation policy, profile source registry or JSON envelope.
- The registration class is a CDI state holder that supplies a health-check function; it is not itself declared as a `HealthCheck` implementation.
- The checkpoint check is conditional on the selected PostgreSQL backend. Its absence under another backend must not be interpreted as a failed checkpoint subsystem.
- Feedback-evidence and shadow-evaluation checks are present in Runtime Core and fail closed when their required dependencies are unavailable. Whether a host enables those capabilities is a separate deployment-policy decision; aggregate readiness must not turn every optional capability into a global prerequisite.
- Health output deliberately redacts database/SQL details. A future aggregator must preserve that property and must not expose credentials, connection strings, hostnames or raw exception messages.
- A platform-level readiness service should consume the health/readiness system's registered results or a narrow adapter over it. It should not duplicate each check's database/schema logic or maintain a second manually synchronized list of contributors.
- The inspected source does not establish a Runtime-owned profile registry, profile-to-contributor binding policy, profile authorization rules, or a stable transport-neutral aggregate report matching the legacy SDK contract. Those remain explicit blockers before restoring `/readiness/{profileId}` semantics.

#### Implementation boundary

1. Use MicroProfile Health as the operational source of truth for registered readiness checks; do not create parallel CDI discovery or re-probe subsystem dependencies in the platform service.
2. Add a transport-neutral aggregate application service only after its report semantics are defined: status mapping, check identity, optional/disabled capability treatment, partial/unavailable behavior and timestamp/freshness policy.
3. Keep profile selection/evaluation separate from raw health collection. A profile requires an authoritative descriptor source and explicit policy for required, optional and excluded checks.
4. Keep REST, gRPC and CLI as projections of the same application result. JSON/protobuf/text serialization remains at the adapter edge.
5. Add tests for disabled optional capabilities, missing required capabilities, ambiguous CDI providers, failing probes, redaction and equivalent REST/gRPC results before replacing the legacy facade.

**Source references:** [AgentRuntimeRegistrationReadiness](https://github.com/andalus-ai/andalus/blob/main/runtime/andalus-runtime-core/src/main/java/tech/kayys/andalus/coordination/discovery/AgentRuntimeRegistrationReadiness.java), [PostgresExecutionCheckpointReadinessCheck](https://github.com/andalus-ai/andalus/blob/main/runtime/andalus-runtime-core/src/main/java/tech/kayys/andalus/execution/PostgresExecutionCheckpointReadinessCheck.java), [FeedbackEvidenceReadinessCheck](https://github.com/andalus-ai/andalus/blob/main/runtime/andalus-runtime-core/src/main/java/tech/kayys/andalus/runtime/learning/FeedbackEvidenceReadinessCheck.java), [ShadowEvaluationTrustReadinessCheck](https://github.com/andalus-ai/andalus/blob/main/runtime/andalus-runtime-core/src/main/java/tech/kayys/andalus/runtime/learning/ShadowEvaluationTrustReadinessCheck.java).

**Validation:** current-main source inspection only. No code, dependency or transport contract changed; no build or tests run.
### Follow-up: component identity and aggregation policy (2026-12-19)

The source inventory is now paired with [READINESS_COMPONENT_IDENTITY_AND_POLICY.md](READINESS_COMPONENT_IDENTITY_AND_POLICY.md). The proposed contract separates stable component identity, host-owned capability enablement, required/optional/diagnostic policy, raw health observation and aggregate outcome. Its current component IDs are provisional, not public API.

Important compatibility boundary: changing the platform aggregate's policy does not change the native MicroProfile readiness endpoint. All existing `@Readiness` checks continue to participate in that endpoint, including the overlapping Memory Runtime DB+Redis checks. Any move to diagnostic groups or consolidation into one memory check requires a separate source change and native endpoint compatibility tests.

### Follow-up: complete MicroProfile Health surface inventory (2026-12-18)

The earlier four-contributor inventory was incomplete. A repository-wide source-tree scan found seven readiness contributors in `andalus-runtime-core` and three readiness checks plus one liveness check in `andalus-memory-runtime`. This section records the full source-visible surface; it does not imply all checks should be mandatory platform prerequisites.

| Source contributor | Health response name(s) | Registration and observed semantics | Aggregation consequence |
|---|---|---|---|
| `AgentRuntimeRegistrationReadiness` | `agent-runtime-registration` | CDI state holder exposes a `@Readiness` method. Initial `NOT_CONFIGURED` is UP; STARTING, DEGRADED and STOPPED are DOWN. | Include only when the host enables distributed registration. The check itself does not expose a deployment capability flag. |
| `PostgresExecutionCheckpointReadinessCheck` | `execution-checkpoint-store` | A `HealthCheck` bean gated by `andalus.execution.checkpoint-store=postgres`; verifies PostgreSQL checkpoint schema read-only. | Include only for the selected PostgreSQL backend. Other checkpoint backends are outside this check's scope. |
| `FeedbackEvidenceReadinessCheck` | UP: `feedback-admitted-ledger`; DOWN: `feedback-evidence-store` | Always registered in the inspected source; no build-property gate. Resolves a `DataSource` through CDI `Instance`; missing/ambiguous datasource or schema/database failure is DOWN. | Host capability enablement must decide whether feedback evidence is required. The response name changes with status, so it is not yet a stable identity for a report keyed by check name. |
| `ShadowEvaluationTrustReadinessCheck` | `shadow-evaluation-trust` | Always registered in the inspected source; no build-property gate. Requires unique datasource, manifest verifier, public-key resolver, byte-only artifact resolver and container/micro-VM execution boundary; verifies trust-registry schema. | Treat as required only when shadow evaluation is enabled/required. A missing optional capability currently appears DOWN; host policy is not encoded in this check. |
| `ExecutionLeaseHealthCheck` | `execution-lease-heartbeats` | A `@Readiness` method with a 60-second stale threshold. The observer tracks heartbeat timestamps only for heartbeat-enabled executions; an empty tracked set is fresh. Renewal/ownership counters are diagnostic data. | Do not fail readiness merely because no heartbeat-enabled execution is active. Freshness alone does not represent every renewal failure; retain counters as diagnostics. |
| `ObservabilityPublisherHealthCheck` | `observability-publisher` | A `@Readiness` method. No configured publisher is UP; non-bounded publishers are UP; a bounded async publisher is DOWN only when its worker is not alive. Queue saturation and drops are explicitly diagnostic. | Optional observability must not become a global readiness gate. Queue pressure/drop counts belong in diagnostics/alerts, not readiness failure. |
| `AnpKeyRotationRecoveryHealthCheck` | `anp-key-rotation-recovery` | A `@Readiness` method over the durable recovery queue. Pending, due, leased and dead-letter counts/age are reported while UP; inability to read recovery status propagates as a failed health check. | Backlog and dead letters are operator diagnostics, not readiness failures. Durable queue observability itself is required when this subsystem is installed. |
| `MemoryServiceHealthCheck` | `memory-service-readiness`, `database`, `redis` | Three `@Readiness` checks: one combined DB+Redis probe and separate DB and Redis probes. The class also supplies an always-UP `@Liveness` response named `memory-service-liveness`. | Avoid counting the combined and individual checks as independent required capabilities. This implementation blocks with `await().indefinitely()` and returns raw exception messages in health data; track as a hardening item before exposing health details outside the trusted operator boundary. |

#### Contract and implementation findings

- There are ten source-declared readiness response names across these modules, but the feedback-evidence check changes its response name between UP and DOWN. The memory module also reports overlapping combined and per-dependency checks. Therefore a future report cannot safely assume that every response name is a stable capability ID or that each response corresponds to one independent capability.
- The check class name, CDI bean name and `HealthCheckResponse` name are distinct concepts. A transport-neutral report needs an explicit stable identity policy; it must not silently key by a class name or by a status-dependent response name.
- Registration is not equivalent to capability enablement. The PostgreSQL check has an explicit build-property gate; registration readiness encodes NOT_CONFIGURED as UP; observability treats absence as UP; feedback and shadow checks currently fail when their dependencies are absent despite having no capability gate; memory checks are unconditional in their module.
- Several checks intentionally return UP while surfacing operational debt (lease counters, observability queue/drop counts, ANP backlog/dead letters). A profile policy must distinguish service availability from alert/diagnostic severity rather than converting every nonzero diagnostic into DOWN.
- Memory readiness currently duplicates dependency probes and performs blocking waits inside health-check calls. Its exception message can disclose lower-layer details. This is a source-level hardening finding, not a change made by this audit; do not copy this response-data pattern into new checks.
- MicroProfile Health remains the operational collection mechanism. Do not introduce a parallel CDI scanner, duplicate database probes, or a manually synchronized registry. If stable component identities and host capability metadata are needed, define them as a separate policy/catalog layer over the registered health results.
- Before implementing a legacy-compatible aggregate report, decide stable IDs, status mapping, disabled/optional/unavailable semantics, duplicate/overlapping checks, freshness, tenant/authorization visibility and redaction. Then adapt REST, gRPC and CLI to one application result.

**Source references:** [Agent registration](https://github.com/andalus-ai/andalus/blob/main/runtime/andalus-runtime-core/src/main/java/tech/kayys/andalus/coordination/discovery/AgentRuntimeRegistrationReadiness.java), [PostgreSQL checkpoint](https://github.com/andalus-ai/andalus/blob/main/runtime/andalus-runtime-core/src/main/java/tech/kayys/andalus/execution/PostgresExecutionCheckpointReadinessCheck.java), [Feedback evidence](https://github.com/andalus-ai/andalus/blob/main/runtime/andalus-runtime-core/src/main/java/tech/kayys/andalus/runtime/learning/FeedbackEvidenceReadinessCheck.java), [Shadow evaluation](https://github.com/andalus-ai/andalus/blob/main/runtime/andalus-runtime-core/src/main/java/tech/kayys/andalus/runtime/learning/ShadowEvaluationTrustReadinessCheck.java), [Execution lease](https://github.com/andalus-ai/andalus/blob/main/runtime/andalus-runtime-core/src/main/java/tech/kayys/andalus/execution/event/observability/ExecutionLeaseHealthCheck.java), [Observability publisher](https://github.com/andalus-ai/andalus/blob/main/runtime/andalus-runtime-core/src/main/java/tech/kayys/andalus/execution/event/observability/ObservabilityPublisherHealthCheck.java), [ANP key rotation](https://github.com/andalus-ai/andalus/blob/main/runtime/andalus-runtime-core/src/main/java/tech/kayys/andalus/runtime/identity/AnpKeyRotationRecoveryHealthCheck.java), [Memory health](https://github.com/andalus-ai/andalus/blob/main/runtime/andalus-memory-runtime/src/main/java/tech/kayys/andalus/memory/health/MemoryServiceHealthCheck.java).

**Validation:** current-main source-tree and source-file inspection only. Documentation-only; no runtime code, dependencies, health response names or REST/gRPC contracts changed. No build or tests run.

## Legacy platform API compatibility map (2026-12-18)

The current REST, gRPC and CLI source consumers establish the compatibility surface, but not the implementation ownership. The legacy facade declarations (`AndalusAqliSdk`, `AndalusPlatformApi`, `AndalusCommandApi`, `WorkbenchCommandQuery`, and related value types) are not present in the current Andalus Runtime source tree. The current `api/andalus-sdk` client is a separate product SDK and is not a replacement for these contracts.

### Operation inventory and ownership decision

| Legacy operation | Existing consumer surface | Evidence-backed semantic owner / migration gate |
|---|---|---|
| Platform status | REST `GET /api/v1/platform/status`; gRPC `GetStatus`; CLI `status` | Runtime host status application service. Define one aggregation contract over actual runtime contributors; do not synthesize status from provider/model APIs. |
| Aggregate readiness | REST `GET /api/v1/platform/readiness`; gRPC `GetReadiness`; CLI `status --readiness` | Runtime readiness aggregation over registered health/readiness contributors. Existing individual runtime checks are evidence sources, not proof that a platform-level aggregator or report contract already exists. |
| Profile readiness | REST `GET /api/v1/platform/readiness/{profileId}`; gRPC `GetReadinessProfile`; CLI `status --readiness-profile` | A real readiness-profile registry and validation policy must be identified or introduced with an explicit owner. Do not recreate profile descriptors/config diagnostics from CLI imports alone. |
| Product catalog | REST `GET /api/v1/platform/catalog`; gRPC `GetProductCatalog`; CLI `products` | Host/product integration registry. AQLI model/provider catalogs are not product-surface catalogs. Keep product-specific entries outside neutral Runtime defaults. |
| Profiles for surface | REST `GET /api/v1/platform/surfaces/{surfaceId}/profiles`; gRPC `GetProfilesForSurface`; CLI product/profile views | Same host-owned product surface/profile registry as the product catalog; no independent second registry. |
| Product profile detail | REST `GET /api/v1/platform/profiles/{profileId}`; gRPC `GetProfileDetail`; CLI product views | Same product profile registry and identity/authorization policy. |
| SDK-boundary catalog | REST `GET /api/v1/platform/boundaries`; gRPC `GetSdkBoundaryCatalog`; CLI `sdk-boundaries` | Curated SDK/module ownership metadata with a documented source of truth. Do not claim the current runtime model catalog or Java dependency graph is this catalog. |
| SDK-boundary detail | REST `GET /api/v1/platform/boundaries/{boundaryId}`; gRPC `GetSdkBoundaryDetail`; CLI `sdk-boundaries <id>` | Same boundary metadata source; detail must resolve from the same catalog and preserve not-found semantics. |
| Command discovery | REST `GET /api/v1/commands/discover`; gRPC `DiscoverCommands`; CLI workbench discovery | Host command registry/provider SPI, with tenant/identity-aware filtering and authorization. Framework `andalus-command` currently provides query/filter helpers, not an authoritative registration or persistence source. |
| Command index | REST `GET /api/v1/commands/index`; gRPC `IndexCommands`; CLI command indexing | Projection of the same command registry used by discovery; must not be a separately populated registry. |
| Workbench model | REST `GET /api/v1/commands/workbench`; gRPC `WorkbenchCommands`; CLI workbench rendering | Host-owned workbench projection built from registered commands and capabilities. The renderer belongs to CLI/UI; the authoritative command definitions do not. |

### Current adapter risks confirmed in source

- `PlatformResource` and `CommandResource` instantiate `Andalus.local()` into a field and construct the legacy facade for each request. They are not thin adapters over an injected application service; the SDK/facade types they import are absent from the current source tree.
- `AndalusGrpcService` repeats the same local-SDK/facade composition and JSON projection. It uses `@Inject` without an injected dependency in the inspected source. This is duplicated composition across transports, not a shared application boundary.
- REST and gRPC both return JSON strings/envelopes for several operations. Preserve their externally visible paths, protobuf service/RPC/message/field identities and JSON shapes until contract fixtures establish a safe migration. Avoid transport-specific recomputation of domain semantics.
- `AndalusPlatformCommands` is a third consumer. It uses the same legacy platform facade for status/readiness/catalog/boundary operations and additionally exposes readiness registry diagnostics and workbench behavior. CLI output formatting is a projection, not the owner of readiness or command data.
- The current `api/andalus-sdk` `AndalusClient` exposes provider, model, inference, project, session, execution, sandbox and artifact APIs. It does not expose the legacy `.platform()` or `.commands()` semantics. A class-name match is not a compatibility match.
- Runtime source contains individual health/readiness contributors (for example checkpoint, registration, feedback-evidence and shadow-evaluation checks) and a separate inference model catalog. These are potential contributors to a future aggregator, not proof that all eleven legacy operations already have authoritative sources.

### Safe migration sequence

1. Preserve and fixture the current REST paths, query parameters, protobuf service/RPC/message/field identities, CLI command names/options and JSON output contracts.
2. Define the smallest transport-neutral Runtime application services for status/readiness, host product surfaces/profiles, SDK boundary metadata and command/workbench discovery. Share a service only where semantics and data ownership are genuinely shared.
3. Bind readiness to registered runtime contributors and a single explicit profile registry; keep product surfaces/profiles and commands host-provided/optional. Do not add synthetic defaults to make endpoints return success.
4. Make REST, gRPC and CLI adapters consume the same application services. Keep JSON/protobuf/terminal formatting at their respective adapter edges.
5. Add authorization, tenant isolation, not-found/unavailable behavior, failure-state and contract-fixture tests for each retained operation before removing any legacy dependency.
6. Only after source and binary inventory is known, decide whether to restore the historical artifact, publish a compatibility module, or migrate consumers to new contracts. Do not silently change the Maven coordinate or reuse AQLI's current inference SDK.

**Source references:** [PlatformResource](https://github.com/andalus-ai/andalus/blob/main/api/andalus-api-rest/src/main/java/tech/kayys/andalus/api/rest/PlatformResource.java), [CommandResource](https://github.com/andalus-ai/andalus/blob/main/api/andalus-api-rest/src/main/java/tech/kayys/andalus/api/rest/CommandResource.java), [AndalusGrpcService](https://github.com/andalus-ai/andalus/blob/main/api/andalus-api-grpc/src/main/java/tech/kayys/andalus/api/grpc/AndalusGrpcService.java), [AndalusPlatformCommands](https://github.com/andalus-ai/andalus/blob/main/cli/andalus-cli/src/main/java/tech/kayys/andalus/cli/AndalusPlatformCommands.java), [current Andalus SDK client](https://github.com/andalus-ai/andalus/blob/main/api/andalus-sdk/src/main/java/tech/kayys/andalus/sdk/client/AndalusClient.java), [gRPC contract](https://github.com/andalus-ai/andalus/blob/main/api/andalus-api-grpc/src/main/proto/andalus_api.proto).

**Validation:** source and contract inventory only. No package binary was available through the connected GitHub package API; no code was changed and no build/test was run.


### Follow-up: legacy readiness profile contract recovery (2026-12-18)

The pre-reorganization Wayang client snapshot at commit `6e13700e67f23636aef7745d436da0c9b509ba83` contains the historical profile implementation and its CLI golden outputs. This recovers the former contract shape, but it does not establish that the implementation is present in current Andalus or that its old component model maps to current Runtime health checks.

#### Recovered profile semantics

| Concern | Historical behavior | Migration implication |
|---|---|---|
| Profile identity | Profile descriptor has `profileId`, description, default/production role flags and a non-empty, unique list of readiness component IDs. | Preserve stable profile identity and reject empty/duplicate component bindings. |
| Built-in profiles | `default`, `production`, `minimal`, `contracts`, `catalogs`. Default and production select the same six checks; minimal selects storage and contract-integrity; contracts selects contract-integrity, command-coverage and standard-alignment; catalogs selects skill-catalog, provider-capability and standard-alignment. | These are historical product semantics, not current Runtime profile definitions. Do not publish them as current until each component is mapped to an authoritative current capability. |
| Profile sources | A source returns availability, source ID/type, redacted location/message and descriptors. Historical source implementations include built-in, file, database and object-storage sources, plus external-reader provider discovery. | Source abstraction can inform a future host-owned registry, but do not restore file/database/object-storage adapters without confirming deployment requirements, security and ownership. |
| Source selection | Registry selects a primary source only when it is available and validates; otherwise it selects the configured fallback. Resolution reports each source's selected/fallback/available/valid state and validation counts. | Preserve deterministic fallback and operator diagnostics if multi-source configuration is retained. An unavailable or invalid primary must not be silently represented as a healthy primary. |
| Validation policy | Strict policy requires exactly one default profile, exactly one production profile and full coverage of known readiness IDs. Relaxed policy disables those role/coverage requirements but still rejects unknown component IDs and duplicate profile IDs. Variants selectively disable role or coverage requirements. | Make policy explicit and test it; do not hide policy choices in transport code or infer production role from a profile name alone. |
| Validation findings | Report includes profile IDs, role assignments, known/covered/uncovered readiness IDs, policy summary and structured issues such as empty catalog, duplicate profile, unknown component, missing/multiple role and uncovered component. | Preserve structured validation results rather than flattening them into a boolean. |
| Aggregate report | `WayangReadinessReport` contains readiness ID, ready, exit code, issue count, probes, issues and attributes. Aggregation records component readiness IDs, failed IDs, component counts and component summaries. | The existing CLI golden JSON files are useful compatibility fixtures; they are not proof the old Java report classes or Runtime implementation still exist. |

The historical five policy identifiers are `strict`, `relaxed`, `strict-without-profile-roles`, `strict-without-full-coverage` and `relaxed-with-full-coverage`. Strict validation uses the canonical known readiness component list supplied to the policy. A profile descriptor validates that its component list is non-empty and contains no duplicate/blank IDs. Unknown profile IDs are rejected rather than mapped to a default profile.

#### Critical mismatch with current Runtime

The historical default component IDs are:

- `wayang.storage.readiness`
- `wayang.contract.integrity.readiness`
- `wayang.contract.coverage.readiness`
- `wayang.skill-catalog.readiness`
- `wayang.provider-capability.readiness`
- `wayang.standard-alignment.readiness`

The current Runtime inventory instead contains operational checks for agent registration, PostgreSQL execution checkpoint schema, feedback-evidence persistence and shadow-evaluation trust/isolation. Their identities, semantics and enablement rules do not match the historical six IDs. Current Andalus source retains CLI profile/readiness text formatters and golden contract fixtures, but the inspected current Runtime tree does not contain the historical profile descriptor/source/registry/validation/report implementation.

Therefore:

1. Do not map the six historical IDs onto the four current health checks by name, order or convenience.
2. Do not treat all MicroProfile Health checks as interchangeable with the former SDK assessors. The former checks included contract/catalog/standard alignment and storage capability semantics, not only process/dependency liveness.
3. Define a current, versioned readiness component identity catalogue from real Runtime and host capabilities before enabling profile validation.
4. Decide whether profiles are host deployment configuration or Runtime-owned configuration. Product-specific profiles should remain host-provided; Runtime should expose only neutral operational capability identities.
5. If no profile source is configured, report the registry as unavailable or use an explicitly documented built-in fallback. Never synthesize a default/production profile to make readiness pass.
6. Treat a profile lookup miss as not-found and an unavailable/invalid configured source as unavailable/invalid; do not silently substitute a different profile.
7. Keep profile validation health separate from execution readiness. An invalid registry can block profile-specific readiness while a raw health endpoint still truthfully reports individual operational checks.
8. Review the historical report's failure diagnostics before reuse: the old assessor wrapper included exception type/message in attributes. Current Runtime adapters must preserve redaction and avoid returning raw exception messages or infrastructure details.

#### Compatibility fixtures retained in current Andalus

The current CLI repository tree contains these golden files:

- `cli/andalus-cli/src/test/resources/contracts/status-readiness-json.golden`
- `cli/andalus-cli/src/test/resources/contracts/status-readiness-profile-json.golden`
- `cli/andalus-cli/src/test/resources/contracts/readiness-profiles-json.golden`
- `cli/andalus-cli/src/test/resources/contracts/readiness-profiles-check-json.golden`
- `cli/andalus-cli/src/test/resources/contracts/readiness-profiles-config-json.golden`
- `cli/andalus-cli/src/test/resources/contracts/readiness-profiles-inspect-json.golden`
- `cli/andalus-cli/src/test/resources/contracts/readiness-profiles-policies-json.golden`
- `cli/andalus-cli/src/test/resources/contracts/readiness-profiles-sources-json.golden`

These files should be treated as historical output fixtures until their test consumers and public compatibility status are confirmed. Do not update or delete them merely to match a new implementation. Add versioned fixtures if the contract intentionally evolves.

#### Recommended implementation sequence

1. Recover and fixture the historical REST/gRPC/CLI report shape and profile operations from the surviving CLI goldens and historical source snapshot.
2. Define the current Runtime readiness component IDs and capability enablement metadata, without importing legacy Wayang classes or making Framework depend on Runtime.
3. Define a host-owned profile source/configuration port and immutable descriptor/validation result only if a current consumer still requires configurable profiles.
4. Specify primary/fallback selection, validation policy, tenant visibility, authorization, secret redaction and not-found/unavailable behavior.
5. Implement one application service over MicroProfile Health plus the explicit component/profile policy; keep raw health, aggregate readiness and profile validation distinct.
6. Adapt REST, gRPC and CLI together and add parity tests against retained compatibility fixtures or explicitly versioned replacements.

**Historical source references:** [historical profile registry](https://github.com/n90d1n9/wayang/blob/6e13700e67f23636aef7745d436da0c9b509ba83/api/wayang-client/src/main/java/tech/kayys/wayang/readiness/WayangPlatformReadinessProfileRegistry.java), [profile validation](https://github.com/n90d1n9/wayang/blob/6e13700e67f23636aef7745d436da0c9b509ba83/api/wayang-client/src/main/java/tech/kayys/wayang/readiness/WayangPlatformReadinessProfileValidation.java), [profile source contract](https://github.com/n90d1n9/wayang/blob/6e13700e67f23636aef7745d436da0c9b509ba83/api/wayang-client/src/main/java/tech/kayys/wayang/readiness/WayangPlatformReadinessProfileSource.java), [aggregate report](https://github.com/n90d1n9/wayang/blob/6e13700e67f23636aef7745d436da0c9b509ba83/api/wayang-client/src/main/java/tech/kayys/wayang/readiness/WayangReadinessReports.java), [historical profile output fixture](https://github.com/n90d1n9/wayang/blob/6e13700e67f23636aef7745d436da0c9b509ba83/cli/wayang-cli/src/test/resources/contracts/status-readiness-profile-json.golden).

**Validation:** historical source and current repository tree/fixture inventory only. No production source or wire contract changed; no build or tests run.

### Follow-up: model-catalog provider and standalone gRPC composition (2026-12-18)

A second source pass resolves part of the gRPC model-catalog ownership question and exposes a separate composition-root defect.

#### Authoritative model-catalog owner

- Framework defines the portable `ModelCatalogReader` contract. It is intentionally read-only and exposes an immutable published `ModelCatalogSnapshot`; it does not represent provider installation, provider health, authorization, or invocation capability.
- Runtime Core provides `ModelCatalogManager`, an `@ApplicationScoped` implementation of that contract. It discovers `ModelDescriptorSource` beans through CDI `Instance<ModelDescriptorSource>`, publishes immutable snapshots atomically, retains last-known-good source batches on refresh failure, and exposes source refresh diagnostics.
- Runtime Core also provides `ModelCatalogCandidateFactory`, which projects catalog declarations into planner candidates without asserting that a provider is installed, healthy, authorized, or invocable.
- The existing REST model-catalog resource and gRPC SDK service are distinct projections of this metadata. Keep the catalog contract read-only and do not merge it with provider runtime inventory or readiness.

The implementation's lifecycle is important: `ModelCatalogManager` starts with generation zero and an empty snapshot. Its Javadoc says hosts explicitly trigger refresh after source dependencies are ready. No automatic refresh lifecycle was evidenced in the inspected manager. The host composition root must therefore own startup/refresh orchestration and decide how an empty, not-yet-refreshed, unavailable, or valid-but-empty catalog is represented. A zero-model response alone cannot distinguish these states.

#### Two different gRPC hosting models currently coexist

1. **Quarkus-managed API:** `AndalusGrpcService` is annotated `@GrpcService`. It is currently blocked by the unresolved legacy platform/command facade imports documented above.
2. **Manual standalone launcher:** `AndalusServe` builds a raw `io.grpc.Server` with `ServerBuilder`, outside Quarkus CDI. The current launcher explicitly creates a `ModelCatalogManager` with an empty source list and passes it to `new GrpcSdkService(modelCatalog)`. The earlier no-argument constructor mismatch is fixed in current source. The standalone catalog is deliberately empty until a standalone host supplies real `ModelDescriptorSource` implementations and refresh lifecycle; it must not be described as a populated provider inventory.

The runtime's `ModelCatalogManager` cannot simply be fetched from CDI in the manual launcher because that launcher does not start a Quarkus CDI container. Nor should the fix add a fake catalog, a static singleton, or an implicit empty reader that hides missing source configuration. The standalone launcher needs an explicit composition contract: either it is retired in favor of the Quarkus-managed host, or it receives a real `ModelCatalogReader` from a documented standalone bootstrap that owns source registration, initial refresh, shutdown and failure reporting. Preserve the gRPC RPC surface until that hosting decision is made.

The manual launcher also imports Jackson 2 packages (`com.fasterxml.jackson.databind`). This path must be included in the Quarkus 4/Jackson 3 compatibility audit rather than assuming the Quarkus-managed REST mapper and this standalone mapper share the same runtime.

#### Implementation gates now resolved / still open

- **Resolved:** Framework owns the portable model metadata reader/snapshot contract; Runtime Core owns its CDI lifecycle manager; gRPC is a read-only projection.
- **Resolved:** the standalone launcher now passes an explicit `ModelCatalogReader` to `GrpcSdkService`; the previous constructor mismatch is no longer present.
- **Open:** determine whether the standalone launcher's intentionally empty source list is an accepted no-catalog mode or whether this launcher must accept configured `ModelDescriptorSource` providers and own their initial/subsequent refresh lifecycle.
- **Open:** decide whether `AndalusServe` remains a supported independent host. If yes, document and test its source-registration, refresh, shutdown and failure behavior; if no, deprecate/remove it only through an explicit compatibility decision and tests.
- **Open:** migrate the legacy platform/command REST, gRPC and CLI consumers together; this catalog fix does not solve those facade imports.
- **Open:** validate Jackson 3 behavior for the manual launcher and all remaining Jackson 2 imports under Quarkus 4.

**Validation:** current source-tree and source-file inspection only. No production code, protobuf descriptor, REST route, or gRPC method was changed; no build or tests are claimed.


### CI revalidation (2026-12-19)

The post-merge CI evidence now confirms that the AQLI publication/bootstrap failure was removed by the workflow change in [PR #340](https://github.com/andalus-ai/andalus/pull/340): the `Publish AQLI SPI & SDK to Maven Local` job completed successfully in the PR run. This did not make the full build green. Both the PR validation run (`50429025967`) and the post-merge main CI run (`50429597992`) completed with failure in `Build and Test (all modules)` at Maven compilation of `andalus-api-grpc`.

The compiler output identifies unresolved imports in `AndalusGrpcService`: `tech.kayys.andalus.client`, `tech.kayys.andalus.command`, and `tech.kayys.andalus.workbench`, followed by unresolved symbols from those packages. This is the same legacy facade boundary already identified by the source audit; it is not a new Quarkus 4 API incompatibility. The gRPC module's POM does not declare the old AQLI facade dependency, and the current Runtime SDK's `tech.kayys.andalus.sdk.client.AndalusClient` is not a semantic replacement.

A direct reinspection of `andalus-ai/andalus-framework` confirms an additional reason not to add `andalus-command` as a quick dependency fix: the source module exists in the repository tree but is not listed in `framework/pom.xml`'s default module list; its POM declares parent version `1.0.0-SNAPSHOT` while the parent it references is `0.0.1`; and the module POM has no dependencies for the legacy client/workbench imports used by its sources. The Framework command API itself delegates to the legacy `AndalusAqliSdk`; it is not an independent host-owned command registry port. The source audit therefore still does not establish a currently buildable Framework artifact that can satisfy the Runtime imports.

**Next implementation gate:** locate and verify the historical facade artifact/source and current consumers, then define the smallest authoritative transport-neutral application services for status/readiness, product catalog/profile metadata, SDK-boundary metadata, and host command/workbench discovery. Migrate REST, gRPC, and CLI together, preserving existing paths, RPC identities, output semantics, tenant/authorization behavior, and failure states. Do not restore a dependency, activate the orphan Framework module, or create compatibility classes until their ownership and complete dependency closure are verified.

**Validation:** CI run/job status and compiler-log inspection plus Framework repository POM/source inspection. No production source changed in this documentation update; the full build remains failing at the unresolved gRPC facade imports.
### Follow-up: readiness identity and capability contract decision (2026-12-19)

The complete source inventory is now sufficient to define the contract boundary, but not to implement it safely inside Runtime Core. The current module graph confirms that Runtime Core and Memory Runtime are separate modules; Memory Runtime does not depend on Runtime Core. Runtime Core currently declares quarkus-smallrye-health, while Memory Runtime declares Quarkus Arc, Hibernate Reactive, Redis and other infrastructure dependencies but no direct quarkus-smallrye-health dependency in its own POM. Both modules use MicroProfile Health annotations/types in source. This is a reason to keep the policy contract outside either runtime module and to verify dependency closure during the later adapter implementation.

#### Decision

Stable readiness identity and capability policy belong in a framework-neutral Framework contract. Quarkus Runtime owns the adapter that discovers registered MicroProfile Health observations and maps them into that contract. The hosting application owns activation configuration and product-specific profiles. REST, gRPC and CLI consume a single application-level result; none of those adapters owns health policy.

#### Contract dimensions

| Dimension | Values | Meaning |
|---|---|---|
| Capability activation | ENABLED, DISABLED, UNKNOWN | Whether the deployment declares the capability active. This is not inferred from whether a CDI bean happens to exist. |
| Aggregation policy | REQUIRED, OPTIONAL, DISABLED, DIAGNOSTIC_ONLY | Whether a component blocks aggregate readiness, is reported without blocking, is deliberately excluded, or is diagnostic-only. |
| Observation | UP, DOWN, UNKNOWN, UNAVAILABLE, NOT_APPLICABLE | What the adapter can truthfully say about the active component. A missing observation for an enabled required component is unavailable, not UP. |
| Freshness | collection time plus explicit validity policy | A stale observation cannot remain UP forever. Staleness resolves to UNKNOWN/UNAVAILABLE according to configured policy. |

REQUIRED components block readiness when enabled and DOWN, UNKNOWN or UNAVAILABLE. OPTIONAL components remain visible but do not block. DISABLED components are excluded and represented as NOT_APPLICABLE, never as healthy. DIAGNOSTIC_ONLY observations never alter the readiness decision. An UNKNOWN activation state must not silently disable a component that policy says is required; the host must resolve it or receive an explicit unavailable result.

#### Identity and source mapping

- Use stable, namespaced IDs declared by neutral descriptors, such as andalus.execution.checkpoint-store. IDs are not derived from Java class names, CDI bean names or HealthCheckResponse names.
- Keep source response names as adapter mapping metadata. The feedback-evidence check currently uses feedback-admitted-ledger when UP and feedback-evidence-store when DOWN; both map to one stable component identity.
- A component may aggregate multiple observations. The Memory Runtime combined DB+Redis check overlaps its individual database and redis observations and must not count as a third independent component.
- A raw observation must not be assigned to multiple independent components or counted twice. Duplicate mapping is a configuration/contract validation error.
- Diagnostic fields such as lease renewal counters, observability queue saturation/drop counts and ANP backlog/dead-letter counts remain visible but do not become failure conditions unless a future explicit policy says so.

#### Ownership and dependency direction

1. Framework: immutable descriptors, stable IDs, activation/policy/observation values, freshness metadata and deterministic aggregate policy primitives. No CDI, Quarkus, MicroProfile Health, REST, gRPC or persistence dependencies.
2. Runtime: MicroProfile Health discovery/execution, exact source-name mapping, CDI/Quarkus lifecycle, redaction and host configuration binding. No duplicate probe implementation and no manual registry synchronized with CDI beans.
3. Host/application: capability activation, required-vs-optional decisions and product-specific profile definitions.
4. REST/gRPC/CLI: transport and presentation only; preserve existing contracts until parity fixtures pass.

#### Security and tenancy

Operational health is global deployment state by default, not tenant readiness. Tenant-specific readiness requires an explicit authenticated tenant context and authorization policy; never expose global infrastructure details through tenant-scoped endpoints. Health data must use bounded reason codes and safe metadata, not exception messages, SQL, connection strings, endpoint addresses, credentials or stack traces.

#### Implementation gates

- Inspect andalus-framework for an existing neutral health/readiness contract. If absent, add and test it in Framework before Runtime implementation; do not introduce a Runtime-only public DTO.
- Verify the intended MicroProfile Health API dependency closure for Memory Runtime and all supported standalone/Quarkus hosts. Do not rely on accidental transitive dependencies.
- Map every current source check once and document which observations are aggregate/diagnostic. Explicitly model registration readiness, optional feedback/shadow capabilities, PostgreSQL checkpoint backend activation, and optional observability.
- Add tests for required/optional/disabled/diagnostic behavior; missing and ambiguous observations; duplicate source mapping; status-dependent response names; overlapping memory probes; stale observations; redaction; and transport parity.
- Only then implement the aggregate service and adapt REST, gRPC and CLI. Do not alter raw MicroProfile Health endpoint behavior as part of the first adapter increment.

**Validation:** inspected current Runtime Core and Memory Runtime POMs plus all listed source checks. Documentation-only; no source, dependency or transport changes. No build or tests run.


### Follow-up: Framework health abstraction audit (2026-12-19)

A repository-wide Framework tree and code search found an existing, but incomplete, health abstraction in `andalus-observability`:

- `tech.kayys.andalus.health.HealthCheck` exposes `name()`, `check()` and a boolean `isEnabled()` defaulting to true.
- `HealthRegistry` exposes register/unregister, single/all checks, timeout aggregation and `isHealthy()`/`isReady()` operations.
- `HealthResult` contains `HealthStatus`, a free-form message, details map and epoch-millisecond timestamp. `HealthStatus` is limited to HEALTHY, DEGRADED, UNHEALTHY and UNKNOWN.
- `ReadinessCheck` and `LivenessCheck` are marker interfaces over HealthCheck.
- Built-in connection, disk-space, memory and extension checks implement HealthCheck. Their check names are simple strings; ConnectionHealthCheck derives its name from a URL.
- The inspected Framework tree contains no HealthRegistry implementation. GitHub code search found no implementation or consumer references beyond the interface itself. This means the registry contract is not evidenced as an active runtime service.
- The `andalus-observability` POM directly declares `quarkus-arc` and other runtime-oriented dependencies. Although the health package itself has no Quarkus or MicroProfile types, the module cannot yet be assumed to be a clean, dependency-neutral API artifact.
- Separate execution-health models (`execution.control.HealthSnapshot` / `HealthStatus`, `ExecutionHealth`) are scoped to execution supervision and are not a substitute for service/platform readiness.
- A2UI HTTP readiness projections are client-side decoders/projections, not a shared readiness authority.

#### Consequence

The earlier ADR decision remains: stable identities and capability policy are Framework-owned, and Quarkus health discovery remains Runtime-owned. But the implementation must **reuse and evolve the existing `andalus-observability` health package**, not create another registry or a duplicate health abstraction. First audit all consumers and compatibility obligations of the existing types. Then determine whether `andalus-observability` can be made dependency-neutral by moving Quarkus-specific implementation dependencies out, or whether its public health contract should be extracted into an existing neutral API module. Do not choose a new module solely for naming cleanliness; use the smallest acyclic module boundary supported by actual consumers.

The existing API needs additive concepts for stable component identity, capability activation, aggregation policy, explicit unavailable/not-applicable outcomes and observation freshness. Keep the existing HealthCheck/HealthResult surface source-compatible where practical; do not repurpose its name() or isEnabled() methods as the new identity/policy model. Do not put MicroProfile Health or Quarkus types in Framework public signatures. No active HealthRegistry implementation was found, so wiring it to CDI or MicroProfile Health is a separate Runtime adapter task, not an assumption.

**Source references:** [HealthCheck](https://github.com/andalus-ai/andalus-framework/blob/main/framework/andalus-observability/src/main/java/tech/kayys/andalus/health/HealthCheck.java), [HealthRegistry](https://github.com/andalus-ai/andalus-framework/blob/main/framework/andalus-observability/src/main/java/tech/kayys/andalus/health/HealthRegistry.java), [HealthResult](https://github.com/andalus-ai/andalus-framework/blob/main/framework/andalus-observability/src/main/java/tech/kayys/andalus/health/HealthResult.java), [HealthStatus](https://github.com/andalus-ai/andalus-framework/blob/main/framework/andalus-observability/src/main/java/tech/kayys/andalus/health/HealthStatus.java), [andalus-observability POM](https://github.com/andalus-ai/andalus-framework/blob/main/framework/andalus-observability/pom.xml).

**Validation:** Framework recursive tree, full source inspection of the health package, POM inspection and repository-scoped code searches. No Framework or Runtime source changed; no build or tests run.


### Follow-up: historical platform and command facade recovery (2026-12-19)

The pre-reorganization source snapshot in `n90d1n9/wayang` at commit
`6e13700e67f23636aef7745d436da0c9b509ba83` contains the original
`api/wayang-client` implementation. This recovers the facade's responsibilities
and data shapes, but it does not make the historical module a suitable dependency
for current Andalus. Its POM is tied to the old Wayang parent and old Gollek
artifacts, and the implementation mixes transport-neutral contracts with local
SDK composition and product-specific defaults.

#### Recovered ownership and behavior

| Historical type | What its implementation actually did | Migration decision |
|---|---|---|
| `WayangPlatformApi` | Delegated status, readiness, product surfaces/policies/profiles, SDK boundaries and readiness-profile operations to `WayangGollekSdk`; built shared ordered JSON envelopes using `WayangPlatformEnvelopes`. | Preserve envelope semantics where externally consumed, but move orchestration to current application services. Keep product surfaces/profiles host-owned. |
| `WayangPlatformStatus` | Product-branded status record with component states for Gollek, Gamelan, Agent Core, RAG and MCP, active skill count and notes. | Do not reintroduce this component model as neutral Runtime status. It is a Wayang product projection, not a portable platform-health contract. |
| `WayangPlatformEnvelopes` | Centralized stable JSON keys and ordered projections for status, readiness, product catalog, profiles and SDK boundaries. | Treat historical JSON fixtures as compatibility evidence. Verify current REST and CLI goldens before reuse; keep transport wire types separate. |
| `WayangCommandApi` | Delegated `workbench(query)` and `discover(query)` to the configured `WayangGollekSdk`; built discovery/index/workbench envelopes. | It was a facade, not a command registry or provider SPI. Do not recreate it as a CDI service without a real registry owner. |
| `WayangCommandDiscoveryService` | Filtered a supplied `WayangWorkbenchModel` / command list using `WorkbenchCommandIndex`. | The filter/index utility is reusable in principle, but does not own command registration, tenant scope, authorization or persistence. |
| `WorkbenchCommandQuery` | Filtered by surface, profile, category, command ID and contract JSON Schema ID. Profile-to-surface resolution consulted the static product catalog and rejected mismatches. | Preserve validation only where current hosts support these fields. Resolve surface/profile metadata through a host-scoped catalog, not a global product assumption. |
| `WorkbenchCommand` / `WorkbenchCommandDiscovery` | Immutable command metadata, local-only flag, contract metadata, matched commands, total count and category/contract facets. | Historical value shapes are not evidence of a live current command inventory. Define identity/version/tenant/authorization semantics before publishing a new SPI. |
| `WayangWorkbenchModel` | Combined status, product surfaces, palette, commands and next actions. | Do not copy its fallback behavior: it synthesizes command records from palette strings and supplies an unknown status when no provider is configured. Current APIs must distinguish missing provider from a valid empty result. |
| `WorkbenchCatalog` | Exposed static shared/local command lists and filtering helpers. | Do not treat a static global catalog as a multi-tenant host registry; it has no demonstrated authorization or tenant boundary. |
| `WayangGollekSdk` | Composition facade supplying product defaults, readiness assessment/profile registry, SDK-boundary metadata, command discovery and workbench projection alongside agent/inference SDK operations. | This was the semantic composition point behind the old facade. Its mixed responsibilities are not a reason to recreate one large Andalus SDK facade. |

Historical files inspected include `WayangPlatformApi`,
`WayangPlatformContract`, `WayangPlatformEnvelopes`,
`WayangPlatformStatus`, `WayangCommandApi`,
`WayangCommandDiscoveryService`, `WorkbenchCommandQuery`,
`WorkbenchCommand`, `WorkbenchCommandDiscovery`,
`WorkbenchCommandIndex`, `WorkbenchCommandEnvelopes`,
`WayangWorkbenchModel`, `WayangGollekSdk`,
`WayangPlatformReadiness`, `WayangProductCatalog` and
`WorkbenchCatalog`.

#### What this proves—and what it does not

1. Old REST/gRPC/CLI behavior was not intended to be independently reimplemented in each adapter. The SDK facade centralized semantic delegation and envelope construction.
2. Command discovery was a projection over a supplied workbench model. The discovery service itself did not discover providers or register commands.
3. Product surface/profile metadata was hard-coded in the old Wayang SDK catalog. It must not become Andalus core defaults merely because the historical facade exposed it.
4. Readiness was computed from a specific Wayang component/profile model. Those component IDs and defaults are not interchangeable with current Andalus Runtime health checks.
5. The historical SDK included local composition and fallback behavior. In particular, the workbench model could synthesize command records from palette strings and an unknown status when dependencies were missing. Those fallbacks are unsuitable as proof of registry readiness or authoritative command identity.
6. This snapshot proves source lineage and historical semantics. It does not prove that the old artifact was published, that current consumers depend on its binary compatibility, or that its contracts remain public/stable.

#### Revised implementation sequence

1. Freeze compatibility evidence: capture current REST response fixtures, protobuf descriptor/RPC inventory and CLI golden outputs. Label Wayang-only fixtures as historical.
2. Separate owners before adding ports:
   - Runtime operational status/readiness: aggregate only actual current Runtime contributors and expose unavailable/not-initialized states explicitly.
   - Product surfaces/profiles: consuming product or host integration owns the registry; no Wayang defaults in neutral Andalus core.
   - SDK boundary metadata: one versioned metadata source, not independent handwritten REST/gRPC maps.
   - Commands/workbench: host-owned registry/provider SPI with stable command identity/version, tenant scope and authorization. Framework may supply pure immutable query/index utilities after its module is made buildable and decoupled.
3. Define application services in the owning Runtime/host layer. Do not make Framework depend on Runtime Core and do not put REST/gRPC types in those services.
4. Adapt REST, gRPC and CLI together. Preserve route names, protobuf service/RPC/message/field identity, JSON envelope keys, CLI command names and established error semantics. Keep format conversion at adapter edges.
5. Add parity and negative-state tests for empty versus missing registry, unknown surface/profile/category/command, cross-surface mismatch, tenant isolation, authorization denial, source failure, and equivalent REST/gRPC results.
6. Only then decide artifact compatibility. If an external consumer requires the old facade, publish a deliberately scoped compatibility module backed by new application services. Do not restore the old Wayang SDK or its transitive Gollek runtime closure.

**Validation:** historical source inspection at the pinned pre-reorganization commit and current Andalus source/documentation review. This is a documentation/contract-recovery change; it does not claim current production implementation or CI success.


## CI-confirmed migration blocker (2026-12-19)

The Andalus CI run for merged PR #355 completed its retry after all external dependency bootstrap steps succeeded. The repository-wide Maven build then failed during compilation of `andalus-api-grpc`. This confirms that the earlier failure was not limited to a transient Maven Wrapper download.

### Confirmed compiler failures

- `AndalusGrpcService` imports `tech.kayys.andalus.client.Andalus`, `AndalusClient`, `AndalusAqliSdk`, `AndalusPlatformApi`, plus `tech.kayys.andalus.command.AndalusCommandApi` and `tech.kayys.andalus.workbench.WorkbenchCommandQuery`. The compiler reports those packages/types as unavailable in the current reactor.
- The gRPC module POM does not declare `andalus-aqli-sdk`. REST still declares that historical coordinate, but this is not evidence that the artifact contains the legacy platform/command/workbench API or that it is the correct long-term owner.
- `AndalusServe` constructs `new GrpcSdkService()` in both normal-port and ephemeral-port server branches. The current `GrpcSdkService` constructor requires `ModelCatalogReader`; both call sites fail compilation. The Runtime Core `ModelCatalogManager` implements `ModelCatalogReader`, but the standalone server currently constructs services outside CDI and has no explicit composition argument for that reader.
- The failing module is compiled before any claim can be made about the full reactor test suite. The Memory health tests are not identified as the cause by this compiler output.

### Dependency/bootstrap versus source failure

On retry attempt 2, the following workflow stages completed successfully before the all-modules build:

- Framework schema-contract Maven bootstrap.
- AQLI SPI/SDK publication to Maven Local.
- Gamelan SPI/executor SDK publication to Maven Local.
- Framework provider dependency publication.
- Runtime Core Framework dependency closure installation.
- Shadow worker protocol, codec, engine and process-transport verification.

The failure is therefore a source/API integration issue at the gRPC adapter boundary, not a failure to fetch those declared bootstrap dependencies. The workflow run is [CI run 50450770092](https://github.com/andalus-ai/andalus/actions/runs/50450770092), attempt 2.

### Required repair sequence

1. Keep the existing protobuf service, RPC, message and field identities unchanged.
2. Resolve the legacy platform/command contract owners and define the minimum transport-neutral application ports in their owning layer. Do not add the historical AQLI SDK dependency merely to make the old imports resolve.
3. Make REST, gRPC and CLI consume those same application services where their semantics match; keep product catalog, readiness profiles, SDK-boundary metadata and command registry as distinct data owners.
4. Fix standalone server composition explicitly: provide a real `ModelCatalogReader` to `GrpcSdkService` through a documented composition root, or move service construction to a CDI-managed host. Do not add a no-argument constructor that fabricates an empty catalog.
5. Add compile and contract tests for both Quarkus-managed and standalone gRPC composition, plus REST/gRPC parity tests for the retained platform operations.
6. Re-run the complete Maven reactor and record module/test outcomes. A targeted gRPC compile alone is not acceptance.

**Validation:** CI log inspection for run 50450770092, attempt 2, and source inspection of the gRPC/REST POMs, `AndalusGrpcService`, `AndalusServe`, `GrpcSdkService` and `ModelCatalogManager`. This section records the blocker and migration gate; it does not claim a code fix or a green build.
