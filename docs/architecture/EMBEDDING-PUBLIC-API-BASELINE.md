# Embedding public API baseline: evidence and next gate

## Current result

A preliminary source-level inventory is being added for the public and protected declarations in `framework/andalus-embedding`. It records declaration text, package, source file, line and a best-effort declaration kind.

This inventory is useful for review before extraction, but it is **not** a binary API baseline. It cannot establish JVM descriptors, compiler-generated bridge methods, inherited API, synthetic members, or the ABI of a previously published artifact.

## Confirmed source-level surface

The module currently contains these public-facing type groups (subject to declaration-level review):

- Provider-neutral API and value types: `EmbeddingProvider`, `EmbeddingRequest`, `EmbeddingResponse`, `EmbeddingService`, `EmbeddingException`, `EmbeddingModelSpec`.
- Configuration and tenant routing: `EmbeddingModuleConfig`, `EmbeddingConfigRuntime`, `TenantEmbeddingStrategyRegistry`.
- Batching: `EmbeddingBatchPipeline`.
- Node integration: `EmbeddingNodeProvider`, `EmbeddingNodeTypes`, `EmbeddingSchemas`.
- Provider implementations: AQLI, character n-gram, deterministic hash and TF-IDF hash providers.
- Gamelan integration: `EmbeddingNodeExecutor`.

Package-private implementation details such as `EmbeddingVectorCache` should not be promoted into a public compatibility promise merely because they are in a public package.

## Binary baseline gate

The CI workflow now captures `javap -protected -s -constants` output from the compiled `framework/andalus-embedding/target/classes` after the full Maven reactor verification. The capture records the `javap` version, writes a SHA-256 manifest and fails rather than emitting a partial listing if `javap` cannot inspect any class. The output is uploaded with the existing governance artifact.

This provides a reproducible current-build bytecode inventory, not a historical compatibility comparison.

Before moving any type or changing module packaging:

1. Build `andalus-embedding` from a clean root reactor using the repository's Java 25 / Quarkus 4 toolchain.
2. Preserve the exact resulting JAR and inspect it with `javap -protected -s -constants` (or use japicmp/Revapi against a verified prior release).
3. Establish whether a previously released JAR exists and can be retrieved from the canonical package endpoint; do not assume that a source tree or a mutable SNAPSHOT is a released baseline.
4. Record constructors, public/protected methods, fields, nested types, generic signatures, annotations and service descriptors.
5. Compare the compiled output after each additive adapter extraction and test both source and binary consumers.

## Current evidence boundary

- The source inventory does not prove that a clean build succeeds.
- No released JAR or compiled class output has yet been verified as the historical comparison baseline.
- Existing `NodeProvider` and legacy Gamelan `NodeExecutor` service descriptors remain compatibility-sensitive. The current Gamelan SDK `WorkflowExecutor` descriptor must also be tested.
- No dependency, class, package, service descriptor or artifact coordinate is changed by this inventory work.

## Decision

Do not begin adapter extraction based only on source-level declaration counts. Keep the current `tech.kayys.andalus:andalus-embedding` artifact and its public packages intact until the bytecode baseline and consumer build matrix are available.
