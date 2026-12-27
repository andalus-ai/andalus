# API Compatibility and Dependency Governance

Status: consumer-side policy baseline; coordinated with `andalus-framework`.
Scope: all Runtime modules, published artifacts, APIs, and integrations.

## 1. Ownership and dependency direction

- `andalus-framework` owns portable public contracts and SPIs.
- `andalus` owns deployment wiring, concrete adapters, persistence, transport endpoints, operational services, and product-neutral runtime behavior.
- Runtime modules must consume Framework artifacts through declared public APIs. Do not copy Framework classes or depend on Framework implementation internals.
- Framework must not depend on Runtime. Runtime-to-Framework is the only permitted repository dependency direction.
- Product repositories (Cifr, Farabi, Dalang, Kabayan) integrate through stable Framework contracts or documented Runtime APIs; they must not require Runtime internals.

## 2. Runtime public surface

Classify each artifact/package as:
- Public API (intended for external callers).
- SPI/adapter extension point.
- Transport contract (REST/gRPC/CLI/wire DTO).
- Internal implementation (not supported for external use).

Do not expose persistence entities, Quarkus/CDI types, vendor SDK classes, or internal backend objects as neutral public contracts. REST/gRPC schemas and persisted execution/checkpoint formats require independent compatibility review.

## 3. Compatibility rules

- Prefer additive API and schema evolution.
- Treat method signatures, constructors, configuration keys, REST/gRPC fields, event payloads, checkpoint formats, lifecycle semantics, and error contracts as compatibility-sensitive.
- Do not silently change cancellation, retry, timeout, idempotency, authorization, tenant propagation, or model pin/fallback semantics.
- For breaking changes, provide deprecation where feasible, migration guidance, affected artifact list, and a coordinated Framework/Runtime release plan.
- Do not infer that a 0.y.z version guarantees compatibility. State compatibility impact explicitly in release notes.
- Never update a Framework dependency to a mutable SNAPSHOT for a release build.

## 4. Framework compatibility

Maintain an explicit tested compatibility matrix between Runtime and Framework versions. The Runtime CI must compile and run contract/conformance tests against the intended Framework release, not merely rely on a locally installed artifact.

When Framework public contracts change:
1. Identify Runtime consumers and implementations.
2. Update adapters and tests in the same coordinated change or provide a temporary compatibility adapter.
3. Run affected module tests and the Runtime reactor verification.
4. Record the minimum compatible Framework version and migration notes.

Do not add Runtime-local duplicate contracts to work around a Framework API gap without first proposing the canonical Framework change.

## 5. Dependency governance

- Centralize versions in parent dependencyManagement or imported BOMs.
- Pin Maven plugin versions; avoid dynamic versions and version ranges for release dependencies.
- Keep dependencies scoped to the narrowest module that needs them.
- Keep transport, persistence, Quarkus/CDI, broker, provider SDK, and vendor dependencies out of neutral API modules.
- Prefer Framework API/SPI artifacts over Framework implementation artifacts.
- Keep optional integrations optional; do not make AQLI, Aljabr, Gamelan, MCP, a database, or a broker mandatory unless the Runtime module explicitly represents that adapter.
- Avoid dependency cycles and duplicate classes across modules.
- Review transitive dependency changes, licenses, vulnerabilities, and runtime footprint when introducing or upgrading dependencies.

## 5.1 Framework dependency bootstrap in Runtime CI

The Runtime root reactor consumes Framework modules that are built in a separate repository. CI, publishing, and aggregate Javadoc workflows must install the full direct Framework dependency closure before invoking the Runtime reactor. The gRPC transport module currently consumes `andalus-project`, `andalus-orchestration`, and `andalus-hitl` in addition to the shared runtime/agent contracts; keep those modules in all three bootstrap lists.

The old `tech.kayys.andalus:andalus-aqli-sdk` coordinate is not an AQLI-published artifact and is not referenced by gRPC source, so the gRPC module must not depend on it. A few legacy API/CLI modules still declare it and require a separate migration to canonical `tech.kayys.aqli` SDK artifacts; retain the parent version property until those consumers are migrated. New AQLI SPI/SDK integrations must use the canonical `tech.kayys.aqli` coordinates bootstrapped from the AQLI Gradle composite build.

## 6. Maven enforcement rollout

- Preserve and expand targeted Maven Enforcer rules for prohibited dependencies where the owning module category is known.
- Use dependency convergence and upper-bound checks in report-only mode during M0; make them blocking after intentional BOM mediation and existing conflicts are classified.
- Use dependency analysis to find unused/undeclared dependencies, reviewing reflection, service loading, CDI and generated-code cases before removal.
- Maintain narrow, documented exceptions with owner, reason, and expiry.
- Never disable an existing enforcement rule to accommodate an unrelated dependency conflict without an approved exception.

## 7. Compatibility and contract tests

- Run Runtime adapter conformance tests against Framework SPIs.
- Test REST/gRPC compatibility and schema evolution independently of Java binary compatibility.
- Test persisted checkpoint/state migration across supported Runtime releases.
- Verify tenant/security/execution context propagation through asynchronous and remote boundaries.
- Test cancellation, retries, idempotency, duplicate delivery, and partial failures.
- Keep contract tests infrastructure-independent; isolate integration tests requiring databases, brokers, or model providers.

## 8. Release checklist

- [ ] Runtime public surface and transport/schema changes classified.
- [ ] Framework version is immutable and within the supported matrix.
- [ ] Framework SPI conformance tests pass.
- [ ] API/schema/checkpoint compatibility reviewed.
- [ ] Dependency convergence and upper-bound reports reviewed.
- [ ] No prohibited dependency direction or accidental vendor leakage.
- [ ] Dependency/license/security changes reviewed.
- [ ] Migration notes and compatibility matrix updated.
- [ ] Tests actually run and environmental exclusions recorded.

## 9. M0 evidence required

M0 should establish:
- Runtime module/artifact classification and external package inventory;
- Framework artifacts consumed by each Runtime module;
- direct/transitive dependency graph and duplicate-class report;
- version skew, convergence, and upper-bound findings;
- REST/gRPC/configuration/checkpoint compatibility surfaces;
- supported Framework/Runtime release matrix.

This policy deliberately does not add speculative global Maven bans or claim compatibility checks are already active. Enforcement must be based on the verified M0 baseline.


## Implementation status — report-only CI baseline

The CI workflow now attempts to capture:
- the verbose Maven reactor dependency tree;
- the root effective POM;
- logs describing report-generation failures.

The reports are uploaded as a short-lived CI artifact (`runtime-dependency-governance-baseline`, 14-day retention). Collection is deliberately best-effort and does not fail the build. This provides concrete dependency evidence while M0 inventories module ownership and intentional dependency mediation.

This is not yet an API compatibility gate, a complete SBOM, or proof that every module resolved successfully. Review the artifact logs and compare the captured graph with the M0 module inventory before promoting any check to blocking status.

The repository already has a targeted Maven Enforcer rule against `tech.kayys.gamelan:gamelan-engine-core`. Preserve that existing guard. Broader convergence, upper-bound, and banned-dependency rules should be introduced only after their module-specific scope and current exceptions are verified.


## Provisional API surface inventory and automated consistency check

A first-pass inventory is maintained in `docs/governance/api-surface-inventory.json`. It identifies the REST API, gRPC API, and SDK as externally visible candidate surfaces. This is not an exhaustive list of Runtime contracts: configuration, events, checkpoint formats, and persisted state require their own explicit classification.

CI runs `scripts/verify-api-surface-inventory.py` to ensure each listed module remains declared in the designated Maven reactor and its artifactId still matches the module POM. This catches inventory drift; it does not detect binary, wire, or source incompatibility.

There are currently no published GitHub Releases to serve as a trustworthy prior-version API baseline. Therefore Revapi/japicmp comparison remains deferred until a reviewed baseline artifact and package-level public API inventory exist. REST/gRPC schema compatibility should be added as a separate check once the canonical schema source and compatibility rules are confirmed.
## Dependency ownership review

The initial evidence-based ownership review is maintained in docs/governance/DEPENDENCY_OWNERSHIP_REVIEW.md. CI also attempts to generate a direct first-party Maven dependency graph in governance-reports/first-party-dependency-graph.json and .md.

This graph is report-only. It scans first-party Maven POMs and identifies direct dependencies between artifacts in this repository. It does not expand Maven properties, parent dependency management, or transitive resolution. Review it alongside the Maven dependency-tree artifact. It is not a substitute for the resolved graph or an SBOM.

The first review classifies andalus-api-rest and andalus-api-grpc as server transport/composition adapters, not lightweight client contract modules. Their runtime implementation dependencies may be valid for deployment composition, but external transport schemas and client-facing contracts should remain independently consumable.


## Maven child project-version declaration audit (report-only)

CI runs `scripts/audit_maven_project_versions.py` and captures JSON and Markdown reports under `governance-reports/`. The audit classifies source-POM declarations as:

- `root-or-standalone`: no parent POM; the declaration establishes the project's version.
- `inherited`: the child omits its own project version and inherits the parent declaration.
- `redundant-explicit`: the child repeats the exact parent version expression.
- `literal-override`: the child literal version differs from the parent's literal version.
- `expression-divergence-review`: child and parent expressions differ; source text cannot establish resolved equality.
- `parent-version-unresolved` / `invalid-pom`: source requires investigation.

This is intentionally report-only. It does not treat every explicit child version as a defect, modify POMs, or infer resolved versions from property expressions. Independent publication boundaries and externally consumed coordinates may legitimately require distinct versions. Before normalizing any declaration, inspect the effective POM, artifact publication history, downstream consumers, and release compatibility requirements. Do not remove or rewrite a version declaration solely because it appears redundant in source XML.


## Reactor-wide resolved Maven model evidence

CI captures two additional root-reactor reports through `scripts/capture_maven_dependency_governance.py`:

- `effective-pom-reactor.txt`: verbose effective-POM output, including Maven origin comments.
- `dependency-tree-reactor.txt`: verbose resolved dependency-tree output, including mediation details.
- `maven-resolved-model-manifest.json`: exact command arguments, exit codes and output sizes.

The capture runs each Maven goal independently. It preserves command output and non-zero exit codes; it does not use shell `|| true` to turn a failed resolution into an apparently successful report. The workflow step remains non-blocking while this baseline is being assessed, so inspect the manifest and Maven logs before treating any output as complete evidence.

The source-POM dependency graph remains useful for first-party ownership review, but it is not a substitute for these resolved reports. Effective POMs show Maven's interpolated model; dependency trees show resolved direct/transitive edges and mediation. Neither alone proves a clean, reproducible build or compatibility for external consumers.
