# Dependency ownership review — initial findings

**Status:** evidence-based first pass; review required before enforcement.

This review separates module naming from actual dependency direction. CI generates a direct first-party Maven dependency graph. It is intentionally not a resolved transitive graph and must be read alongside the Maven dependency-tree artifact.

## Framework

| Module | Initial ownership | Observation | Action |
|---|---|---|---|
| andalus-inference-api | Contract candidate | Its POM currently has no production dependencies on other Framework modules. | Keep as a strong candidate for a stable, provider-neutral API boundary. |
| andalus-execution-api | Contract candidate | Depends on communication and security API modules. | Plausible contract-to-contract dependency; verify package exports and semantic ownership. |
| andalus-runtime-spi | Review required | Its POM depends on andalus-core, andalus-agent, andalus-tool, andalus-provider. This is wider than a low-level, implementation-independent SPI boundary. | Identify actual provider extension points; extract only minimal interfaces/value types into a lower-level contract module if usage confirms the need. |
| andalus-spi | Review required | Depends on andalus-extension, Mutiny, Jackson databind, and YAML. The dependency direction and runtime/library weight deserve scrutiny for a generic SPI. | Inspect public signatures and consumers; separate serialization/reactive adapters from minimal SPI contracts where beneficial. |
| andalus-schemas module path | Contract/schema candidate | Its actual artifactId is andalus-client-schemas, not andalus-schemas. | Keep module paths and artifact coordinates distinct in inventories; correct the provisional API manifest. |

The concern is not that these dependencies are necessarily invalid. It is that the word SPI currently suggests a narrower dependency promise than the POM expresses. Public contract modules should avoid forcing consumers to pull broad orchestration, provider, or serialization implementations unless those dependencies are genuinely part of the contract.

## Runtime

| Module | Initial ownership | Observation | Action |
|---|---|---|---|
| andalus-sdk | Client SDK candidate | Depends on andalus-spi, andalus-core, execution/state APIs, and AQLI SDK. | Verify whether AQLI SDK belongs in the base SDK or an optional inference extension. |
| andalus-api-rest | Server transport/composition adapter | Depends on Framework API/core modules, knowledge/memory runtime modules, and andalus-runtime-core. | Keep server composition separate from transport DTO/schema contracts; do not present the deployable adapter as a lightweight client contract. |
| andalus-api-grpc | Server transport/composition adapter | Depends on orchestration, project, HITL, knowledge/memory and runtime-facing Framework modules. | Isolate protobuf/service contracts from the server assembly if external clients need a stable contract artifact. |
| runtime/* | Runtime implementation | Runtime services and backend adapters are expected to depend on Framework contracts and concrete infrastructure. | Map each implementation module to the minimal Framework contract set it implements or consumes. |
| modules/* | Feature integration | Product-neutral feature capabilities may have different deployment and dependency needs. | Classify as feature adapters/extensions, not automatically as public APIs. |

## Immediate governance decisions

1. Do not add a blanket *-api/*-spi dependency ban. Names alone do not establish correct dependency direction.
2. Preserve the existing targeted Gamelan engine-core exclusion.
3. Review direct Framework dependencies of Runtime transport modules separately from the public transport schema surface.
4. Decide whether the base Runtime SDK should require AQLI SDK or expose it as an optional integration.
5. Define minimal-contract rules from package/API classification and actual consumer needs, not module naming alone.
6. Revisit this review after M0 module ownership and transitive dependency findings are available.

## Evidence and limitations

The POMs cited above were inspected directly. CI additionally generates:
- first-party-dependency-graph.json and first-party-dependency-graph.md: direct first-party declarations found by scanning Maven POMs;
- dependency-tree.txt and effective-pom.xml: Maven resolution evidence, where the workflow can resolve dependencies.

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
