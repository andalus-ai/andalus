# Quarkus 4 Migration

## Decision

The Andalus runtime build targets the Quarkus **4.0.1** platform through the root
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

The Runtime CI keeps the AQLI/Aljabr bootstrap on its separately validated
Gradle 9.4.0 toolchain. Gamelan's Quarkus 4.0.1 Gradle plugin requires Gradle
9.6 or later, so CI switches to Gradle 9.6.0 specifically before building and
publishing Gamelan artifacts. This isolates the external dependency's plugin
requirement without changing the Framework Maven/Java contract or silently
raising the AQLI toolchain.

## Validation gates

Run in increasing scope after external Framework/AQLI/Gamelan prerequisites are
installed as documented in CI:

```bash
./mvnw -B -ntp -Pci -pl api/andalus-api-grpc -am test
./mvnw -B -ntp -Pci -pl api/andalus-api-rest -am test
./mvnw -B -ntp -Pci -DskipTests=false verify
```

Also validate the isolated gRPC contract generation proof. The Quarkus 4.0.1
upstream BOM manages protobuf/protoc `4.35.1` and gRPC `1.81.0`; the standalone
proof pins those versions explicitly because it intentionally does not import
the Quarkus BOM. Reconcile them again on every platform upgrade.

## Current status

The version bump to 4.0.1 is the first migration increment. Source/configuration
compatibility and full reactor verification remain pending until CI completes.
Record each migration fix and test result in the pull request; do not suppress
failing tests or silently exclude modules.
