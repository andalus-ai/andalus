# Quarkus 4 Migration

## Decision

The Andalus runtime build targets the Quarkus **4.0.2** platform through the root
`quarkus.platform.version` property. The Quarkus BOM and Quarkus Maven plugin
must use the same platform version.

This is a runtime-platform migration. `andalus-framework` remains framework-neutral:
do not introduce Quarkus dependencies or Quarkus-specific contracts there.

## Scope

- Root Maven platform BOM: `io.quarkus.platform:quarkus-bom`.
- Quarkus Maven plugin: `io.quarkus.platform:quarkus-maven-plugin`.
- Quarkus extensions declared by runtime/API modules, including gRPC and security.
- Quarkus build-time augmentation, CDI/ArC discovery, configuration, REST and
  gRPC integration, tests, packaging and native-image compatibility.
- CI toolchain and supported Java baseline.

## Migration rules

1. Keep the BOM and `quarkus-maven-plugin` on the exact same Quarkus version.
   Do not independently pin Quarkus extension versions managed by the BOM.
2. Do not upgrade Vert.x, Hibernate, Jackson, REST, gRPC or other platform
   components independently to work around a Quarkus 4 compilation error.
   First follow the Quarkus 4 migration guide and the version managed by the BOM.
3. Treat Quarkus 4 as a major compatibility boundary. Review source and config
   changes against the official [Quarkus 4 migration guide](https://github.com/quarkusio/quarkus/wiki/Migration-Guide-4.0).
4. Keep Framework contracts independent of Quarkus. CDI, server bootstrap,
   transport implementations and deployment wiring remain in the runtime.
5. Do not change the Java release target merely because the Quarkus platform
   changes. Validate the repository's Java 25 toolchain explicitly.
6. Do not declare the migration complete from a successful dependency-resolution
   or gRPC code-generation job alone. Build the affected Quarkus modules and run
   their tests.

## CI build-tool compatibility

The Runtime CI currently uses Gradle 9.6.0 for the AQLI/Aljabr and Gamelan
bootstrap builds. Gamelan's Quarkus 4 Gradle plugin requires Gradle 9.6 or
later. Keep the shared CI toolchain explicit and validate the external builds
when changing it; this does not change the Framework Maven/Java contract.

## Validation gates

Run in increasing scope after external Framework/AQLI/Gamelan prerequisites are
installed as documented in CI:

```bash
./mvnw -B -ntp -Pci -pl api/andalus-api-grpc -am test
./mvnw -B -ntp -Pci -pl api/andalus-api-rest -am test
./mvnw -B -ntp -Pci -DskipTests=false verify
```

Also validate the isolated gRPC contract generation proof. It intentionally
does not import the Quarkus BOM and therefore pins protobuf/protoc and gRPC
versions explicitly. Reconcile those pins against the Quarkus 4.0.2 platform
and the gRPC extension on every platform upgrade; do not assume that the
standalone proof's pins are automatically aligned.

## Current status

The root platform BOM is 4.0.2, and the CLI nested BOM now uses `${quarkus.platform.version}` (merged in PR #317). This is version alignment only; it does not establish source compatibility.

The latest main-branch CI run inspected on 2026-12-18 (run `50195618780`, commit `87bab1494bff0f30cb6db526e730a72b9e8f30eb`) fails during `Build and Test (all modules)` in `api/andalus-api-grpc`, before Quarkus runtime compatibility can be evaluated. The concrete compiler failures are:

- `AndalusGrpcService` still imports and invokes the removed `tech.kayys.andalus.client` facade (`AndalusClient`, `AndalusPlatformApi`, `AndalusCommandApi`, and `WorkbenchCommandQuery`). The current `api/andalus-sdk` exposes a different `tech.kayys.andalus.sdk.client.AndalusClient` API; it is not a drop-in replacement.
- `AndalusServe` constructs `GrpcSdkService` with no arguments, but the current service requires a `ModelCatalogReader`.

These are existing API ownership/composition defects, not Quarkus 4 migration errors. Follow `PLATFORM_REST_GRPC_API_OWNERSHIP.md` to resolve the transport-neutral application ports and host-owned registries. Do not restore a legacy dependency, add synthetic implementations, or remove RPCs merely to make compilation pass.

An earlier PR #317 validation also stopped in the external Framework bootstrap at `DefaultPluginLifecycleManagerTest.java:76`: a checked-exception call is used inside an `assertThrows` lambda. That is a separate Framework test-compilation blocker. The Runtime workflow must pass its prerequisite bootstraps before the Quarkus 4 module gates can be considered exercised.

Record each migration fix and test result in the pull request; do not suppress failing tests or silently exclude modules.


## December 2026 alignment findings

- The root `pom.xml` sets `quarkus.platform.version=4.0.2`, and the CI toolchain uses Java 25.
- `cli/andalus-cli/pom.xml` had its own `quarkus-bom:3.13.0` import. This child BOM takes precedence for the CLI dependency-management context and could mix Quarkus 3.13-managed artifacts with the Quarkus 4 root platform. The fix is to reference the shared `${quarkus.platform.version}` property rather than hard-code a second platform version.
- `api/andalus-api-grpc` and `runtime/andalus-agent-runner` declare the Quarkus Maven plugin using `${quarkus.platform.version}`; keep that invariant when adding executable modules.
- `runtime/andalus-agent-runner` and the legacy `runtime/andalus-runtime` POM declare parent version `1.0.0-SNAPSHOT`, while the checked-in root parent is `0.0.1`. They are not part of the root reactor as currently configured. Resolve their parent/reactor status separately before claiming those standalone artifacts are migrated or buildable.
- `runtime/andalus-runtime-core` directly consumes Vert.x 5-sensitive APIs (Vert.x Web Client and Mutiny Vert.x Web Client) under the Quarkus BOM. Quarkus 4 moves to Vert.x 5; compile and integration-test this module against the BOM-managed versions rather than overriding Vert.x independently.
- Quarkus 4 also moves to Jackson 3 and Hibernate ORM 8, and changes the gRPC stack. Audit direct/transitive Jackson usage, Hibernate/Panache mappings, REST serialization, gRPC service implementations, and native-image behavior as explicit migration gates.

The 4.0.2 version alignment is not by itself proof of a completed Quarkus 4 migration. Completion requires successful CI for the REST, gRPC, Runtime Core, executable runner (once its parent/reactor is repaired), CLI, and the full supported reactor, plus tests for persistence, serialization, transport, and packaging.
