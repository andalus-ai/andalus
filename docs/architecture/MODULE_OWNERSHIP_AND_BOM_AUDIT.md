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


## Automated Maven reactor inventory and findings (2026-12-25)

A repeatable, standard-library-only inventory tool has been added:

- `scripts/audit_maven_reactor.py` walks the root `pom.xml` module graph recursively.
- It distinguishes default-reactor, profile-only, and repository POMs not reachable from the root reactor.
- It reports declared GAVs (inheriting parent group/version when omitted), packaging, parent coordinates, direct first-party dependencies/scopes/optionality, duplicate literal GAVs, and declared module paths with no POM. Property expressions remain literal; this is a POM-source inventory, not Maven's interpolated effective model.
- `--output` writes a Markdown report; `--fail-on-missing` is available for a future build gate after current inconsistencies are triaged.
- `scripts/tests/test_audit_maven_reactor.py` covers default/profile/orphan classification, inherited coordinates, first-party dependency extraction, and missing module detection.
- CI now runs the unit tests and captures the full reactor inventory as a report-only governance artifact before external AQLI bootstrap. This intentionally does not fail the build for existing orphan modules or unclassified publication candidates.

### Source-backed topology observations

The repository tree snapshot contains 128 paths whose names end in `pom.xml`; this includes the auxiliary `local-pom.xml`, while the inventory script scans standard `pom.xml` project descriptors. The root POM declares 25 direct modules.

- The Framework aggregator declares 57 default child modules and one `wayang-mcp-compat` profile-only module. The latter is explicitly a Wayang compatibility bridge, not a portable default Framework module.
- `framework/andalus-command` and the `framework/a2ui` aggregator/children are present in the repository but are not declared in the Framework aggregator. Their build/publication status remains unresolved; do not include them in the BOM based only on their presence.
- `modules/tool` currently comments out its child module declarations because those children depend on a removed tool execution API. Its 11 existing child POMs are therefore not active root-reactor modules; the commented tool-execution entry has no POM in the current tree. Several child POMs still declare parent `andalus-tool-parent:1.0.0-SNAPSHOT`, while the current aggregator inherits root version `0.0.1`; reactivation requires a coordinated parent/version and SPI repair.
- `modules/provider` activates only `andalus-plugin-openai`; the Gollek provider POM exists outside the aggregator, and other provider module declarations remain commented due to stale SPI implementations.
- `modules/vector` activates eight children; the Tablestore module is explicitly commented out rather than a missing declared module. The `andalus-vector-core` child currently overrides its group ID to `io.smallrye.reactive`, unlike most Andalus modules. This needs ownership/coordinate review before BOM inclusion.
- `modules/graph` activates the in-memory and Neo4j children, but its aggregator declares a dependency on `tech.kayys.andalus:andalus-graph-core:1.0.0-SNAPSHOT`; no matching producer POM was found in the repository tree. Resolve whether this is an external/historical artifact or a stale coordinate.
- `modules/rag` is a root-reactor POM with no child module declarations; the Framework also has a distinct `andalus-rag` module. Their ownership relationship should be checked before publishing either as a curated artifact.
- Additional repository POMs outside the root module graph include the gRPC contract proof, examples, Hermes module, A2UI modules, command module, and the disabled tool/provider children. Presence is not proof of supported publication.

### First-party dependency coordinate mismatches to resolve

- `runtime/andalus-runtime-core` declares `andalus-skill-management:1.0.0-SNAPSHOT` and `andalus-skill-audit:1.0.0-SNAPSHOT`; the active Framework POMs found are `andalus-skill` and `andalus-audit`, not those artifact IDs. No producer POM for the declared management/audit coordinates was found in the repository tree.
- The graph aggregator's `andalus-graph-core:1.0.0-SNAPSHOT` dependency has no matching producer POM in the repository tree.
- `framework/andalus-schema-core` overrides its project version to `1.0.0-SNAPSHOT` while inheriting `andalus-framework-parent:0.0.1`.
- The REST API pins its `andalus-runtime-core` dependency to literal `0.0.1`, while neighboring first-party dependencies use `${project.version}`. The value currently agrees but should be normalized under the version policy.
- The current SDK/REST POMs and Runtime core still reference the legacy `tech.kayys.andalus:andalus-aqli-sdk` coordinate. The AQLI bootstrap publishes `tech.kayys.aqli` artifacts; no current Andalus producer POM for the legacy coordinate was identified in this scan.

These are candidate build/ownership defects, not permission to delete or rename the affected modules. First use the generated CI inventory and resolved Maven dependency tree to distinguish inactive declarations, stale coordinates, external artifacts, and genuine build blockers. Add compatibility adapters or repair producer/consumer wiring before considering any removal.


## Tool subsystem ownership audit — first pass (2026-12-25)

The tool area is a useful example of why repository presence, reactor membership and source ownership must be audited separately.

### Current ownership surfaces

| Surface | Observed responsibility | Current build/source status |
|---|---|---|
| framework/andalus-tool | Portable tool contracts: Tool, ToolInvocation, ToolContext, ToolResult, ToolExecutor, ToolRegistry, descriptors, schemas, resolution and scheduling contracts | Active Framework child; Java sources and tests are present |
| runtime/andalus-tool-runtime | Quarkus/runtime implementation: CDI executor, REST resources, MCP registry, persistence entities/repositories, authentication, scheduling and operational services | Root-reactor module, but its src/main/java contains 107 Java-content .txt files and its src/test/java contains 12 Java-content .txt files. Standard Maven compilation/test discovery ignores these extensions. |
| modules/tool/andalus-tool-mcp | MCP transport/client, tool-call execution, server-action APIs, history/retention and related tests | Not in the root reactor: the modules/tool aggregator comments out its module list. The module has 196 .java production files and 141 .java test files. Its POM inherits andalus-tool-parent:1.0.0-SNAPSHOT, while the current aggregator inherits root version 0.0.1. |
| framework/andalus-mcp | Compatibility bridge for Wayang's AgentSkill SPI | Profile-only Framework module; not part of the portable default reactor |

### Evidence and interpretation

- The Framework tool module is the correct owner for deployment-neutral tool contracts. It has no need to own Quarkus REST resources, database entities or tenant-specific persistence.
- The Runtime tool module's .txt files contain Java source text (for example, DefaultToolExecutor.txt, McpRegistryResource.txt and McpRegistryService.txt), but Maven does not compile them as Java. This means the active root-reactor artifact does not currently compile the implementation represented by those files. The source extension mismatch must be resolved before claiming that this runtime module provides its documented behavior.
- The excluded MCP module contains substantial existing implementation and tests. It imports runtime-oriented packages such as tech.kayys.andalus.tool.executor.AbstractToolExecutor and Gamelan node execution types. Its POM depends on andalus-tool and andalus-error-spi, but does not express the missing runtime/Gamelan dependency boundary. Simply uncommenting the module list would not establish a valid dependency graph.
- A filename-level scan found only one exact class-name overlap (McpTool) between the MCP module's Java sources and Runtime tool-runtime's Java-content text files. That does not prove semantic separation: both surfaces contain MCP-related execution/registry behavior, so service and endpoint responsibilities still need call-site/API comparison.
- runtime/andalus-tool-runtime also declares andalus-vault-manager:1.0.0-SNAPSHOT; no matching producer POM was found in the current repository tree. Treat it as an unresolved external/legacy dependency until its source and publication owner are identified.
- The existing modules/tool comment says its children depend on the removed andalus-tool-execution artifact. Eleven child POMs exist; the referenced modules/tool/andalus-tool-execution/pom.xml is not present in the current tree. Do not restore the old artifact name or re-enable the children mechanically.

### Ownership direction

1. Keep portable tool contracts and execution semantics in framework/andalus-tool.
2. Keep concrete CDI, persistence, REST, security, scheduler and runtime executor implementations in Runtime modules.
3. Keep MCP protocol and server/client behavior as reusable implementation capabilities, but choose one active owner and expose runtime integration through explicit SPIs/adapters rather than coupling the generic tool contract to Gamelan node classes.
4. Before moving or renaming any source, map every class in the excluded MCP module to its consumers and the existing Runtime implementation. Preserve all existing source and tests during the migration; use compatibility artifacts/adapters where published coordinates or downstream products require them.
5. Restore compilation of Runtime tool sources only after the .txt source inventory, missing dependency owners, package references and Quarkus 4 compatibility are verified. A bulk extension rename without a compile/test plan is not an acceptable fix.

**Next focused implementation gate:** build a class/package/dependency matrix for framework/andalus-tool, runtime/andalus-tool-runtime and modules/tool/andalus-tool-mcp; resolve the source-extension and missing-artifact blockers; then restore the Runtime module's compilation with tests before deciding whether the excluded MCP module should be integrated or kept as a separate adapter artifact.


### CI-generated reactor classification

The first CI run executed the new tests and generated the inventory successfully before failing later in the unrelated external AQLI bootstrap. Its inventory reported:

- 127 standard POM descriptors discovered (the repository-tree count of 128 also included auxiliary local-pom.xml).
- 97 POMs reachable from the default root reactor, including the root and nested aggregators.
- 1 profile-only POM: framework/andalus-mcp.
- 29 POMs present in the repository but not reachable from the root reactor.
- 0 declared module paths without a POM.
- 0 duplicate literal GAVs.

The 29 non-reactor POMs are not automatically obsolete. They include intentional compatibility/experimental modules and modules disabled pending repair. The current list is:

- API/CLI/examples: api/andalus-grpc-contract-generation-proof, cli/agent-cli, examples/agent-examples.
- Framework: framework/a2ui and its two children, framework/andalus-audit, framework/andalus-command, framework/andalus-guardrails.
- Feature modules: modules/andalus-hermes, modules/provider/andalus-plugin-gollek, and all 11 existing modules/tool child POMs.
- Runtime: runtime/andalus-agent-runner, runtime/andalus-backend-gollek, runtime/andalus-guardrails-runtime, runtime/andalus-runtime, runtime/andalus-runtime-kafka, runtime/andalus-runtime-security, and runtime/andalus-skill-runtime.

This classification is the evidence needed for publication policy: the BOM should only include artifacts with an explicit support/publication decision, not every POM found in the repository. For each non-reactor module, decide whether it is intentionally external/profile-only, temporarily disabled pending a repair, a compatibility bridge, or an abandoned artifact. Do not delete any of them as part of this pass.


### Resolved dependency-tree warning confirmation

The report-only Maven dependency-tree artifact confirms two unresolved first-party coordinates in the current reactor:

- `tech.kayys.andalus:andalus-vault-manager:1.0.0-SNAPSHOT` is missing a POM while resolving `andalus-tool-runtime`.
- `tech.kayys.andalus:andalus-graph-core:1.0.0-SNAPSHOT` is missing a POM while resolving graph runtime/adapter dependencies.

The tool-runtime dependency-tree goal itself completed, but this does not validate Java compilation: its implementation and test sources are stored as `.txt` and are not picked up by Maven's standard source roots. The full reactor `clean verify` was skipped after the external AQLI bootstrap failure, so the missing-coordinate warnings remain unresolved build risks.
