# Andalus Production & Enterprise Readiness Audit

**Audit date:** 2026-12-30  
**Repository:** `andalus-ai/andalus`  
**Audited baseline:** `main` at `c21c03195e6c8e600a4b985b0d439ac8d3e0eace`  
**Method:** GitHub source, repository metadata, current Actions runs and decoded job logs.  
**Limitations:** This was a remote source/CI audit. No local clean checkout, Maven build, runtime deployment, load test, penetration test or production workload was executed in this audit tranche. Findings below distinguish source facts from runtime claims.

## Executive verdict

**Not production-ready; not enterprise-ready. Do not publish a production-readiness claim or cut a release from this baseline.**

The architecture and module inventory are substantial, but the current main branch is not passing its release-related CI workflows. At least two independently reproducible build blockers are visible in the current Actions evidence, and publication ownership is inconsistent between repository guidance and the root POM.

This is a release-readiness finding, not a claim that every runtime feature is broken. Runtime correctness, tenant isolation under adversarial concurrency, durable recovery, security posture and operational behavior remain unproven until exercised by dedicated tests.

## Evidence snapshot

- Main HEAD: `c21c03195e6c8e600a4b985b0d439ac8d3e0eace`, merged tenant-scoped checkpoint change.
- Repository tree: 10,667 entries; approximately 6,155 main Java source files and 1,352 test-path files (source-tree counts, not coverage or passing-test metrics).
- CI dependency-graph report records 129 Maven modules and 302 internal dependency declarations.
- Latest inspected main-branch Actions runs (2026-12-30) include failed Build & Test, Javadoc and package-publish jobs.
- No GitHub Releases were published at the time of inspection.
- Open PRs at inspection: #52 publication ownership documentation; #53 embedding consumer classification; #54 provider lifecycle/recovery wiring. #53 and #54 are drafts.

## Verified release blockers

### AND-REL-001 — CI test suite fails before Maven build

**Severity:** P0 — release blocker  
**Status:** Verified from main-branch Actions logs.

The main-branch Build & Test run `52754997762` fails in its first test step:

`python3 -m unittest discover -s scripts/tests -p 'test_*.py' -v`

The failing test is `test_scans_main_test_resources_and_direct_pom_edge`. It expects a service descriptor under `src/main/resources/META-INF/services` to be classified as `resource-or-configuration-reference`, but the scanner returns `fully-qualified-or-textual-reference`. The scanner's `classify_line` currently checks for the embedding package text before using the resource context, so resource references are classified as Java textual references.

**Impact:** CI stops at the test gate; subsequent inventories, publication-policy verification and the full Maven reactor build are skipped in that run. This is a deterministic repository tooling defect, not a production-runtime failure.

**Required fix:** Make classification context-aware (resource/configuration versus Java source) and add coverage for main resources, test resources, Java source and POM declarations. Keep the scan explicitly lexical; do not imply compiler-level resolution.

### AND-REL-002 — Jakarta Agentic AI extension POMs cannot resolve their parent

**Severity:** P0 — release blocker  
**Status:** Verified from current CI logs and source.

Both:
- `runtime/andalus-jakarta-agentic-ai/pom.xml`
- `runtime/andalus-jakarta-agentic-ai-deployment/pom.xml`

declare parent `tech.kayys.andalus:andalus-parent:0.0.1` and `relativePath` `../../pom.xml`.

The root `pom.xml` currently declares `0.1.2-SNAPSHOT`. Maven therefore rejects the local parent as a version mismatch, then attempts to resolve the nonexistent `0.0.1` parent from Maven Central. The logs for runs `52755767337` and `52756227182` show the failure at the dedicated Jakarta extension verification step.

**Impact:** The optional Jakarta Agentic AI compatibility extension is included in the root reactor but cannot be built through its focused CI verification. Javadoc and package publication workflows also stop at prerequisite Maven work before artifact build/deploy.

**Required fix:** Align both extension POMs with the actual root parent version through Maven parent inheritance (prefer a consistent `../..` relative path and inherited root version); inspect all module POMs for stale parent coordinates/versions. Do not fix by publishing an obsolete parent version to Maven Central.

### AND-REL-003 — Maven publication endpoint conflicts with repository policy

**Severity:** P0 — release integrity  
**Status:** Verified source inconsistency; downstream impact not yet measured.

Root `AGENTS.md` says the canonical publisher is `andalus-ai/andalus` and specifies `https://maven.pkg.github.com/andalus-ai/andalus`. The current root `pom.xml` instead configures both release and snapshot distribution endpoints as `https://maven.pkg.github.com/bhangun/andalus`.

The root workflow and canonical-publication policy script must agree with the actual intended package owner. The open PR #52 is already addressing publication ownership documentation, but the main-branch POM/guidance are not yet reconciled.

**Impact:** Consumers and release automation may publish or resolve from different GitHub Packages owners. A successful build would not, by itself, prove artifact publication is occurring at the documented canonical endpoint.

**Required fix:** Verify actual package ownership and existing consumer coordinates, then align POM, workflow, policy script, documentation and downstream consumer settings in one reviewed change. Preserve historical packages and compatibility; do not blindly replace the endpoint.

## Additional maturity risks requiring deeper verification

### AND-REL-004 — Full supported reactor has not been demonstrated green

**Severity:** P0  
**Status:** Not proven.

The main CI run fails before `./mvnw clean verify -DskipTests=false -Pci`. The Jakarta extension check also fails before the full reactor stage. The full reactor therefore has no successful evidence in the inspected runs. The root POM intentionally excludes some modules/profiles (including the agent runner and CLI modules); the supported release matrix must state what is in and out of the default reactor and separately verify excluded deliverables.

**Required proof:** Clean checkout, clean Maven local repository, exact Java 25 toolchain, full supported reactor verify, explicit profile builds for supported optional modules, and downstream consumer compilation.

### AND-REL-005 — Release artifact and compatibility readiness is not established

**Severity:** P1  
**Status:** Verified absence of release; compatibility remains unverified.

No GitHub Releases were present at audit time. The project version is `0.1.2-SNAPSHOT`; no release certification, artifact-consumer matrix or proven upgrade path was evidenced in the inspected snapshot.

**Required proof:** Versioning policy, BOM alignment, package ownership, SBOM/provenance, artifact signatures or equivalent provenance, compatibility checks, migration notes and an actual reproducible release candidate.

### AND-REL-006 — Architecture scale increases the need for module governance

**Severity:** P1  
**Status:** Verified inventory; maintainability impact is an assessment.

The repository contains 129 Maven modules according to its dependency-graph report, including 60+ Framework submodules and 20+ Runtime submodules. This is not automatically a design defect and is not a reason to merge modules indiscriminately. It does, however, make dependency direction, public API ownership, release alignment, optionality and build-time cost first-order governance requirements.

**Required proof:** Published module ownership map, supported/experimental/deprecated classification, dependency-boundary checks, public API compatibility inventory, and build/test cost reporting. Preserve existing modules and consumers unless a separately approved migration justifies a change.

### AND-REL-007 — Tenant isolation and durable recovery are not production-certified

**Severity:** P0 for multi-tenant production deployments  
**Status:** Source changes exist; behavior not certified.

Main HEAD includes a tenant-scoped checkpoint change (PR #51 merged). The repository's own execution-ownership guidance correctly says that a state transition to RUNNING is not proof of a resumed ReAct loop, and that resume must restore exact agent/provider/tool revisions, transcript and continuation cursor while reconciling side effects.

The inspected CI failures prevent a claim that the current end-to-end lifecycle has been verified. This audit did not execute hostile cross-tenant tests, concurrent checkpoint access, process-kill recovery, duplicate side-effect replay or provider/tool interruption scenarios.

**Required proof:** Cross-tenant read/write denial tests; storage/cache/event boundary tests; restart recovery with exact continuation; idempotency and side-effect reconciliation; cancellation and timeout races; concurrent lease/fencing tests; authorization revalidation after resume. Keep automatic resume fail-closed until those tests pass.

## Maturity matrix (evidence-based)

| Dimension | Current assessment | Evidence needed to advance |
|---|---|---|
| Architecture and ownership | Promising / partially consolidated | Contract and dependency boundary proof |
| Build and CI | **Failing** | All required CI workflows green |
| Quarkus 4 / Java 25 | Configured, not fully verified | Clean reactor and extension verification |
| Agent execution correctness | Not certified | Deterministic lifecycle and failure tests |
| Durable pause/resume/recovery | Not certified | Restart and side-effect reconciliation tests |
| Tenant isolation | Not certified | Adversarial cross-tenant tests across all boundaries |
| Security and tool isolation | Not certified | Threat model, negative tests, dependency/security scans |
| Observability and operations | Partially present in architecture | Deployment, metrics/tracing, health, shutdown and runbooks |
| Release engineering | **Not ready** | Green release pipeline, aligned publication, reproducible artifacts |
| Enterprise operations | **Not ready** | Governance, audit, upgrades, backup/restore, support and scale evidence |

## Ordered remediation plan

1. **P0-A: Restore CI signal.** Fix the resource/configuration classification regression and require the complete Python governance suite to pass.
2. **P0-B: Repair Maven parent alignment.** Fix both Jakarta extension parent declarations and inventory all stale parent versions.
3. **P0-C: Reconcile publication ownership.** Verify the intended GitHub Packages owner and align POM, workflow, policy and consumer docs.
4. **P0-D: Obtain a real clean-reactor result.** Run the full supported Maven reactor from a clean checkout/repository, then verify excluded optional modules independently.
5. **P0-E: Certify execution and tenant safety.** Complete durable resume, crash recovery, side-effect idempotency, cancellation, concurrency and tenant-boundary tests.
6. **P1-A: Establish release engineering.** Add release candidate checks, SBOM/provenance, compatibility and upgrade validation, and documented rollback.
7. **P1-B: Establish operational readiness.** Verify deployment profiles, health/readiness, graceful shutdown, persistence backup/restore, metrics/traces, runbooks and resource limits.
8. **P1-C: Establish enterprise governance.** Complete authorization matrix, audit coverage, plugin trust model, retention controls, policy administration and support boundaries.

## Release decision

**Current decision: NO-GO for production release and NO-GO for enterprise-ready claims.**

A limited developer preview or explicitly experimental evaluation may be possible with clear warnings and no production data/availability guarantees. Do not call the current baseline production-ready while required CI is red and the supported reactor/recovery/security paths remain unverified.

This audit should be updated only when new evidence exists. A source change or merged PR changes implementation status; only passing tests and deployment evidence change readiness status.
