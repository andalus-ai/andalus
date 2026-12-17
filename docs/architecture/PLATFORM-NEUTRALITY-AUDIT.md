# Platform Neutrality and Extension Governance Audit

**Status:** Source-level audit and remediation plan  
**Scope:** Andalus Framework/Runtime repository, with emphasis on runtime product neutrality and optional integrations  
**Evidence basis:** Current default-branch source, Maven POMs, repository guidance, and CI/publish workflow definitions inspected for this milestone. No full build, tests, or workflow run was executed.

## 1. Executive decision

Andalus must remain a reusable agentic platform for independently built applications—not a runtime owned by Numou, AQLI, Gamelan, or any one product family.

The correct boundary is:

- **Andalus Framework:** reusable, transport- and infrastructure-neutral contracts and algorithms.
- **Andalus Runtime:** concrete runtime implementations, lifecycle, hosting, security enforcement, observability, and optional infrastructure adapters.
- **External integrations:** inference engines, workflow engines, databases, vector stores, brokers, identity providers, tools, and application products. They integrate through stable public contracts.
- **Applications/products:** own business semantics, product catalogs, vertical workflows, customer-facing experience, and domain authorization. They compose Andalus; they do not define the neutral runtime's core model.

AQLI and Gamelan can remain first-class supported integrations, but must be optional adapters. The default runtime must not require either merely to expose generic inference or workflow capabilities.

## 2. Findings from the current source

### 2.1 gRPC SDK discovery is coupled to one developer workspace and one inference engine

Inspected: `api/andalus-api-grpc/src/main/java/tech/kayys/andalus/api/grpc/GrpcSdkService.java`.

Observed:
- Provider discovery scans a developer-workspace path under `user.home/Workspace/.../andalus-platform`.
- It also scans source-tree `plugin.json` files rather than a runtime registry or published provider descriptor API.
- It unconditionally adds an `aqli` provider if one is not discovered.
- Model discovery starts the external `aqli list --format json` process directly.
- The service also constructs a `ProjectStore`, mixing project/session persistence concerns with provider/model catalog endpoints.

Impact:
- The service does not behave as a neutral runtime API in a clean container, remote deployment, or host application without that developer workspace and AQLI CLI.
- Provider/model catalog semantics are tied to a particular backend and local process.
- Filesystem scanning and process execution are hidden side effects of a discovery API.

Direction:
- Replace source-tree scanning with the canonical runtime provider/model catalog services and explicit descriptor-source SPIs.
- Keep AQLI model inventory behind an optional AQLI adapter.
- Keep generic provider discovery independent of model invocation and local CLI availability.
- Separate project/session persistence from provider/model discovery.
- Treat no configured provider as a valid deployment state; report an empty/unknown catalog distinctly from a failed source refresh.

Do not mechanically rewrite this service until the gRPC contract and catalog owners are traced and covered by tests.

### 2.2 The public Java SDK has a direct AQLI dependency

Inspected: `api/andalus-sdk/pom.xml`.

Observed:
- The general `andalus-sdk` artifact directly declares `tech.kayys.andalus:andalus-aqli-sdk`.
- Its description includes general agent/provider/project/session/execution APIs, while the AQLI dependency makes the nominally general SDK backend-specific.

Impact:
- Consumers may inherit backend-specific transitive dependencies and version constraints simply to use generic Andalus APIs.
- A minimal host cannot depend on the SDK without accepting an optional engine's dependency graph.

Direction:
- Keep the base SDK dependent only on framework contracts and generic runtime/client abstractions.
- Move AQLI-specific factories, clients, and convenience methods into an optional SDK adapter artifact.
- Preserve source/binary compatibility with deprecation and migration notes if the existing public API exposes AQLI types.
- Verify dependency trees and compile external consumer fixtures before removing or relocating the dependency.

### 2.3 CI and publishing depend on mutable external repository heads

Inspected: `.github/workflows/ci.yml` and `.github/workflows/publish.yml`.

Observed:
- Workflows check out Framework, AQLI, Aljabr, Gamelan, and Suling repositories using `ref: main`.
- They bootstrap multiple external Maven/Gradle artifacts into the local Maven repository before building Andalus.
- CI and publishing use different Gradle versions for the AQLI bootstrap in the inspected workflow definitions.
- The build therefore depends on the state and availability of several live repositories, not solely on a declared, immutable compatibility set.

Impact:
- A rerun can resolve different upstream code without any Andalus source change.
- A breaking upstream main-branch change can break Andalus CI or publishing unexpectedly.
- Publishing can be less reproducible than the release tag implies.

Direction:
- Define a tested dependency train containing immutable tags or commit SHAs for every external source bootstrap.
- Use the same dependency manifest and toolchain versions in CI, release, publish, and Javadoc workflows.
- Prefer published immutable artifacts for normal builds; reserve source bootstrapping for explicit integration/compatibility jobs.
- Produce a dependency provenance report (repository, commit/tag, artifact coordinates, version, checksum) as a CI artifact.
- Add scheduled upstream compatibility jobs separately from pull-request/release gates.

### 2.4 Maven parent/version alignment needs a repository-wide check

Inspected: root `pom.xml`, `api/andalus-api-grpc/pom.xml`, `api/andalus-sdk/pom.xml`, `runtime/andalus-runtime-provider/pom.xml`, `runtime/andalus-runtime/pom.xml`, and `runtime/andalus-agent-runner/pom.xml`.

Observed:
- The root parent declares `0.0.1`.
- Some child POMs declare the root parent as `0.0.1`, while inspected runtime POMs declare `1.0.0-SNAPSHOT` with the same relative path.
- This source-level inconsistency makes reactor inheritance and published-coordinate expectations difficult to reason about.

Direction:
- Establish one authoritative project version policy (including CI-friendly `revision` if desired).
- Ensure every reactor child references the same parent version and uses `${project.version}` for internal artifacts.
- Separate external dependency versions from Andalus release version properties.
- Add a CI check that rejects unexpected parent-version drift and mismatched internal artifact versions.
- Do not mass-change versions until the current Framework/Runtime release train and package consumers are mapped.

### 2.5 Product-shell and product-catalog language appears in the runtime README

Inspected: root `README.md`, including sections describing product surfaces, product profiles, product catalog commands, and product-shell SDK binding.

Impact:
- Some of these abstractions may be generic application metadata, but their current presentation makes the neutral runtime look like it owns product-specific catalog and shell concerns.
- It is unclear whether the functionality belongs to Andalus core, an optional application-platform module, or an external product shell.

Direction:
- Trace the implementation and consumers before moving anything.
- Keep generic capability/profile metadata only when it is independently useful across unrelated host applications and has a stable neutral schema.
- Move product-specific catalog, surface, navigation, or shell policy into a separate optional application-integration module or consuming product.
- Do not delete useful reusable metadata solely because its current name contains "product"; decide from ownership and consumers.

### 2.6 REST streaming currently has completion semantics, not token/event streaming

Inspected: `api/andalus-api-rest/src/main/java/tech/kayys/andalus/api/rest/AgentResource.java`.

Observed:
- The `/stream` endpoint comment explicitly says the current execution contract exposes completion-stage results and emits the completed runtime response as an SSE message.
- True token streaming requires a separate runtime event API.

Impact:
- The endpoint name and SSE media type can lead clients to assume incremental token/event delivery.
- Clients cannot rely on resumable execution events from this endpoint.

Direction:
- Either rename/document the existing endpoint as completion-over-SSE for compatibility, or implement a real event-stream contract backed by durable execution events.
- Define event IDs/cursors, reconnect behavior, terminal events, backpressure, cancellation, and retention.
- Keep the execution event contract transport-neutral in Framework; REST/gRPC adapters serialize it.

### 2.7 Anonymous execution must be an explicit hosting policy

Inspected: `AgentResource.trustedCall` and `AgentExecutionService`.

Observed:
- REST caller context is derived from Quarkus `SecurityIdentity`; authenticated requests require a trusted tenant claim.
- The request mapper strips identity/tenant/role/permission fields supplied through generic request context.
- The REST adapter can construct an anonymous caller when the request is unauthenticated.
- Runtime execution service retains convenience overloads that create an anonymous caller.

Assessment:
- Deriving authenticated identity from the host security context is the correct direction.
- The source inspection does not establish whether anonymous agent execution is globally disabled or enabled by deployment security configuration.

Direction:
- Make anonymous invocation an explicit, opt-in deployment policy with a narrow set of permitted agents/tools.
- Default production profiles to authenticated invocation and fail closed for tenant-scoped data/tools.
- Preserve anonymous mode for local development, public demos, and intentionally public agents.
- Add integration tests proving each deployment profile's behavior and ensuring anonymous context cannot access tenant data or privileged tools.

## 3. Neutral platform architecture rules

These rules apply across Framework and Runtime:

1. No application/product repository may be a mandatory dependency of Framework or the default Runtime distribution.
2. No inference backend, workflow engine, vector database, broker, identity provider, or storage implementation may be mandatory unless it is explicitly part of the minimal platform contract.
3. Backend integrations must be optional modules with explicit dependency and capability declarations.
4. Core discovery must use registered providers/descriptors, not developer-workspace paths, source-tree scanning, shell commands, or provider-specific assumptions.
5. A generic API must not manufacture a default provider/model/backend that is not actually installed and healthy.
6. Empty, unavailable, stale, and failed discovery states must remain distinguishable.
7. Product catalogs, tenant business rules, domain workflows, and customer-facing shell behavior belong to consuming applications unless proven generic by multiple independent consumers.
8. Framework owns transport-neutral contracts; Runtime owns Quarkus/CDI, transport, persistence, process, and infrastructure adapters.
9. Optional modules must be removable without unresolved CDI beans, classpath linkage failures, or startup-time network/process side effects.
10. Security defaults must be explicit. Anonymous/local-development shortcuts must not silently become production defaults.
11. CI and release builds must be reproducible from immutable dependency inputs.
12. Public APIs, persisted execution/checkpoint formats, and event schemas require compatibility policy and migration tests.

## 4. Prioritized remediation roadmap

### N0 — Neutrality and reproducibility guardrails
- Add neutral-platform rules to contributor guidance.
- Inventory product-specific code paths, hard-coded local paths, process invocations, and default backend assumptions.
- Establish a pinned external dependency manifest and align all workflows.
- Add a parent/artifact version consistency check.

### N1 — Remove accidental backend coupling
- Extract AQLI-specific SDK APIs from the base SDK into an optional adapter artifact.
- Refactor gRPC provider/model discovery to use the generic runtime catalog and optional descriptor sources.
- Keep AQLI model inventory in the AQLI adapter.
- Ensure a deployment with no AQLI/Gamelan modules can still start the generic runtime and expose its supported APIs.

### N2 — Clarify public execution/event semantics
- Define a transport-neutral execution event contract.
- Distinguish completion responses from incremental streams.
- Add resumable event cursors and cancellation semantics.
- Test tenant-aware status/event access.

### N3 — Optionality and compatibility verification
- Add minimal-host profile tests with no optional backend modules.
- Add one test profile per optional backend.
- Add clean external consumer builds for Framework, base SDK, gRPC contracts, and runtime adapters.
- Publish a compatibility matrix tied to immutable release artifacts.

### N4 — Product integration boundaries
- Trace product-catalog/profile/surface functionality and its consumers.
- Retain generic metadata only where it has multiple independent consumers.
- Move product-shell concerns to optional modules or consuming applications without breaking existing SDK clients.

## 5. Proposed validation matrix

| Profile | Required components | Must not require |
|---|---|---|
| Minimal embedded runtime | Framework contracts, runtime core, in-memory/test adapters | AQLI, Gamelan, MCP, database, broker |
| Remote inference | Generic provider SPI + selected provider adapter | AQLI CLI unless AQLI adapter selected |
| AQLI inference | AQLI adapter and compatible AQLI artifacts | AQLI types in base SDK |
| Workflow-enabled | Workflow SPI + selected backend adapter | Gamelan engine core in generic modules |
| MCP interoperability | MCP adapter + configured auth | MCP for internal native calls |
| REST/gRPC host | Selected API adapter + runtime use cases | Project-store/provider discovery coupling |
| Product integration | Optional application/product adapter | Product catalog/shell classes in core |

## 6. Non-goals

- Do not remove AQLI or Gamelan; they are valuable optional integrations.
- Do not split every module into a new artifact without a dependency/lifecycle/release boundary.
- Do not replace Quarkus or the current Java baseline as part of this audit.
- Do not make Community less capable to reserve generic reliability features for commercial editions.
- Do not move Numou business capabilities into Andalus.
- Do not implement a second provider registry, workflow engine, event journal, or plugin loader.

## 7. Verification and limitations

This is a source/POM/workflow-definition audit. It does not prove that every observed path is exercised in a deployed profile. No Maven build, dependency-tree resolution, test suite, GitHub Actions workflow, package publication, or external consumer build was run.

Before code changes, trace the exact callers and tests for each finding, especially the gRPC SDK catalog, base SDK AQLI types, product-shell APIs, and anonymous execution configuration.
