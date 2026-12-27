# Dependency ownership review — source-level findings

**Status:** evidence-based first pass; structural extraction is deliberately deferred until module consumers and compatibility requirements are fully mapped.

This review separates module naming from actual dependency direction. CI generates a direct first-party Maven dependency graph. It is not a resolved transitive graph and must be read alongside the Maven dependency-tree artifact.

## Framework

| Module | Initial ownership | Observation | Action |
|---|---|---|---|
| andalus-inference-api | Contract candidate | Its POM currently has no production dependencies on other Framework modules. | Keep as a strong candidate for a stable, provider-neutral API boundary. |
| andalus-execution-api | Contract candidate | Depends on communication and security API modules. | Plausible contract-to-contract dependency; verify package exports and semantic ownership. |
| andalus-runtime-spi | Runtime integration contract | Public signatures consume types from andalus-core, andalus-agent, andalus-tool, plus provider-facing types. | Keep these dependencies while the public signatures require them. Treat it as a higher-level runtime integration SPI, not a minimal foundational SPI. |
| andalus-spi | Shared extension SPI | Mutiny is used directly in public Uni/Multi signatures; andalus-extension supplies public resource/version contracts. Jackson databind and YAML were declared but unused in module source. | Retain Mutiny and andalus-extension; remove unused Jackson/YAML compile dependencies and stale imports. See the focused cleanup PR. |
| andalus-schemas module path | Contract/schema candidate | Its actual artifactId is andalus-client-schemas, not andalus-schemas. | Keep module paths and artifact coordinates distinct in inventories. |

A dependency is justified when a public signature exposes that type. It is unnecessary when it exists only as an unused compile dependency. Module names alone do not establish correct dependency direction.

## Runtime transport modules

### REST

The `api/andalus-api-rest` module is a deployable Quarkus server adapter, not a lightweight client-contract artifact. Its POM directly combines:

- HTTP/JSON and security runtime dependencies (`quarkus-rest-jackson`, `quarkus-security`);
- Framework API contracts and execution/state APIs;
- runtime implementations for knowledge, memory and execution;
- the AQLI SDK.

Its source contains JAX-RS resources, CDI/security integration, mapping/sanitization code, and endpoint-local request/response records. Examples include agent execution and skills, execution lifecycle/recovery, checkpoint, sandbox, knowledge, memory, state and operator resources. There is no independent REST DTO/schema source module in the inspected tree.

**Decision:** keep this module as server composition. Do not extract every endpoint record into a new module merely to make the POM look layered. First identify which HTTP representations are intended as supported external contracts and which are internal implementation details. Where a stable external contract is required, define/version it explicitly (for example OpenAPI plus compatibility checks) rather than exposing arbitrary Java resource records as the SDK contract.

### gRPC

The `api/andalus-api-grpc` module is also a deployable Quarkus server adapter. Its POM combines gRPC server support with orchestration, project, HITL, knowledge and memory runtime dependencies, Framework SPI, security and AQLI SDK.

The module has one large `andalus_api.proto` containing multiple service families and message domains: project/session, code streaming, SDK/provider/model, platform status/catalog, knowledge/evidence, knowledge graph, memory visualization and operator APIs. Java source contains server implementations and mappers, not just generated contract types.

**Decision:** separate the protocol contract artifact from the server adapter only when the build can publish and consume generated protobuf types independently. The likely boundary is a small proto-contract module/artifact (or a separately versioned protocol repository), with `andalus-api-grpc` depending on it and owning Quarkus services. Keep protobuf field numbers, service names, package names and message semantics compatibility-governed. Do not move the proto file yet: the current generated-code and Quarkus plugin setup needs a reactor-level build/test before that structural change.

**Neutrality finding:** `CodeService` / `CodeRequest` / `CodeChunk` are coding-oriented concepts embedded in the otherwise general Andalus protocol. That is a product-boundary warning. Do not silently remove them from the existing proto (wire-breaking); plan a versioned migration or optional service package before moving coding-specific protocol ownership to Cifr.

## Platform REST/gRPC semantic ownership — source audit

The transport dependency history sharpens the current gRPC blocker: REST still declares `andalus-aqli-sdk`, but commit `bae2c2c30a2b52b05b830fc93e940216fc166f32` removed it from the gRPC POM on 2026-12-10 without changing the legacy imports in `AndalusGrpcService`. The AQLI repository source inventory does not contain an `andalus-aqli-sdk` module or declarations for the imported platform/workbench types, so the old artifact's actual ownership remains unverified. Do not re-add it as an assumed fix.

The Framework `andalus-command` orphan predates the rename: the prior `wayang-command` POM had the same parent mismatch and was already omitted from the Framework reactor module list at the 2026-09-20 parent commit. Treat this as longstanding stale module metadata/source, not a newly introduced rename regression.

The Framework A2UI integration has a separate dependency-boundary issue. Its Maven POM declares `tech.kayys.andalus:andalus-aqli-sdk:1.0.0-SNAPSHOT` and imports `tech.kayys.andalus.aqli.sdk` types, but the current AQLI repository builds Gradle SDK modules under `tech.kayys.aqli` (`aqli-sdk-api` / `aqli-sdk-core`, version `0.1.0-SNAPSHOT`). The AQLI source tree does not produce the Andalus-coordinate artifact or declare the A2UI run types. A2UI is also omitted from the default Framework Maven reactor and its parent POM coordinates do not match the relative parent file. Treat this as an unverified, separate integration artifact; do not conflate it with canonical AQLI SDK dependencies or the missing REST/gRPC legacy client/workbench facade.


The focused source audit is recorded in [Platform REST and gRPC API ownership](../architecture/PLATFORM_REST_GRPC_API_OWNERSHIP.md).

The existing `AndalusService` RPC family is mirrored by REST platform and command resources. Both transport families currently delegate to the legacy `AndalusPlatformApi` / `AndalusCommandApi` facade, while the current `andalus-sdk` source exposes a different agent/provider/project/session-oriented API. The four legacy client/command/workbench types imported by the REST/gRPC resources are not declared in the current Runtime source tree.

**Decision:** do not solve the gRPC compile failure by adding a dependency or adapting to unrelated methods in the current SDK. The same migration must address REST. First identify the historical artifact/source that supplied the legacy facade and establish semantic ownership for status/readiness, product catalogs/profiles, SDK-boundary metadata and command discovery. Then implement shared application services/ports and migrate both transports additively.

The neutral Runtime must not become the owner of consuming-product catalogs or product-specific command definitions by default. Command visibility and execution authorization must be enforced by the authoritative registry/application layer. The gRPC schema remains compatibility-sensitive; preserve its current RPC and message identities while this ownership work proceeds.

### Framework command-discovery source finding

The Framework repository contains `framework/andalus-command` with `AndalusCommandApi` and `AndalusCommandDiscoveryService`. The former directly wraps `AndalusAqliSdk`; the latter filters a supplied workbench model/list. The module README instructs host applications to implement the discovery service and expose its result. This is not evidence of an authoritative, tenant-aware command registry SPI or of a runtime registry implementation.

The inspected Framework source tree did not expose declarations for `AndalusAqliSdk` or `WorkbenchCommandQuery`. In addition, the default Framework reactor includes only the `framework` aggregator, and `framework/pom.xml` does not list `andalus-command`; the command module's parent declaration (`andalus-framework-parent:1.0.0-SNAPSHOT`) does not match the parent POM version inherited from the root (`0.0.1`). Its POM declares no dependencies supplying its imported client/workbench types. The Framework README lists the module despite this reactor mismatch. Resolve whether it is an intentionally external legacy artifact or a module that must be restored, then repair its parent/dependency/source closure before reuse. This does not rule out historical/external artifact publication. Keep command definition/registration, authorization and tenant visibility in the host/application registry. Reuse Framework's filtering/schema helpers only for their present scope. If multiple hosts need a portable registry contract, propose it in Framework and pair it with Runtime adapters; do not promote the legacy AQLI facade into a generic contract by assumption.

## Runtime SDK and AQLI coupling

The `api/andalus-sdk` POM directly declares `andalus-aqli-sdk`, while the inspected SDK source tree does not directly import AQLI types. The source currently exposes a facade around Andalus agent, provider, project, session, execution, sandbox and artifact APIs.

This is evidence that the AQLI dependency may be accidental or too broad, but it is not enough to remove it safely: the SDK POM also appears to rely on transitive availability for types such as `AndalusAgent`, `Provider` and `ProjectStore`. Removing AQLI without resolving the full dependency tree and identifying the actual artifact owners could turn an implicit dependency into a compile failure.

**Decision:** do not remove AQLI from the SDK in this documentation-only step. Next, resolve the Maven dependency tree, map every SDK public signature to its owning artifact, add missing direct dependencies if necessary, and then remove AQLI only if it is genuinely unused. If the SDK needs optional local inference, expose that as a separately consumable integration rather than forcing it into a remote/client-only SDK.

Also correct the SDK POM description: it currently claims “no external dependencies,” which is inconsistent with the declared Framework and AQLI dependencies.

## Recommended ownership model

| Artifact | Owns | Must not become |
|---|---|---|
| `andalus-api-rest` | Quarkus HTTP endpoints, auth integration, server-side mapping/composition | A generic REST DTO contract library |
| gRPC protocol contract artifact (future) | Versioned .proto definitions and generated language-neutral protocol types | Quarkus service implementations |
| `andalus-api-grpc` | Quarkus gRPC services, CDI wiring, server adapters and mappers | The only place external clients can obtain generated protocol types |
| `andalus-sdk` | Client-facing Java facade and only the APIs its public signatures require | An implicit AQLI runtime distribution |
| AQLI integration (optional) | Local inference execution integration | A mandatory dependency for all Andalus SDK consumers |

## Immediate governance decisions

1. Do not add a blanket `*-api`/`*-spi` dependency ban. Names alone do not establish correct dependency direction.
2. Preserve the existing targeted Gamelan engine-core exclusion.
3. Keep REST and gRPC server composition in Runtime; publish independent protocol contracts only where external reuse is a real requirement.
4. Treat the monolithic gRPC proto as a versioned wire contract. Any service/domain split must preserve wire compatibility and include generated-code compatibility tests.
5. Review the coding-oriented gRPC service as a product-neutrality issue; migrate additively, never by silently deleting existing RPCs.
6. Resolve SDK's dependency tree and public-signature ownership before removing the direct AQLI SDK dependency.
7. Define minimal-contract rules from package/API classification and actual consumer needs, not module naming alone.

## Evidence and limitations

Inspected directly:
- Runtime root POM and module list;
- REST and gRPC POMs;
- REST resource source and gRPC service/proto source;
- SDK POM and SDK public source classes.

CI additionally generates:
- `first-party-dependency-graph.json` and `first-party-dependency-graph.md`: direct first-party declarations found by scanning Maven POMs;
- `dependency-tree.txt` and `effective-pom.xml`: Maven resolution evidence, where the workflow can resolve dependencies.

The Python graph does not resolve properties, parent dependency management, transitive dependencies, or cross-repository artifacts. It must not be used alone to assert that a module is dependency-free or that a particular version is resolved.

## gRPC contract extraction — source-level follow-up

The current `andalus-api-grpc` POM combines `quarkus-grpc`, Quarkus security, the Quarkus Maven code-generation plugin, and application implementation dependencies (orchestration, project, HITL, knowledge, memory, and AQLI SDK). Its `src/main/proto/andalus_api.proto` is compiled as part of that server module's Quarkus build. Server classes such as `AndalusCodeService` extend generated service implementation bases directly.

This confirms that the current module is a deployable server composition, not a standalone client contract artifact. It does **not** prove that simply moving the proto file will produce an independently consumable artifact.

Decision and staged extraction criteria are documented in [gRPC contract and server boundary](../architecture/GRPC_CONTRACT_BOUNDARY.md). In summary:

- Keep the current server module intact while proving standalone protobuf/gRPC code generation.
- Extract schema and generated types together into a contract artifact only after reactor, publication, and client-fixture validation.
- Preserve current Java package/class names and wire service/message/field identities for the initial extraction.
- Add descriptor-based compatibility CI against a reviewed baseline; do not rely on text diffs.
- Keep the coding-oriented `CodeService` for compatibility during extraction. Assess a Cifr-owned replacement separately and migrate additively rather than deleting an existing RPC.

The preceding transport-boundary PR's CI failed at the upstream AQLI SPI/SDK Maven-local bootstrap step, before the Andalus Maven build; the all-module build was skipped. That run therefore provides no pass/fail evidence for gRPC code generation or compilation.
