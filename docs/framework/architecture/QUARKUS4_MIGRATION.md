# Quarkus 4 compatibility for Framework integrations

## Decision

The Framework build's optional Quarkus integration modules align to Quarkus
**4.0.1** through the root `quarkus.platform.version` property. This is a
compatibility baseline for adapter modules, not a new Framework-wide runtime
requirement.

## Boundary

- Foundational contracts and portable Java modules remain independent of
  Quarkus, CDI, REST, Vert.x and persistence implementations.
- Explicit integration modules may depend on Quarkus where their purpose is
  CDI composition or runtime-specific adapter behavior.
- Consumers of portable artifacts must not be forced to add Quarkus to their
  application dependency graph.
- The Andalus runtime repository owns deployment/server bootstrap and concrete
  runtime wiring. Framework Quarkus modules remain optional adapters, not a
  second application runtime.

## Version policy

- Use Quarkus BOM 4.0.1 for Quarkus extension dependency management.
- Keep any Quarkus Maven plugin version on the same platform version.
- Do not override individual Quarkus-managed versions unless a documented
  compatibility issue requires an explicit, temporary exception.
- The Java 25 compiler release target is unchanged by this platform alignment.

## CI build-tool compatibility

The Framework CI bootstraps the external Gamelan workflow-engine dependency before
building Framework modules. Its Quarkus 4 Gradle plugin requires Gradle 9.6 or
later, so the Gamelan bootstrap step uses Gradle 9.6.0. This is a CI toolchain
requirement for that external source build; it does not change the Framework
Maven/Java contract or impose Gradle on Framework consumers.

## Validation

Validate both categories independently:

1. Plain Java/portable modules using their focused Maven builds and tests.
2. Quarkus adapter modules (including graph, plugin, observability, HITL and
   inference-provider bridge integrations) using the Quarkus 4.0.1 BOM and
   augmentation/test lifecycle.

A successful parent-POM parse or dependency resolution is not sufficient.
Do not declare the migration complete until relevant adapter modules compile,
Quarkus augmentation succeeds, and their tests pass. Do not weaken tests or
make Quarkus mandatory to obtain a green build.

## Migration reference

Follow the official
[Quarkus 4 migration guide](https://github.com/quarkusio/quarkus/wiki/Migration-Guide-4.0).
