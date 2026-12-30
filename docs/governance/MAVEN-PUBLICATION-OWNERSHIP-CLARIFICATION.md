# Maven publication ownership clarification

**Inspection date:** 2026-12-30  
**Source repository:** `andalus-ai/andalus`  
**Scope:** Evidence-only clarification; no publication configuration changed.

## Current verified configuration

- The canonical source repository is `andalus-ai/andalus`.
- The current root `pom.xml` declares both release and snapshot destinations as `https://maven.pkg.github.com/bhangun/andalus`, using Maven server id `github`.
- The root `.github/workflows/publish.yml` configures credentials for server id `github` and invokes `./mvnw deploy`. Maven uses the destination declared in the root POM.
- `scripts/verify-canonical-publication.py` defines `https://maven.pkg.github.com/bhangun/andalus` as its expected endpoint. It therefore agrees with the current root POM.
- The GitHub Releases API returned an empty release list for `andalus-ai/andalus` at inspection time. This does not establish that no Git tags or historical GitHub Packages versions exist.

## Important distinction

The canonical source repository owner and the Maven package owner are currently different. Earlier documentation that described the active root POM as publishing to `https://maven.pkg.github.com/andalus-ai/andalus` is stale and contradicted by the current POM and verifier.

Do not change the package endpoint merely to make its owner match the source repository owner. Such a change could publish into a different package namespace and break existing consumers.

## Release and migration gates

Before changing the endpoint:

1. Inventory actual package versions and their POM metadata under the current package owner.
2. Identify all consumers, including Wayang and any external builds.
3. Verify read/write permissions and package resolution from clean Maven local repositories.
4. Confirm artifact coordinates, immutable version retention and compatibility behavior.
5. Design and document a consumer migration or dual-read transition before changing the root POM or publisher.
6. Keep `scripts/verify-canonical-publication.py` synchronized with the approved endpoint and test both matching and mismatched fixture configurations.

## Evidence limits

No package metadata, authenticated package inventory, Git tag inventory, clean Maven resolution, or consumer build was available in this inspection. The empty GitHub Releases response is not proof that no historical artifact exists.

This clarification changes no POM, workflow, artifact coordinate, package endpoint, module, production source or API.
