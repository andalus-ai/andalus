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
