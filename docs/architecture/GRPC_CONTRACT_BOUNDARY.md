# gRPC contract and server boundary

**Status:** architecture decision and migration plan; no protobuf or artifact move has been performed.

## Decision

Treat the protobuf schema as a separately governed compatibility surface, but do not split it out of `andalus-api-grpc` until an independent generation and publication path is proven in the Maven reactor.

The target separation is:

- **gRPC contract artifact**: owns versioned `.proto` sources and generated protobuf/gRPC Java types. It must not depend on Quarkus server, CDI, persistence, orchestration, project, knowledge, memory, or AQLI runtime modules.
- **`andalus-api-grpc` server adapter**: owns Quarkus server bootstrap, CDI registration, service implementations, authorization, request validation, mapping, and runtime integration. It depends on the contract artifact and the minimum Framework/runtime APIs required by its implementations.
- **External clients**: depend on the contract artifact (or a future thin client SDK), not on the deployable server adapter.

This is a boundary separation, not a reason to move transport-neutral domain contracts into the protobuf module. Framework remains the owner of transport-neutral contracts; protobuf is an external wire representation.

## Evidence from the current repository

- The root Maven reactor currently includes `api/andalus-api-grpc` directly.
- The root POM imports Quarkus BOM `3.32.2`; `andalus-api-grpc` uses the Quarkus Maven plugin and declares `quarkus-grpc`. The schema is under `src/main/proto`.
- The Quarkus `3.32.2` upstream parent manages gRPC `1.79.0` and Protobuf `4.33.2`. The isolated proof now pins those same versions rather than its earlier experimental `1.72.0` / `4.30.2` pair.
- `andalus_api.proto` currently declares package `andalus.api`, Java package `tech.kayys.andalus.api.grpc`, `java_multiple_files = true`, and outer class `AndalusApiProto`.
- The Java server implementation `AndalusCodeService` extends generated `CodeServiceGrpc.CodeServiceImplBase`. Other service implementations similarly consume generated types. The generated Java package is therefore part of the current source compatibility surface.
- The current proto combines project/session, code streaming, SDK/provider/model, platform catalog/status, knowledge/evidence, knowledge graph, memory visualization, and operator services in one schema file.
- The current `CodeService` and `CodeRequest`/`CodeChunk` messages are coding-oriented. That is a product-boundary concern in a neutral runtime, but deleting or renaming them in place would be an incompatible wire change.

## Target module shape

The exact artifactId and directory should be finalized only after validating publication coordinates and consumer needs. Candidate layout:

```text
api/
  andalus-grpc-contract/
    src/main/proto/
      andalus_api.proto
    pom.xml
  andalus-api-grpc/
    src/main/java/                 # Quarkus service implementations
    src/main/resources/             # Quarkus configuration
    pom.xml                         # depends on contract artifact
```

The contract module should generate and package both protobuf message classes and gRPC service descriptors/stubs. It should expose only the runtime libraries required by generated classes (protobuf and gRPC API/stub dependencies), not Quarkus server runtime or application implementation dependencies.

Do not assume that moving the `.proto` directory alone creates a consumable contract artifact. The generation plugin, generated-source lifecycle, dependency scopes, publication metadata, and reactor order must all be explicit.

## Migration sequence

1. **Baseline the existing wire API.** Capture the current descriptor set (including imports) and record package/service/method/message/field-number inventory from the checked-in proto. Store a reviewed baseline in version control.
2. **Prove generation independently.** Add a small isolated Maven proof or profile that generates the existing schema into a standalone artifact without the Quarkus server adapter. Pin compiler/plugin versions and make generation reproducible. Do not change production consumers in this step.
3. **Verify generated type compatibility.** Compare generated Java package/class names and service base class names before and after the proof. Verify that existing server implementations compile against the contract artifact unchanged.
4. **Extract the contract module.** Move the schema and generation ownership together; add the module to the root reactor before the server adapter; make `andalus-api-grpc` consume the generated artifact. Remove only duplicate schema/code generation from the server module.
5. **Add wire-compatibility CI.** Compare the candidate descriptor against the reviewed baseline. At minimum, reject removed or renumbered fields, reused field numbers, incompatible field-type/cardinality changes, removed RPC methods/services, and package/service identity changes. Prefer a pinned Buf breaking-change check if its policy and CI environment are adopted; otherwise use a deterministic descriptor-based checker. A text diff alone is insufficient.
6. **Validate publication and consumer use.** Build/install the contract artifact in the reactor, package it, then compile a small external-client fixture against the published/local artifact. Verify the server module and any downstream SDK/client compile without depending on server implementation artifacts.
7. **Version deliberately.** Keep wire-compatible additions additive. For breaking wire changes, publish a new major contract version or a new package/service namespace and document a migration window. Never reuse deleted field numbers; reserve deleted field numbers and names.

## Product-neutrality follow-up

Do not remove the existing `CodeService` in this extraction. First inventory its consumers and determine whether it is actually part of the supported Andalus runtime API. If coding workflows belong to Cifr, introduce a separately versioned Cifr-owned service/package and a migration period; deprecate the legacy service only after client migration is demonstrated. The same ownership review should classify the current SDK/provider/model RPCs and operator/visualization services by actual consumers rather than assuming every current RPC is a stable core surface.

## Acceptance criteria for the extraction PR

- The contract artifact builds without Quarkus server, CDI, database, orchestration, AQLI, or product implementation dependencies.
- The server adapter builds against the artifact and retains its existing RPC implementations.
- Generated Java package/class/service names remain unchanged for the initial extraction.
- Descriptor compatibility check runs in CI against a reviewed baseline.
- A client fixture compiles using only the published contract artifact and its documented runtime dependencies.
- Reactor build, module tests, packaging, and dependency tree are recorded; no test is described as passing unless it ran successfully.

## Current blockers and caution

The earlier transport-boundary PR's CI failed before the Andalus Maven build: the `Publish AQLI SPI & SDK to Maven Local` step failed, and the all-module build was skipped. This is an upstream bootstrap failure, not evidence that the gRPC module itself fails. The extraction must not be declared validated until CI reaches and passes the relevant Maven generation/compile/test steps.

The present Quarkus plugin setup is sufficient evidence that code generation is currently tied to the server module's build. It is not sufficient evidence that a standalone contract artifact can be generated or published correctly. That is why generation isolation is a prerequisite, not an optional cleanup.

## Isolated generation proof implementation

An experimental standalone Maven build lives at `api/andalus-grpc-contract-generation-proof`. It points to the existing schema directory rather than copying the `.proto` file, does not inherit the Andalus parent POM, is not included in the production reactor, and declares only protobuf/gRPC Java runtime dependencies plus the code-generation toolchain.

The proof pins Protobuf `4.33.2` and gRPC `1.79.0`, matching the versions managed by Quarkus `3.32.2`. The source of truth is the upstream Quarkus `quarkus-project` parent POM for tag `3.32.2`; see [Quarkus 3.32.2 parent POM](https://github.com/quarkusio/quarkus/blob/3.32.2/pom.xml). These pins must be refreshed whenever the repository's Quarkus platform version changes.

Run it with:

```bash
mvn -B -f api/andalus-grpc-contract-generation-proof/pom.xml clean verify
```

The proof has a dedicated path-filtered GitHub Actions workflow. In addition to independent generation and compilation, the build has smoke tests for the protobuf/Java package identity, outer class, all eight service descriptors, representative RPC streaming shapes, and representative field numbers. The standalone proof now pins protobuf 4.33.2 and gRPC 1.79.0, matching the versions managed by the Quarkus 3.32.2 platform BOM used by the production parent. This aligns the generator/runtime version inputs, but exact generated-source parity still needs to be verified because Quarkus may apply its own generator options and code-generation lifecycle.

These tests guard the generated contract's current source-level identity; they do not establish compatibility against a historical descriptor or prove the existing server implementation compiles against a separately packaged contract artifact.

**Promotion gates:** compare generated Java output and generator options with the current Quarkus build; compile the existing server implementations against the generated artifact; add the contract module to the reactor; validate downstream client consumption; and add descriptor-based breaking-change checks against a reviewed baseline.
The initial isolated workflow passed with the experimental pins. This follow-up aligns the proof with the actual platform-managed versions and reruns generation/compilation. Even with aligned versions, this is not a generated-source equivalence check: Quarkus codegen and the standalone Maven plugin may use different plugin implementations/options.

**Promotion gates:** aligned proof CI green; compare generated Java package/class/service names with current Quarkus output; compile the existing server implementation against the generated artifact; add the contract module to the reactor; validate downstream client consumption.
