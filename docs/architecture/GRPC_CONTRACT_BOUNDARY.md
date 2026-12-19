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
- The root POM imports Quarkus BOM `4.0.2`; `andalus-api-grpc` uses the Quarkus Maven plugin and declares `quarkus-grpc`. The schema is under `src/main/proto`.
- The Quarkus `4.0.2` upstream parent manages gRPC `1.81.0` and Protobuf `4.35.1`. The isolated proof now pins those same versions.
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

The initial transport-boundary CI run did fail before the Andalus Maven build because the AQLI SPI/SDK publication step pulled in an optional LiteRT runtime dependency. That bootstrap issue was corrected by [PR #340](https://github.com/andalus-ai/andalus/pull/340): the AQLI SPI/SDK publication job passed in the PR validation run. The full build then reached Maven compilation and failed in `andalus-api-grpc` on unresolved legacy platform/command/workbench facade imports in `AndalusGrpcService`. The PR run (`50429025967`) and post-merge main run (`50429597992`) show the same compiler failure. This is a source/dependency ownership mismatch, not evidence of a Quarkus 4 gRPC API incompatibility. The extraction must not be declared validated until the unresolved application facade boundary is migrated and the relevant Maven generation/compile/test steps pass.

The present Quarkus plugin setup is sufficient evidence that code generation is currently tied to the server module's build. It is not sufficient evidence that a standalone contract artifact can be generated or published correctly. That is why generation isolation is a prerequisite, not an optional cleanup.

## Isolated generation proof implementation

The repository now has an experimental standalone Maven build at `api/andalus-grpc-contract-generation-proof`. It points to the existing schema directory rather than copying the `.proto` file, does not inherit the Andalus parent POM, is not included in the production reactor, and declares only protobuf/gRPC Java runtime dependencies plus the code-generation toolchain.

Run it with:

```bash
mvn -B -f api/andalus-grpc-contract-generation-proof/pom.xml clean verify
```

A path-filtered GitHub Actions workflow runs this command when the schema or proof changes. This is a deliberately narrow first experiment: it checks independent generation and compilation, not server compatibility or production dependency alignment. The pinned protobuf/gRPC versions were aligned to the Quarkus 4.0.1 baseline (`4.35.1` / `1.81.0`). Revalidate the versions against Quarkus 4.0.2 before promoting the proof, and repeat that check on every platform upgrade.

**Promotion gates remain:** CI green; compare generated Java class/package/service names against the current Quarkus-generated output; compile the existing server implementation against the generated artifact; then add the contract module to the reactor and validate downstream client consumption.


## Runtime host boundary follow-up (2026-12-18)

The repository also contains a legacy manual launcher, `AndalusServe`, in
`andalus-api-grpc`. It does not implement the Quarkus server-adapter hosting
model described above: it constructs a raw gRPC `ServerBuilder`, starts a
separate JDK `HttpServer`, creates Vert.x directly, and is invoked by the CLI
`serve` command through reflection. It therefore bypasses Quarkus CDI,
Quarkus-managed REST, and the deployment host's normal lifecycle.

This is not merely an alternate bootstrap for the same application. It is a
second server implementation with independent routes, resource ownership,
JSON configuration and shutdown behavior. The launcher also constructs
`GrpcSdkService` with no arguments even though that service requires a
`ModelCatalogReader`. The current source tree does not evidence a production
standalone catalog-source/bootstrap implementation.

Do not silently repair the launcher with an empty catalog or by adding a
Runtime Core dependency to the transport module. Either give standalone mode
an explicit host/bootstrap SPI and integration-tested lifecycle, or deprecate
the launcher and its CLI route in a separately reviewed compatibility change.
Until then, describe Quarkus as the supported server hosting model and treat
the standalone launcher as a known non-buildable legacy path.

The independent launcher imports Jackson 2 and implements REST routes outside
Quarkus. Its JSON behavior, authorization, error mapping, resource lifecycle
and API parity require their own migration and compatibility review; Quarkus
4 BOM alignment alone does not migrate this path.

**Validation:** source-tree and source-file inspection only. This section does
not change runtime behavior or declare either hosting path buildable.


### CI and Framework module recheck (2026-12-19)

The unresolved facade imports are not supplied by the current Framework command module as a build-ready dependency. Although `framework/andalus-command` appears in the Framework repository tree and contains command query/filter/facade source, the default `framework/pom.xml` module list does not include it. Its module POM also declares a parent version that does not match the referenced Framework parent POM and declares no dependencies for its imported legacy `tech.kayys.andalus.client` / `tech.kayys.andalus.workbench` types. The source implementation of `AndalusCommandApi` itself depends on `AndalusAqliSdk` and delegates to its workbench/discovery methods; it is not the host command registry or an independently portable application port.

Accordingly, do not add this orphan module to the reactor or add it as a Runtime API dependency as a compile-only workaround. Resolve the legacy facade's source/artifact ownership and the host-owned command registry contract first. The REST resources and CLI are consumers of the same legacy facade and must be migrated in the same compatibility change as gRPC.

**Validation:** repository tree, POM and source inspection; GitHub Actions run/job/log inspection. No protobuf or REST contract was changed; no production build is claimed to pass.
