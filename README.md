# Andalus

> **A modular foundation and runtime for building, composing, governing, and operating intelligent applications.**

Andalus follows the principle **one foundation, multiple independent products**. Products such as Wayang, Aljabr-based applications, enterprise assistants, and future domain-specific systems can reuse the same foundation while owning their own behavior, user experience, and release lifecycle.

## Repository structure

This repository is a modular Maven monorepo. Framework and Runtime are separate architectural layers, not separate repositories or independently bootstrapped builds.

| Path | Responsibility |
|---|---|
| `framework/` | Portable contracts, SPIs, reusable domain-neutral capabilities, and framework-level implementations |
| `runtime/` | Concrete execution, persistence, lifecycle, infrastructure adapters, and operational services |
| `api/` | REST/gRPC interfaces and consumer SDKs |
| `modules/` | Optional capability and integration modules |
| `cli/` | Command-line and terminal applications |
| `docs/` | Architecture decisions, audits, governance, operations, and migration guidance |
| `scripts/` | Repository validation and engineering utilities |

The root `pom.xml` is the single Maven reactor entry point. The nested `framework/pom.xml` remains a logical aggregator and parent for Framework modules; it inherits shared versions and dependency management from the root parent.

## Architecture and ownership

### Framework

Framework modules own reusable, deployment-neutral contracts and capabilities. They must not require a particular application, database, broker, identity provider, model provider, workflow engine, or Quarkus runtime unless a module is explicitly an optional adapter.

### Runtime

Runtime modules own concrete execution and operational behavior: composition roots, CDI/Quarkus wiring, persistence adapters, scheduling, provider registration, deployment integration, and infrastructure-specific implementations.

### Products and extensions

Consuming products own their domain behavior. They may add tools, skills, strategies, policies, workflow integrations, schemas, UI, and product-specific services through explicit extension points. Product-specific behavior must not leak into generic Framework contracts.

### Gamelan and AQLI

Gamelan remains an independently usable workflow engine integrated through explicit adapters. AQLI remains an optional inference execution backend. Neither is mandatory for the minimal Framework or every Andalus deployment.

## Dependency direction

```text
Independent products
       |
       v
Andalus APIs / Runtime / optional modules
       |
       v
Andalus Framework
       |
       v
Java and narrowly scoped portable dependencies

Optional adapters connect Andalus to Gamelan, AQLI,
databases, brokers, model providers, and other infrastructure.
```

Keep the dependency graph acyclic. Framework must not depend on Runtime or product modules. Runtime may depend on Framework. Optional integrations must not become accidental mandatory dependencies of the base platform.

## Build

Requirements:

- Java 25
- Maven Wrapper (use `./mvnw`; do not depend on a locally installed Maven version)

Build the Framework reactor:

```bash
./mvnw -B -ntp -pl framework -am verify
```

Build the complete repository reactor:

```bash
./mvnw -B -ntp -Pci clean verify
```

The complete build may require the separately maintained AQLI and Gamelan artifacts used by optional Runtime integrations. CI bootstraps those external dependencies before running the root reactor. Framework modules themselves are built from this repository and must not be checked out or installed from a second Andalus repository.

The optional `wayang-mcp-compat` Framework profile is for the explicitly documented Wayang compatibility bridge; it is not part of the default portable Framework reactor.

## Engineering principles

- Prefer one canonical owner for each concept. Add an adapter only when it provides a real boundary or alternative implementation.
- Preserve logical module boundaries where they protect portability, dependency direction, or independent extension.
- Do not create modules or abstractions solely to mirror layers or patterns.
- Keep Framework contracts small, typed, versionable, and independent of deployment details.
- Keep security, tenant identity, authorization, and lifecycle guarantees enforced at trust boundaries.
- Treat recovery, replay, retries, cancellation, and side effects as correctness concerns, not merely convenience features.
- Keep optional integrations optional and safe to omit.
- Prefer additive changes. Do not silently remove existing modules, classes, methods, fields, imports, tests, or behavior during cleanup.
- Verify downstream consumers and inspect the complete diff before opening a pull request.

## Documentation

Start with:

- `AGENTS.md` — repository-wide engineering rules.
- `framework/AGENTS.md` and `framework/DEVELOPMENT_GUIDELINES.md` — Framework-specific guidance.
- `docs/architecture/` — architecture decisions and source-backed audits.
- Module-level `README.md` files — ownership, APIs, dependencies, examples, and tests.

