# API Compatibility and Dependency Governance

Status: policy baseline; enforcement is phased after the M0 inventory.
Scope: all modules and published artifacts in `andalus-framework`, with downstream compatibility obligations to `andalus`.

## Goals

1. Make public API evolution predictable for downstream products and runtimes.
2. Keep the Framework portable, modular, and free of accidental runtime/vendor coupling.
3. Detect binary/source incompatibility and dependency drift before release.
4. Avoid imposing release gates that cannot yet be evaluated reliably against an established baseline.

## 1. API surface classification

Every module must classify types as:

- **Public API**: documented types intended for downstream compile-time use.
- **SPI**: public extension contracts implemented by downstream modules.
- **Internal**: implementation details; package-private where practical, otherwise explicitly documented as unsupported.
- **Serialized contract**: events, schemas, configuration, checkpoint/state representations, and wire DTOs. These are compatibility-sensitive even if Java visibility is limited.

Each module README must identify exported packages and explain whether its artifact is API-only, SPI, implementation, or adapter. Do not treat every public Java class as a supported public API by accident.

## 2. Compatibility policy

Use semantic compatibility language consistently:

- **Patch**: backward-compatible bug fixes and implementation changes; no public signature or serialized-contract break.
- **Minor**: additive APIs, optional fields, new SPI capabilities with safe defaults, and deprecated-but-supported behavior.
- **Major**: removed/renamed public types or methods, changed method descriptors, changed required constructor arguments, incompatible generic/signature changes, changed lifecycle/error/cancellation semantics, or incompatible serialized representations.

While artifact versions remain `0.y.z`, do not assume SemVer alone communicates stability. Each release must explicitly state compatibility impact. A breaking change in a 0.y line still requires migration notes and downstream coordination.

Rules:
- Prefer additive evolution and overloads/factories/builders over changing existing constructors.
- Do not add abstract methods to an SPI without a compatibility strategy (default method, versioned sub-interface, or major release).
- Do not change nullability, ordering, mutability, thread-safety, timeout, cancellation, retry, or error semantics silently.
- Preserve serialized field meaning. Add optional fields with documented defaults; never reuse a field for a new meaning.
- Deprecate before removal. State the earliest target release for removal and provide replacement examples.
- Do not promise compatibility for types explicitly marked internal/experimental.

## 3. Required change evidence

Any PR changing public API, SPI, events, schemas, configuration keys, or persisted representations must include:

1. API surface/consumer impact summary.
2. Source and binary compatibility assessment.
3. Serialization/schema compatibility assessment where applicable.
4. Framework-to-Runtime downstream usage search.
5. Migration/deprecation notes for any behavior change.
6. Tests for old and new behavior, including SPI implementers where applicable.

The PR must identify the exact modules and artifact versions affected. “Additive” must be justified against Java source/binary behavior and runtime semantics, not merely the presence of a new method.

## 4. Automated API compatibility

Adopt Revapi or japicmp for released public artifacts. The chosen tool and configuration must be centralized and applied consistently; do not maintain different ad-hoc compatibility rules per module.

Phased rollout:
1. **Baseline**: M0 inventories public packages, current published artifact coordinates, and downstream consumers. Identify modules with no stable published baseline.
2. **Report-only**: generate compatibility reports for candidate public modules and review false positives/internal packages.
3. **Release gate**: compare each release candidate with the latest supported released artifact. Fail on unapproved binary/source breaks.
4. **Exception**: require a documented ADR/release note, owner, affected consumers, and migration plan. Never suppress a finding globally to unblock one change.

Do not compare a release against a mutable SNAPSHOT or an artifact built from the same commit. Do not enable a hard gate until a valid immutable baseline exists.

## 5. Dependency governance

Dependency direction:
- Foundation/API/SPI modules may depend only on JDK and explicitly approved lightweight libraries.
- Framework implementation modules may depend on Framework contracts and narrowly scoped libraries.
- Explicit adapter modules may depend on their vendor/protocol SDK, but vendor types must not leak into neutral public contracts.
- Framework must never depend on the Andalus Runtime repository/artifacts.
- No dependency cycle between Maven modules; no dependency on sibling implementation internals.
- Quarkus, CDI, persistence, broker, web-server, and deployment dependencies belong in explicitly named integration/adapter modules, not foundational contracts.
- AQLI, Aljabr, and Gamelan integrations remain optional adapters; none is a mandatory Framework dependency.

Versioning:
- Centralize versions in parent dependencyManagement or imported BOMs.
- Avoid version ranges and dynamic versions for release dependencies.
- Pin plugin versions.
- Prefer one version per dependency family; document intentional exceptions.
- Do not upgrade unrelated dependency families in an API change PR.

## 6. Maven enforcement strategy

Use Maven Enforcer and dependency analysis as governance tools, but introduce gates in stages:

- Always enforce Maven reactor/dependency graph validity and prohibit Framework-to-Runtime dependencies.
- Report dependency convergence and upper-bound violations during baseline collection.
- Convert convergence/upper-bound checks to blocking only after M0 classifies intentional BOM mediation and existing conflicts.
- Maintain explicit allowlists with owner, reason, and expiry; no permanent unexplained exclusions.
- Run dependency analysis to detect unused and undeclared dependencies, reviewing reflection/service-loader/CDI false positives before removal.
- Keep contract-module dependency budgets small and inspect transitive trees when adding a dependency.

Never add a broad ban that breaks explicitly designated adapter modules. Enforce boundaries by module category, not repository-wide guesswork.

## 7. Contract and conformance testing

For each public SPI:
- Provide a reusable conformance test suite where practical.
- Test lifecycle, validation, error mapping, cancellation, timeout, resource cleanup, and concurrency semantics.
- Test serialization round trips and old-schema/new-reader compatibility for persisted or transported data.
- Test implementations from the Runtime against Framework contracts in cross-repository CI or a coordinated compatibility job.
- Keep tests deterministic; do not require live model providers or production infrastructure for contract tests.

## 8. Cross-repository compatibility

Framework is the source of truth for portable contracts. Runtime consumes released Framework artifacts and owns concrete adapters/wiring.

Maintain a compatibility matrix containing:
- Framework release/artifact version.
- Runtime release/artifact version.
- Supported Java baseline.
- Supported SPI/schema versions.
- Minimum and tested dependency versions.
- Known migration requirements.

A Framework release that changes a consumed contract must trigger downstream Runtime compile/conformance tests before publication. Runtime must not copy Framework classes to avoid dependency upgrades; use explicit adapters only during a documented migration.

## 9. Release checklist

- [ ] Public API changes classified and reviewed.
- [ ] Compatibility report generated against immutable baseline.
- [ ] Dependency convergence/upper-bound report reviewed.
- [ ] No prohibited Framework-to-Runtime dependency.
- [ ] SPI conformance and serialization tests pass.
- [ ] Runtime downstream compatibility job passes.
- [ ] Migration notes and deprecations documented.
- [ ] Artifact coordinates and publishing destination unchanged unless approved cross-repository plan exists.
- [ ] Release notes state compatibility level and supported Runtime range.

## 10. M0 follow-up

Do not guess at current public package boundaries, dependency allowlists, or compatible release pairs. M0 must produce the evidence needed to turn this policy into exact enforcement:
- module classification and exported package inventory;
- full direct/transitive dependency graph;
- current published artifact/version inventory;
- downstream Framework API usage in Runtime;
- existing convergence, duplicate-class, and version-skew findings;
- proposed compatibility baseline and CI matrix.

Until that inventory is complete, this document defines the policy and rollout sequence, not a claim that all checks are already automated.


## Implementation status — report-only CI baseline

The CI workflow now attempts to capture:
- the verbose Maven reactor dependency tree;
- the root effective POM;
- logs describing report-generation failures.

The reports are uploaded as a short-lived CI artifact (`framework-dependency-governance-baseline`, 14-day retention). Collection is deliberately best-effort and does not fail the build. This provides concrete dependency evidence while M0 inventories module ownership and intentional dependency mediation.

This is not yet an API compatibility gate, a complete SBOM, or proof that every module resolved successfully. Review the artifact logs and compare the captured graph with the M0 module inventory before promoting any check to blocking status.

The repository already has a targeted Maven Enforcer rule against `tech.kayys.gamelan:gamelan-engine-core`. Preserve that existing guard. Broader convergence, upper-bound, and banned-dependency rules should be introduced only after their module-specific scope and current exceptions are verified.


## Provisional API surface inventory and automated consistency check

A first-pass inventory is maintained in `docs/governance/api-surface-inventory.json`. It lists explicit API/SPI/schema module candidates and is intentionally marked provisional. Module membership is evidence for a candidate boundary, not a blanket declaration that every class or package is public.

CI runs `scripts/verify-api-surface-inventory.py` to ensure each listed module remains declared in the designated Maven reactor and its artifactId still matches the module POM. This catches inventory drift; it does not detect binary or source incompatibility.

There are currently no published GitHub Releases to serve as a trustworthy prior-version API baseline. Therefore Revapi/japicmp comparison remains deferred until a reviewed baseline artifact and package-level public API inventory exist. Keep compatibility reporting non-blocking until then.


## Dependency ownership review

The initial evidence-based ownership review is maintained in docs/governance/DEPENDENCY_OWNERSHIP_REVIEW.md. CI also attempts to generate a direct first-party Maven dependency graph in governance-reports/first-party-dependency-graph.json and .md.

This graph is report-only. It scans first-party Maven POMs and identifies direct dependencies between artifacts in this repository. It does not expand Maven properties, parent dependency management, or transitive resolution. Review it alongside the Maven dependency-tree artifact. It is not a substitute for the resolved graph or an SBOM.

The first review identifies andalus-runtime-spi and andalus-spi as contract-boundary candidates requiring deeper review: their current production dependencies are broader than their names/descriptions may imply. This is an investigation item, not a claim that the dependencies are invalid.
