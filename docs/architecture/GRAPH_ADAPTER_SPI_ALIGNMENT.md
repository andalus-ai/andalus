# Graph adapter alignment with the Framework SPI

**Status:** implementation PR; build validation pending  
**Date:** 2026-12-25

## Finding

The canonical graph contract already exists in `framework/andalus-graph`. It defines `GraphStore`, `Node`, `Relationship`, `GraphStatistics`, `GraphQuery` and the shared `AbstractGraphStore` base.

The in-memory and Neo4j adapters under `modules/graph` import `tech.kayys.andalus.graph.*` and extend `AbstractGraphStore`, but their POMs referenced `tech.kayys.andalus:andalus-graph-core`. No producer POM for that artifact exists in the repository, and the report-only Maven dependency tree warned that its POM was missing.

The workflow runtime also imports `GraphStore`, `Node` and `Relationship` from the same Framework package while declaring the same missing `andalus-graph-core` artifact for optional graph telemetry.

## Decision and implementation

Use `tech.kayys.andalus:andalus-graph` as the single dependency coordinate for these consumers:

- Replace the graph aggregator's dependency-management entry for `andalus-graph-core:1.0.0-SNAPSHOT` with `andalus-graph:${project.version}`.
- Align the in-memory adapter POM with `andalus-graph:${project.version}`.
- Align the Neo4j adapter POM with `andalus-graph`, inheriting its version from the aggregator's dependency management.
- Align the workflow runtime's graph telemetry dependency with `andalus-graph:${project.version}`.

This changes only internal dependency wiring. It does not rename or remove modules, change Java APIs, delete compatibility code, or create a second graph contract.

## Validation

CI adds a targeted Framework + graph-adapter test before external AQLI/Gamelan bootstrap:

```bash
./mvnw -B -ntp -Pci -pl modules/graph -am test -q
```

This specifically exercises the Framework graph SPI and its in-memory/Neo4j adapters without requiring the unrelated AQLI bootstrap. The workflow runtime POM change is additionally covered by the full root reactor once external dependency bootstraps pass.

## Follow-up

- Confirm no remaining POM references to `andalus-graph-core`.
- Run the targeted graph build and the full Framework + Runtime reactor.
- Review the Framework graph module's Quarkus dependency separately; the current alignment does not claim that its contract surface is fully deployment-neutral.


The same source inspection showed that the Framework graph module's Java types use only JDK classes, while its POM pulled in Quarkus Arc, Jackson Databind and the Jandex plugin. Those runtime/indexing dependencies were removed from the Framework graph contract module. Quarkus/Jandex remain with the concrete in-memory/Neo4j adapter modules where runtime discovery belongs. This keeps the contract artifact usable without inheriting a Quarkus platform dependency.
