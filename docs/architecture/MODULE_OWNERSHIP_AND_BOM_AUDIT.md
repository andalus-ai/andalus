# Andalus module ownership and Maven BOM audit

**Status:** initial source/POM evidence; implementation gate, not a deletion authorization  
**Date:** 2026-12-25  
**Repository:** `andalus-ai/andalus`  
**Baseline:** merged Framework monorepo consolidation (PR #389)

## Executive decisions

1. Keep one root Maven parent/reactor for building Andalus. Do not use the root parent as the only consumption mechanism for products.
2. Introduce a published `tech.kayys.andalus:andalus-bom` when the first-party artifact/version inventory is complete. Consumers should import this BOM and declare only the Andalus modules they use.
3. Keep the BOM separate from the root parent. The parent owns build conventions and reactor orchestration; the BOM owns dependency-version alignment for supported published artifacts.
4. The initial BOM should manage first-party Andalus artifact coordinates only. It must not import Quarkus BOM or force a product's Quarkus/platform versions.
5. Do not create or publish the BOM until version drift and publication eligibility are reconciled. Current evidence includes artifacts overriding the root project version and nested aggregator POMs that are not runtime libraries.
6. Continue module ownership consolidation through source/call-site/dependency evidence. Module names and overlapping concepts alone are not sufficient grounds to delete or merge modules.

## Evidence collected

### Build and module topology

- Root `pom.xml` declares `tech.kayys.andalus:andalus-parent:0.0.1`, Java release 25 and Quarkus platform 4.0.2. It is both the reactor parent and the owner of shared dependency/plugin management.
- The root reactor directly includes Framework, API, Runtime, feature-module and CLI projects. Framework is a nested aggregator at `framework/pom.xml`, whose parent is the root `andalus-parent:0.0.1` and whose own artifact is `andalus-framework-parent`.
- The Framework aggregator lists many child modules and includes a profile-only `andalus-mcp` compatibility module. The BOM must not automatically include aggregator POMs as ordinary library dependencies.
- Runtime/API/feature projects generally inherit the root parent directly; Framework child projects inherit `andalus-framework-parent`. That is an internal build-parent arrangement, not a consumer-facing dependency catalog.

### Version alignment gaps

- Root parent version is `0.0.1`.
- `framework/andalus-schema-core/pom.xml` explicitly overrides its version to `1.0.0-SNAPSHOT`, despite inheriting `andalus-framework-parent:0.0.1`.
- `modules/graph/pom.xml` contains a child dependency on `andalus-graph-core:1.0.0-SNAPSHOT`, while the top-level project version is `0.0.1`. The actual child producer and its publication policy require verification.
- Root dependency management currently manages only a small subset of first-party artifacts (observed: `andalus-tool` and a legacy `andalus-aqli-sdk` coordinate) while most modules hardcode `${project.version}` in their inter-module dependencies.
- At least one Framework SPI module hardcodes Mutiny 2.1.0. Some module POMs declare dependency versions directly. Those need a dependency-governance pass, but should not be blindly overridden by the first BOM.

These observations mean a BOM generated from the current root `project.version` would silently misstate some artifact versions. First reconcile actual producer POMs, published coordinates, and downstream consumers.

### Consumer-facing dependency implications

- `api/andalus-sdk` is a useful consumer-facing facade, but its current POM references both Framework artifacts and the unresolved legacy `andalus-aqli-sdk` coordinate. It must not be treated as the sole supported starter until that artifact ownership issue is resolved.
- `runtime/andalus-runtime-core` brings a broad dependency surface, including CDI, Quarkus extensions, Vert.x, AWS SDK and optional AQLI integrations. Products should not be forced to depend on this module merely to use portable Framework contracts.
- `runtime/andalus-agent-runtime` is a separate runtime composition artifact and declares direct dependency versions (including Mutiny). It needs a runtime dependency review before any curated runtime bundle is declared.
- Feature aggregator POMs such as `modules/tool` and `modules/graph` contain multiple concrete submodules. Their aggregator coordinates should not be confused with supported library artifacts.

## Recommended publication and BOM design

### Root parent

Keep `tech.kayys.andalus:andalus-parent` as the internal monorepo parent and reactor. It may remain published if needed for source builds, but product projects should not be required to inherit it. Avoid treating its full plugin configuration and reactor module list as a consumer contract.

### Andalus BOM

Proposed coordinate: `tech.kayys.andalus:andalus-bom:<release-version>`.

- Packaging: `pom`.
- Managed entries: explicitly supported, publishable first-party Andalus library artifacts across Framework, Runtime, and API layers.
- Consumers import it with `type=pom`, `scope=import`, then declare only the artifacts they use.
- The BOM does not add dependencies to the consumer and does not pull the whole platform transitively.
- It manages versions of Andalus artifacts; it does not manage all third-party dependencies unless a separately documented compatibility guarantee requires it.
- Do not include internal parent/aggregator POMs, test-only artifacts, unpublished/orphaned modules, CLI applications, or compatibility modules by default.
- Use the same release version for every included first-party artifact. Any intentional exceptions must be explicit and tested.

### Optional Quarkus alignment

Do not import `io.quarkus.platform:quarkus-bom` from the neutral Andalus BOM. A product may already import its own Quarkus platform BOM, and importing a second one can create platform-version conflicts.

If downstream users later need a curated Quarkus extension set, evaluate a separate optional Quarkus integration BOM or Quarkus platform extension catalog. It must have a clear Quarkus compatibility matrix and must not make Quarkus mandatory for Framework-only consumers.

### Parent versus BOM example

A product keeps its own parent and imports the Andalus BOM:

```xml
<dependencyManagement>
  <dependencies>
    <dependency>
      <groupId>tech.kayys.andalus</groupId>
      <artifactId>andalus-bom</artifactId>
      <version>${andalus.version}</version>
      <type>pom</type>
      <scope>import</scope>
    </dependency>
  </dependencies>
</dependencyManagement>

<dependencies>
  <dependency>
    <groupId>tech.kayys.andalus</groupId>
    <artifactId>andalus-agent</artifactId>
  </dependency>
  <dependency>
    <groupId>tech.kayys.andalus</groupId>
    <artifactId>andalus-execution-api</artifactId>
  </dependency>
</dependencies>
```

This is illustrative; the exact BOM version and artifact membership are pending the publication inventory.

## Next implementation gates

1. Generate a complete inventory from all active root-reactor POMs: GAV, packaging, parent, direct first-party dependencies, explicit version overrides, optionality, scopes, and publication workflow.
2. Reconcile every non-`0.0.1` artifact version and every first-party dependency whose version is hardcoded.
3. Classify modules as public library, internal implementation, aggregator, application/CLI, compatibility bridge, or currently orphaned/excluded. Require source consumers and release evidence for each classification.
4. Trace Framework/Runtime boundary and duplicate contracts by FQN, semantic responsibility, call sites, CDI/service-loader registrations, serialized formats and public API usage. Preserve adapters until migration evidence supports removal.
5. Add `andalus-bom` to the root reactor only after its managed artifact list is complete and version-aligned. Add a Maven integration test that imports the BOM from a clean external consumer project and resolves representative Framework-only and Runtime dependencies.
6. Verify Maven reactor, install/deploy behavior, published package contents, and a downstream consumer build before calling the BOM production-ready.

## Non-goals and safety constraints

- No module deletion, artifact rename, package rename, public API removal, or compatibility-window shortening is authorized by this audit.
- No product repository changes are included.
- No blanket conversion of all modules into a single starter or mega-dependency.
- No Quarkus dependency is to be introduced into Framework-only consumers through the neutral BOM.
- Existing modules and tests must be preserved; consolidation should remove duplicated ownership and complexity, not erase useful capabilities.
