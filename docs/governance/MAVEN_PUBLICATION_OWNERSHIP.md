# Maven Publication Ownership

## Decision

**`andalus-ai/andalus` is the canonical source, Maven reactor, and GitHub Packages publisher for Andalus Framework and Runtime artifacts.**

The Framework is now a first-class module in the monorepo root reactor. Framework and Runtime are built and published together through the root `.github/workflows/publish.yml` workflow. Their Maven artifacts remain separate modules and coordinates where those boundaries have consumer value; a single repository does not mean one artifact.

## Current evidence (2026-12-26)

- The active `andalus-ai/andalus` root POM sets both release and snapshot distribution URLs to `https://maven.pkg.github.com/andalus-ai/andalus`.
- The active monorepo publish workflow configures the Maven server id `github`, grants `packages: write`, builds the root reactor, and invokes `./mvnw deploy`.
- The former `andalus-ai/andalus-framework` repository is archived and read-only. GitHub rejects branch creation and file updates there.
- The archived repository's root POM still points at `https://maven.pkg.github.com/andalus-ai/andalus-framework`; its historical publish workflow still contains a `main` push trigger and manual dispatch. Do not invoke that legacy publisher.
- Legacy PRs #341 and #342 remain open in the archived repository and cannot be merged there. PR #342 also has a dirty merge state. Their proposed changes are historical input, not an active delivery path.
- PR #393 merged the graph dependency coordinate correction into the active monorepo. Its original CI attempt failed during the external AQLI/Aljabr bootstrap before the Maven reactor step; a rerun was requested after the upstream Aljabr source changed and must be evaluated independently.

## Operational rules

1. New Framework and Runtime changes land in `andalus-ai/andalus`.
2. Release and snapshot publishing is performed only by the monorepo's root publisher.
3. Do not manually dispatch the archived repository's legacy publisher.
4. Do not unarchive the former repository merely to make a historical PR mergeable. If a compatibility action truly requires it, first define the exact package/consumer migration and get explicit approval.
5. Do not delete or overwrite packages from the former GitHub Packages endpoint until all product repositories and external consumers have been inventoried and a compatibility plan is approved.
6. Keep module/artifact boundaries and existing consumer coordinates stable unless a separately reviewed migration explicitly changes them.
7. The publication validator checks source configuration only. A successful Maven deploy, package visibility, reproducible build, or consumer resolution still requires real CI/release evidence.

## Validation

CI runs:

```bash
python3 scripts/verify-canonical-publication.py
```

The validator checks both root POM distribution endpoints, Maven server IDs, the canonical deploy workflow markers, and accidental references to the archived Framework package endpoint in the active root POM/workflow.
