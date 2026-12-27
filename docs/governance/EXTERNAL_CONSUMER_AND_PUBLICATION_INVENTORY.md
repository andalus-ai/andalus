# External Consumer and Publication Inventory

**Baseline date:** 2026-12-27  
**Canonical source under review:** `andalus-ai/andalus`  
**Purpose:** Record source-level evidence about first-party product repositories that consume or integrate with Andalus, and identify publication/version risks before changing coordinates or removing legacy packages.

> This is a source-POM inventory, not a resolved Maven dependency graph. It does not prove that the declared artifacts currently resolve, that a package exists in GitHub Packages, or that a product build passes. Revalidate against effective POMs, dependency trees, package metadata and consumer CI before migration decisions.

## Findings

### Wayang

Inspected:
- `andalus-ai/wayang/pom.xml`
- `wayang-adapter-andalus/pom.xml`
- `wayang-adapter-aqli/pom.xml`
- `wayang-adapter-gamelan/pom.xml`

Evidence:
- Wayang uses Maven coordinates `tech.kayys.wayang:wayang-parent:0.0.1`.
- Its root distribution management points to `https://maven.pkg.github.com/andalus-ai/wayang`; Wayang is independently published.
- The root declares `andalus.version=0.0.1` and `gamelan.version=0.1.1`.
- `wayang-adapter-andalus` directly declares `tech.kayys.andalus:andalus-engine` and `tech.kayys.andalus:andalus-plugin-spi`, both using `${andalus.version}`.
- `wayang-adapter-gamelan` directly declares Gamelan `gamelan-engine-spi`, `gamelan-sdk-executor-core`, and `gamelan-sdk-client-core`, using `${gamelan.version}`.
- `wayang-adapter-aqli` was inspected, but its filtered POM content did not show direct AQLI coordinates; it currently declares Wayang RAG and Jackson dependencies in the inspected section.

Implications:
- Wayang is a confirmed external Maven consumer of published Andalus artifacts, not merely a same-reactor module.
- Preserve the existing `tech.kayys.andalus` artifact coordinates and `0.0.1` compatibility until a consumer-tested migration is designed.
- The Gamelan version declared by Wayang (0.1.1) matches the inspected Gamelan root POM baseline, while Andalus' root currently declares `gamelan.version=1.0.0-SNAPSHOT`. This is a version-policy divergence requiring resolution evidence and an explicit compatibility decision; do not normalize it by assumption.

### Gamelan

Inspected:
- `andalus-ai/gamelan/pom.xml`

Evidence:
- Gamelan is an independently versioned Maven build with root coordinates `tech.kayys.gamelan:gamelan-parent:0.1.1`.
- Its distribution management points to `https://maven.pkg.github.com/andalus-ai/gamelan`.
- Its source tree contains distinct framework, runtime, SDK, protocol, plugin and example artifacts.

Implications:
- Gamelan has an independent publication lifecycle and must remain independently consumable.
- Andalus should integrate through narrow Gamelan SPI/SDK artifacts where required; it must not absorb Gamelan's engine/runtime ownership.
- Any change to Gamelan coordinates or version compatibility requires checking Andalus and Wayang consumers together.

### AQLI

Inspected:
- The repository's recursive `main` tree and selected Maven module paths.

Evidence:
- The inspected tree contains Maven submodules under `framework/core`, `quarkus`, `runtime`, and `plugins`, but no root `pom.xml` was present at the inspected path.
- A root Maven publication contract therefore cannot be inferred from this POM-only sample. AQLI's Gradle/root build and publication workflow must be inspected separately before asserting its canonical coordinates or package endpoint.

Implications:
- Treat AQLI as a separately owned optional inference backend.
- Do not infer AQLI's artifact coordinates from Andalus dependency declarations alone; verify its producer build and publication workflow.

### Aljabr

Inspected:
- `andalus-ai/aljabr/plugins/ml/autograd/pom.xml`
- Recursive `main` tree.

Evidence:
- The inspected module declares `tech.kayys.aljabr:aljabr-framework-parent:0.1.0-SNAPSHOT` as its Maven parent and `tech.kayys.aljabr:aljabr-autograd` as its artifact.
- The recursive tree sample showed only this Maven POM; it does not establish the full Aljabr build or publication model.

Implications:
- Aljabr remains independently owned and should not become a mandatory Andalus runtime dependency.
- Its producer build, published artifact set and consumers need a dedicated Gradle/Maven inventory before package migration.

## Andalus-side coupling requiring focused review

Inspected:
- Root `andalus-ai/andalus/pom.xml`
- `framework/pom.xml`
- `framework/andalus-embedding/pom.xml`
- `framework/andalus-runtime-spi/pom.xml`

Evidence:
- The Andalus root publishes to `https://maven.pkg.github.com/andalus-ai/andalus` and declares `gamelan.version=1.0.0-SNAPSHOT`, `aqli.version=0.1.0-SNAPSHOT`, and `andalus-aqli-sdk.version=1.0.0-SNAPSHOT`.
- The Framework aggregator is nested in the unified root reactor and inherits the shared parent/version.
- `framework/andalus-embedding` directly declares Gamelan plugin/executor artifacts and AQLI SDK/SPI artifacts in its POM. This is a concrete source-level coupling in a broadly named embedding module and must be reviewed against the neutral-foundation rule that AQLI/Gamelan remain optional.
- `framework/andalus-runtime-spi` declares dependencies on Andalus core/agent/tool/provider modules; the source POM alone does not establish whether the artifact is a truly narrow SPI or a runtime composition surface.

Implications:
- The generic embedding module is the highest-priority candidate for a dependency-boundary review. First inspect source imports, public signatures, service registration, tests and all consumers; then decide whether optional integration code belongs in separate adapter modules. Do not move or delete code based on POM evidence alone.
- Resolve the root Gamelan 1.0.0-SNAPSHOT declaration against Gamelan's inspected 0.1.1 published-parent baseline and Wayang's 0.1.1 consumer declaration. Determine whether Andalus targets a different unpublished line, a stale version property, or a package that has not yet been published.
- Determine whether `andalus-aqli-sdk` is a real, independently produced artifact or a legacy/unverified coordinate before changing any remaining declarations.

## Migration safety rules

1. Do not change artifact coordinates, group IDs, package endpoints or release versions based only on this inventory.
2. Do not delete or overwrite legacy GitHub Packages versions while any consumer remains unverified.
3. For each consumer, record exact artifact coordinates, version source, repository URL, release profile, and CI build evidence.
4. Verify producer artifacts from a clean checkout and clean Maven repository; then build each consumer against the intended published artifacts.
5. Keep Gamelan and AQLI optional at the Andalus foundation boundary. Product-owned adapters may depend on them explicitly.
6. Preserve independent Gamelan, AQLI, Aljabr and Wayang release lifecycles.

## Next verification work

- [ ] Inspect AQLI and Aljabr root build systems and publication workflows.
- [ ] Inventory all direct Andalus artifact dependencies across Wayang, AQLI, Gamelan, Aljabr and other consumers.
- [ ] Compare every consumer version with actual producer tags/releases and package metadata.
- [ ] Inspect the generated reactor effective POM and dependency tree for all modules, especially `andalus-embedding`.
- [ ] Trace source-level use of AQLI/Gamelan from generic Framework modules to identify the minimum safe adapter boundary.
- [ ] Run consumer builds against published artifacts from a clean Maven local repository.
