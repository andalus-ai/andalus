# Publishing Andalus artifacts to GitHub Packages

## Ownership and endpoint

The canonical source repository is `andalus-ai/andalus`, but the root Maven
POM deliberately continues to publish to the existing package namespace:

`https://maven.pkg.github.com/bhangun/andalus`

Do not change this endpoint merely to match the source repository owner. First
inventory existing package versions and validate all external consumers,
including Wayang and other independently released products.

## Required repository configuration

The publisher workflow uses credentials for the existing package owner. Configure
these values in the `andalus-ai/andalus` repository:

- Repository variable `MAVEN_PUBLISH_USERNAME`: the GitHub username that owns
  the existing package namespace (currently `bhangun`).
- Repository secret `MAVEN_PUBLISH_TOKEN`: a token belonging to that account
  with `write:packages` permission and access to the existing `andalus`
  package.

The workflow writes these credentials to Maven's `github` server entry through
`actions/setup-java`. The deploy step then uses the generated Maven settings.

Do not print, echo, commit, or otherwise expose the token. Rotate it immediately
if it is exposed. Keep the repository's `packages: write` workflow permission;
it is still useful for GitHub Packages operations, but it does not grant an
`andalus-ai`-owned workflow permission to publish into another owner's package
namespace.

## Failure diagnosis

A successful `mvn clean package` followed by HTTP 403 from
`maven.pkg.github.com/bhangun/andalus` means compilation/package assembly
completed, but the publishing identity lacks permission to write to the target
package. Verify the username/token pair and the package's Actions access policy
before changing the endpoint.

The workflow validates that both credential inputs are present before running
the expensive dependency bootstrap. Missing credentials fail early with a
specific message; a present but unauthorized token will still be rejected by
GitHub during deployment.

## Release safety

- Keep snapshot and release endpoints identical unless a deliberate migration is
  approved.
- Never publish a release version from an unverified build.
- A successful package build is not proof that deployment succeeded.
- Validate published POMs and transitive dependencies from a clean consumer
  before declaring a release ready.
