# Embedding Module Dependency-Boundary Review

**Review date:** 2026-12-27  
**Scope:** `framework/andalus-embedding` source, module POM, and tests on `main`  
**Evidence level:** Source and declared-POM inspection. No effective POM, resolved dependency tree, package resolution, or build was available during this review.

## Executive finding

`andalus-embedding` combines three responsibilities in one artifact: provider-neutral embedding API/service, an AQLI-specific provider, and a Gamelan-specific workflow executor. Its POM directly requires AQLI and Gamelan snapshot artifacts. The service discovers providers through CDI `Instance<EmbeddingProvider>`, and the AQLI provider uses `Instance<AqliSdk>`, but these runtime lookup patterns do not make the declared Maven dependencies optional for consumers.

## Source evidence

### Provider-neutral capability

The inspected source imports show no AQLI/Gamelan types in:
- `EmbeddingProvider`, `EmbeddingProviderRegistry`, `EmbeddingService`
- `EmbeddingRequest`, `EmbeddingResponse`, `EmbeddingModelSpec`
- `EmbeddingModuleConfig`, `EmbeddingConfigRuntime`, `EmbeddingModuleConfigProducer`
- `EmbeddingVectorCache`, `TenantEmbeddingStrategyRegistry`, `EmbeddingBatchPipeline`
- `CharNgramEmbeddingProvider`, `DeterministicHashEmbeddingProvider`, `TfIdfHashEmbeddingProvider`

The service composes implementations through `Instance<EmbeddingProvider>`. Existing service tests use built-in hash, TF-IDF and character n-gram providers without constructing AQLI or Gamelan objects.

### AQLI integration

`provider/AqliEmbeddingProvider.java` imports `tech.kayys.aqli.sdk.core.AqliSdk`, AQLI embedding request/response types and the AQLI SDK exception. It injects `Instance<AqliSdk>` and reports an explicit exception if the SDK bean is unavailable.

The POM nevertheless declares three ordinary compile dependencies:
- `tech.kayys.aqli:aqli-sdk:0.1.0-SNAPSHOT`
- `tech.kayys.aqli:aqli-sdk-core:0.1.0-SNAPSHOT`
- `tech.kayys.aqli:aqli-spi-inference:0.1.0-SNAPSHOT`

Aljabr transitive artifacts are excluded from these dependencies, which constrains some dependency spread but does not remove the direct AQLI requirement.

### Gamelan integration

`executor/EmbeddingNodeExecutor.java` imports Gamelan engine task/result/error types and executor SDK types, including the abstract workflow executor and executor annotation.

The POM directly declares:
- `tech.kayys.gamelan:gamelan-plugin-spi:1.0.0-SNAPSHOT`
- `tech.kayys.gamelan:gamelan-sdk-executor-core:1.0.0-SNAPSHOT`

This is a workflow-engine adapter and should not be part of the provider-neutral embedding service boundary.

### Default-provider coupling

Both `EmbeddingModuleConfig` and `EmbeddingConfigRuntime` default the provider name to `aqli`. This is product-default coupling even though the service can select other providers and tests explicitly use built-in providers.

Do not mechanically change the default to `hash`: the configured default model is `Qwen/Qwen2.5-0.5B-Instruct`, and changing defaults can affect embedding quality, dimensions and compatibility with persisted vectors.

## Dependency-boundary assessment

| Concern | Current state | Assessment |
|---|---|---|
| Embedding service/API | Provider-neutral source | Suitable for generic Framework capability |
| Built-in deterministic providers | No backend imports | Suitable baseline/offline providers; document quality limits |
| AQLI provider | AQLI-specific types | Belongs in optional AQLI adapter |
| Gamelan executor | Gamelan-specific task/executor types | Belongs in optional Gamelan adapter |
| Maven dependencies | AQLI/Gamelan ordinary compile dependencies | Generic artifact currently resolves through both producers |
| Default provider | AQLI | Runtime default is not backend-neutral |
| Existing tests | Core tests use built-in providers | Basis for backend-free core suite |

## Recommended target boundary

1. **Embedding core:** provider SPI, request/response, registry, service, config, tenant strategies, cache, batch pipeline and backend-neutral built-in providers. No AQLI or Gamelan imports/dependencies.
2. **AQLI provider adapter:** owns `AqliEmbeddingProvider` and AQLI SDK dependencies.
3. **Gamelan executor adapter:** owns `EmbeddingNodeExecutor` and Gamelan executor/engine dependencies.

Keep the existing `andalus-embedding` coordinate as a compatibility entry point during migration. Choose its exact compatibility packaging only after inspecting downstream consumers and verifying classpath/binary compatibility. Do not silently change artifact contents or remove public class names. The Andalus-owned `EmbeddingNodeProvider` uses Andalus plugin SPI and should remain with the generic plugin boundary unless consumer evidence says otherwise.

## Required validation before extraction

- [ ] Search all source/build files for imports and references to every public embedding type and both backend integration classes.
- [ ] Inspect all Maven modules and the generated effective POM/dependency tree; verify all consumers of `andalus-embedding`.
- [ ] Identify external consumers and direct-JAR/non-Maven usage.
- [ ] Verify producer coordinates and published AQLI/Gamelan versions; current Gamelan `1.0.0-SNAPSHOT` declarations differ from inspected Gamelan root/Wayang baseline `0.1.1`.
- [ ] Add core-only tests proving the core compiles/runs without AQLI or Gamelan on its classpath.
- [ ] Add adapter tests against exact supported producer artifacts.
- [ ] Build the complete reactor and Wayang against published artifacts from a clean Maven repository.
- [ ] Verify CDI discovery with no adapter, each adapter independently, and both installed.
- [ ] Verify old source and binary compatibility before changing old artifact packaging/class contents.

## Decision for this change

Do not move classes or change POM dependencies in this review. The module has public classes, CDI discovery behavior and a compatibility surface; extraction without complete consumer and binary-compatibility evidence would be premature. Record the boundary first, then perform an additive adapter extraction with compatibility coverage.


## Consumer inventory update — 2026-12-27

**Evidence level:** Focused source/POM inspection. This is a confirmed minimum consumer map, not yet an exhaustive repository-wide import index. GitHub code-search requests returned no indexed matches, so absence of a search result is not treated as proof that no consumer exists.

### Confirmed direct artifact consumers

| Consumer module | POM edge | Source evidence | Compatibility implication |
|---|---|---|---|
| `framework/andalus-knowledge` | Direct dependency on `andalus-embedding` | `knowledge/vector/VectorKnowledgeSource.java` imports `EmbeddingProvider`, accepts it in its protected constructor, and calls `embedAll`. | `EmbeddingProvider` is part of an internal cross-module extension contract. Keep its package and method signature stable during extraction. |
| `runtime/andalus-rag-runtime` | Direct dependency on `andalus-embedding` | `rag/runtime/embedder/EmbeddingServiceRagEmbedder.java` imports `EmbeddingRequest`, `EmbeddingResponse`, and `EmbeddingService`; it calls `embedForTenant` and awaits the Mutiny result. | Preserve these public types and behavior, or provide a compatibility bridge before changing the dependency. |
| `runtime/andalus-memory-runtime` | Direct dependency on `andalus-embedding` | Inspected memory sources define and use a separate `tech.kayys.andalus.memory.spi.EmbeddingService`, with local TF-IDF and OpenAI implementations. No use of the newer embedding package was established in the inspected files. | Treat the POM edge as unresolved/possibly stale; do not remove it until the complete source and test import scan confirms it is unused. |
| `runtime/andalus-runtime-core` | Direct dependency appears in its POM | No corresponding main-source usage was established in this focused inspection. The POM contains comments describing AQLI SPI dependencies as removed because they were not used by source, but this does not itself prove the embedding dependency is unused. | Verify all main/test sources and effective dependency paths before changing or deleting this edge. |

### Additional boundary evidence

- `framework/andalus-embedding` contains distinct Java service registrations: the Andalus `NodeProvider`, the legacy Gamelan `NodeExecutor` descriptor, and the current Gamelan SDK `WorkflowExecutor` contract. Keep both Gamelan descriptors and test discovery through the current SDK interface.
- `AqliEmbeddingProvider` is the only inspected source class that imports AQLI embedding SDK/SPI types.
- `EmbeddingNodeExecutor` is the inspected Gamelan-specific class currently packaged in the generic embedding artifact. Its service registration means extraction must test actual discovery, not only compilation.
- `runtime/andalus-backend-gamelan` is already a separate Gamelan adapter module. It is not evidence that the embedding executor is already separated; the embedding module still declares its own Gamelan compile dependencies.

### Current disposition

1. Confirmed consumers: `andalus-knowledge` and `andalus-rag-runtime`.
2. POM-only candidates requiring source/test confirmation: `andalus-memory-runtime` and `andalus-runtime-core`.
3. External consumers of `andalus-embedding`: not established. The existing Wayang inventory confirms Andalus engine/plugin consumers, not an embedding artifact dependency.
4. Direct-JAR/non-Maven consumers: not established.
5. Full binary-compatibility inventory: still open; no public class or package has been moved.

### Extraction constraint

The safest next implementation is not to move `EmbeddingProvider`, `EmbeddingService`, request/response, or the node-provider API yet. First establish the complete class-level reference map and public API signatures. Then extract the AQLI provider and Gamelan executor additively into separate adapter modules while retaining a compatibility artifact/registration path. The existing `andalus-embedding` coordinate must not silently lose classes or service registrations.

## Producer publication and version-line evidence — 2026-12-28

The provider/executor split must not proceed on the assumption that upstream artifacts are remotely available or version-compatible.

### AQLI producer evidence

- AQLI is a Gradle root build with group tech.kayys.aqli and version 0.1.0-SNAPSHOT.
- The embedding dependencies map to Gradle projects :sdk:aqli-sdk, :sdk:aqli-sdk-core and :spi:aqli-spi-inference.
- Root Gradle publication creates Maven publications from Java components but configures only mavenLocal() as a publication repository.
- The inspected workflow inventory contains a CLI release workflow, not an artifact publication workflow. No AQLI GitHub Release was listed at inspection time.

Remote package availability and generated Maven metadata remain unverified. A local publication is not sufficient for CI or external consumers.

### Gamelan producer evidence

- Maven root/child POMs declare 0.1.1 and root Maven distribution management points to the Gamelan GitHub Packages repository.
- Gradle root defaults to 0.1.0; its GitHub Actions Gradle publisher defaults to 1.0.0-SNAPSHOT on main.
- Andalus uses 1.0.0-SNAPSHOT; Wayang uses 0.1.1.
- Maven modules inspected for the embedding adapter inherit 0.1.1. Exact parity of the Gradle-published artifacts with Maven module POMs has not been established.

### Migration rule

Do not change the existing AQLI/Gamelan dependency versions, remove dependencies, or extract adapters until the exact producer publication paths, package versions, generated POMs and clean-consumer resolution are verified. Keep the distinction between source configuration, package existence, dependency resolution and successful runtime compatibility explicit.
