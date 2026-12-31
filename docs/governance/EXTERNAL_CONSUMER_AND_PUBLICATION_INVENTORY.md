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
- The Andalus root POM inspected on 2027-01-01 is version `0.1.3-SNAPSHOT`, publishes release and snapshot artifacts to `https://maven.pkg.github.com/bhangun/andalus`, and declares `gamelan.version=1.0.0-SNAPSHOT`, `aqli.version=0.1.0-SNAPSHOT`, and `andalus-aqli-sdk.version=1.0.0-SNAPSHOT`. It sets Java release 25 and Quarkus platform 4.0.2.1. These are source-POM declarations, not resolved dependency or build evidence.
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

## Producer publication verification — 2026-12-28

### AQLI

- The AQLI root is a Gradle build (rootProject.name = "aqli-engine"); the inspected root has no Maven aggregator POM.
- Root Gradle configuration sets group tech.kayys.aqli and version 0.1.0-SNAPSHOT through aqliVersion.
- The inspected Gradle projects correspond to the Maven coordinates consumed by Andalus: sdk:aqli-sdk, sdk:aqli-sdk-core, and spi:aqli-spi-inference.
- Root build logic applies maven-publish and creates a MavenPublication from each Java component, but its configured publication repository is mavenLocal() only.
- The inspected AQLI workflow inventory contains aqli-cli-release.yml, which builds/releases CLI distributions; no checked-in Maven/GitHub Packages publication workflow was found in that inventory. The GitHub Releases API returned no AQLI releases at inspection time.

**Assessment:** the AQLI coordinates and version are declared by a Gradle build, but remote Maven publication is not established by the inspected configuration. A local build can populate a developer's ~/.m2; that does not prove the coordinates are available to clean CI or external consumers. Do not claim AQLI dependencies are remotely consumable until a producer publication workflow/package or another authoritative publication path is demonstrated.

### Gamelan

The inspected source exposes three competing version defaults/lines:

| Source | Version | Meaning |
|---|---:|---|
| Maven root and Maven child parent | 0.1.1 | Declared Maven project line; root POM configures GitHub Packages distribution management. |
| Gradle root default | 0.1.0 | Used when gamelan.version is not supplied. |
| Gradle GitHub Actions publisher default | 1.0.0-SNAPSHOT | The main-branch publisher explicitly passes this value unless manually overridden. |

Andalus currently sets gamelan.version=1.0.0-SNAPSHOT, while Wayang sets gamelan.version=0.1.1. The Gamelan Maven modules inspected (gamelan-engine-spi, gamelan-plugin-spi, gamelan-sdk-executor-core) inherit the Maven parent version 0.1.1; the Gradle publisher is a separate publication path and its exact published module metadata/classpath parity has not been established here.

**Assessment:** Andalus currently appears to target the Gradle publication line while Wayang targets the Maven line. This may be intentional, but it is not yet a proven compatibility contract. Do not unify or change the version property until both producer publication paths and their consumer builds are validated from clean repositories.

### Evidence limits and next action

- This is source/configuration evidence, not proof that any particular package version currently exists in GitHub Packages.
- No clean Maven/Gradle consumer resolution was executed.
- No artifact bytecode, POM metadata, checksums, or binary compatibility was inspected.
- Next, identify the authoritative publication path for each coordinate, inspect the actual package versions and generated POMs, then build Andalus and Wayang against those exact artifacts from empty local repositories.

## Publication workflow gate review — 2026-12-30

This follow-up inspects producer Gradle publishing blocks and the Gamelan Gradle publisher workflow.

### AQLI producer gate

- The current AQLI root build.gradle.kts applies maven-publish to subprojects and creates a mavenJava publication from each Java component.
- The only repository configured in that publishing block is mavenLocal().
- The current recursive workflow inventory contains the AQLI CLI release, CI, benchmark and support workflows; it does not show a Maven/GitHub Packages publisher.
- The three Andalus-consumed coordinates are Gradle project paths in AQLI settings, but their generated publication artifact IDs and POM dependency metadata still need inspection from actual publication output.

**Conclusion:** AQLI currently has a local Maven publication mechanism in the inspected source. It does not establish remote publication for clean Andalus CI or downstream consumers. Treat those dependencies as unresolved external prerequisites until a remote publication contract is added or another authoritative source is proven. Do not solve this by silently adding AQLI source as a mandatory Andalus composite build; that would couple independent product release lifecycles.

### Gamelan Gradle publisher gate

The current .github/workflows/publish-gradle.yml:

- runs on pushes to main and manual dispatch;
- installs Temurin JDK 25 and Gradle 9.6.0 directly because the repository wrapper JAR is absent;
- defaults the publisher version to 1.0.0-SNAPSHOT, passing it as -Pgamelan.version;
- invokes the publish profile with -x test, explicitly excluding tests from this publication job;
- grants packages: write and supplies the GitHub token to the publishing task.

The root Gradle build fallback version remains 0.1.0, while Maven POMs remain on 0.1.1. The Gradle publisher's explicit override is the active intended version for that workflow, but it does not prove the published module set is equivalent to the Maven artifacts or that packages are available and consumable.

**Conclusion:** publication is configured, but the publication workflow itself is not a test gate. A successful publish run must not be treated as evidence that Gamelan tests passed. Artifact identity and dependency metadata still require package inspection and clean consumer resolution.

### Required release gate improvements

1. AQLI: decide and implement an authoritative remote Maven publication path before treating its artifacts as normal external release dependencies. Publish immutable versioned artifacts and verify generated POMs.
2. Gamelan: keep tests in a required CI workflow independent of publication; make the publisher depend on successful required CI or enforce equivalent branch protection. Do not rely on -x test publication as test evidence.
3. For both producers: capture exact artifact IDs, versions, package URLs, generated POMs and checksums; then resolve from an empty Maven local repository in Andalus and Wayang.
4. Keep all existing coordinates and consumer dependencies unchanged until those gates are met.


## Source repository and Maven package owner clarification — 2026-12-30

The active source repository is `andalus-ai/andalus`, but the current root POM publishes release and snapshot artifacts to `https://maven.pkg.github.com/bhangun/andalus`. The root publisher workflow supplies credentials for Maven server id `github` and invokes `./mvnw deploy`; the root POM supplies the destination. The canonical-publication verifier also expects the `bhangun/andalus` endpoint.

Earlier statements in this inventory that described the current package endpoint as `andalus-ai/andalus` were incorrect. Do not migrate the endpoint until actual package versions, downstream consumers, access permissions, generated POMs and clean-repository resolution have been verified. No package inventory or consumer build was performed as part of this documentation correction.


## Andalus publication configuration refresh — 2027-01-01

The active root POM was re-inspected on 2027-01-01. Its project version is `0.1.3-SNAPSHOT`; its release and snapshot distribution endpoints both remain `https://maven.pkg.github.com/bhangun/andalus`; its Java release is 25 and Quarkus platform property is 4.0.2.1. `AGENTS.md` and `scripts/verify-canonical-publication.py` agree with the endpoint. This confirms configuration consistency only. It does not establish that the package exists, that the current snapshot has been published, or that a clean external Maven consumer can resolve it. The previously recorded consumer version declarations and missing authenticated package inventory remain open verification work.
