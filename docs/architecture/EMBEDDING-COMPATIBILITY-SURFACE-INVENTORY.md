# Embedding Compatibility Surface Inventory

**Inspection date:** 2026-12-30  
**Evidence level:** Current source-tree, POM, service descriptor and focused consumer inspection; a reproducible lexical consumer scanner and CI report step have been added. The scanner has not yet run in a verified CI execution. No clean Maven build, bytecode scan, effective-POM capture or runtime CDI deployment was executed.

## Artifact identity

- Maven coordinate: `tech.kayys.andalus:andalus-embedding`.
- Package root: `tech.kayys.andalus.embedding`.
- Parent: `tech.kayys.andalus:andalus-framework-parent:0.0.1`.
- Jandex indexing is configured.
- The module README called the artifact `andalus-embedding-core`; that does not match its POM `artifactId`. The README is corrected in this change.

## Existing compatibility surface

### Provider-neutral API/service

`EmbeddingProvider`, `EmbeddingProviderRegistry`, `EmbeddingService`, `EmbeddingRequest`, `EmbeddingResponse`, `EmbeddingException`, `EmbeddingModelSpec`, `EmbeddingModuleConfig`, `EmbeddingModuleConfigProducer`, `EmbeddingConfigRuntime`, `EmbeddingVectorCache`, `EmbeddingBatchPipeline`, and `TenantEmbeddingStrategyRegistry`.

The provider contract exposes `name()`, `supports(String)`, and `embedAll(List<String>, String)`. Knowledge consumers compile against `EmbeddingProvider` directly; preserving only `EmbeddingService` would break an existing contract.

### Built-in providers

- `provider.DeterministicHashEmbeddingProvider`
- `provider.TfIdfHashEmbeddingProvider`
- `provider.CharNgramEmbeddingProvider`

Existing tests cover these providers and service behavior. Preserve model names, dimensions and vector behavior; persisted-vector compatibility must be assessed before changing defaults.

### AQLI integration

`provider.AqliEmbeddingProvider` imports AQLI SDK/SPI types directly. CDI `Instance<AqliSdk>` makes bean lookup optional but does not remove compile-time linkage. The module POM declares three AQLI artifacts as ordinary dependencies.

### Andalus plugin integration

`node.EmbeddingNodeProvider`, `node.EmbeddingNodeTypes`, and `node.EmbeddingSchemas` are present. The artifact registers `EmbeddingNodeProvider` via `META-INF/services/tech.kayys.andalus.plugin.spi.node.NodeProvider`.

### Gamelan integration

`executor.EmbeddingNodeExecutor` imports Gamelan task/result/error and executor SDK types. The artifact retains the legacy `META-INF/services/tech.kayys.gamelan.executor.NodeExecutor` descriptor and registers the current SDK contract through `META-INF/services/tech.kayys.gamelan.sdk.executor.core.WorkflowExecutor`. Its two Gamelan dependencies are ordinary POM dependencies. This is a compile-time and service-loader coupling, not merely optional runtime lookup.

## Confirmed internal consumers

### Knowledge

- `framework/andalus-knowledge` directly depends on `andalus-embedding`.
- `VectorKnowledgeSource` takes `EmbeddingProvider` in its protected constructor and invokes `embedAll`.
- `VectorKnowledgeSourceTest` implements the provider interface inline and exercises the path.

A migration must preserve or bridge `EmbeddingProvider`, not only `EmbeddingService`.

### RAG

- `runtime/andalus-rag-runtime` directly depends on `andalus-embedding`.
- `EmbeddingServiceRagEmbedder` invokes `EmbeddingService.embedForTenant`, creates `EmbeddingRequest`, and consumes `EmbeddingResponse`.
- Its tests cover dimensions, batching/order, failure redaction and model overrides using the deterministic provider.

Preserve these service/request/response contracts during extraction.

### Memory runtime — direct POM edge; source usage unresolved

- `runtime/andalus-memory-runtime/pom.xml` directly declares `tech.kayys.andalus:andalus-embedding:${project.version}`.
- The focused implementation uses a distinct `tech.kayys.andalus.memory.spi.EmbeddingService`, `LocalTFIDFEmbeddingService`, `OpenAIEmbeddingService`, and factory.
- The focused files inspected do not establish use of `tech.kayys.andalus.embedding.*`.

The direct dependency is verified from the complete POM, but whether it is required by uninspected main/test sources, generated code, CDI/Jandex discovery, or downstream consumers remains unresolved. Do not remove it until a complete checked-out source/test scan and effective dependency model establish that it is unnecessary.

### Runtime core — direct POM edge confirmed; source usage unresolved

- The complete current `runtime/andalus-runtime-core/pom.xml` declares `tech.kayys.andalus:andalus-embedding:${project.version}` in its `Embedding Integration` section.
- The same POM also declares `andalus-memory` separately; the embedding dependency is not merely inferred from that relationship.
- No complete main/test source scan or effective dependency resolution has yet established which Runtime Core code requires the embedding artifact.

This corrects the earlier stale inventory note that said the POM excerpt did not show the dependency. Keep the dependency in place pending source/call-site and resolved-model evidence.

## Reproducible consumer source scan

- `scripts/audit_embedding_consumers.py` scans every `.java` file under the configured modules' `src/main/java` and `src/test/java`, plus text files under main/test resources, and records line-level occurrences of `tech.kayys.andalus.embedding`.
- It also records direct `andalus-embedding` declarations in each module POM and reports per-module source/resource file counts.
- The default scope is `runtime/andalus-memory-runtime` and `runtime/andalus-runtime-core`; additional module paths can be supplied with repeated `--module` arguments.
- CI runs the scanner in report-only mode and writes JSON/Markdown to `governance-reports/`, which is included in the existing governance artifact upload.
- The scanner is lexical evidence, not Java symbol resolution. It cannot prove a dependency is unused: generated sources, reflection, CDI/Jandex behavior, transitive Maven edges and downstream consumers still require separate evidence. A report must be inspected before changing either dependency.

## CDI, Jandex and service-loader risks

- Jandex indexing and CDI discovery are part of the compatibility surface.
- `AqliEmbeddingProvider` is an application-scoped bean whose bytecode references AQLI types even though SDK lookup uses `Instance`.
- `EmbeddingNodeExecutor` is an application-scoped bean and is named in a Gamelan service descriptor. Excluding Gamelan JARs while retaining that descriptor is not a valid core-only arrangement.
- The Andalus `NodeProvider` descriptor must remain independently discoverable.
- The inspected tests do not include explicit service-loader tests for all combinations or Quarkus CDI boot tests with AQLI/Gamelan absent.

## Proposed target packaging — not implemented

1. **Neutral core:** provider-neutral APIs and implementations; no AQLI/Gamelan imports or compile dependencies.
2. **AQLI adapter:** separately installable provider integration.
3. **Gamelan adapter:** separately installable workflow executor and its service descriptor.
4. **Compatibility artifact:** preserve `tech.kayys.andalus:andalus-embedding`, public packages and legacy service contracts during migration. Select the exact bridge only after binary and deployment tests; avoid a facade that still forces optional dependencies onto every consumer.
5. **Consumer migration:** migrate Knowledge/RAG only after new artifacts and compatibility path are proven; resolve Memory separately.

## Required evidence before extraction

- [x] Add a reproducible CI lexical scan for all main/test Java sources and resource references in Memory Runtime and Runtime Core; inspect the generated report before drawing usage conclusions.
- [ ] Complete semantic source/call-site review, including generated sources, reflection and CDI/Jandex discovery, using the scanner output as an index.
- [ ] Resolve Memory's dependency edge and recheck Runtime Core's complete POM/effective model.
- [ ] Generate public/protected binary API signature report.
- [ ] Add ServiceLoader tests for both Andalus NodeProvider and Gamelan NodeExecutor.
- [ ] Add Quarkus CDI boot tests with neither adapter, AQLI only, Gamelan only, and both.
- [ ] Prove core-only classpath has no AQLI/Gamelan class linkage.
- [ ] Test adapter behavior and service registration.
- [ ] Build Knowledge, RAG, Memory, Wayang and known external consumers from clean repositories.
- [ ] Verify effective POM, dependency tree, published adapter artifacts and package metadata.

**Decision:** No classes, dependencies, modules, service descriptors, APIs or versions are moved or removed in this phase.
