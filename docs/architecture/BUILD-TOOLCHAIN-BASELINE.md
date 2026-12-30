# Andalus build and toolchain baseline

**Status:** proposed baseline update in review  
**Date:** 2026-12-30  
**Repository:** `andalus-ai/andalus`

## Required build baseline

| Component | Version | Policy |
|---|---:|---|
| JDK | 25 | Required for compile, test and release |
| Maven Wrapper | 3.10.3 | Canonical build entry point |
| Quarkus platform BOM | 4.0.2.1 | Security-patched Quarkus 4.0 stream |
| Maven Compiler Plugin | 3.16.0 | Centrally managed |
| Jandex Maven Plugin | 3.6.0 | Centrally managed |
| Maven Enforcer Plugin | 3.6.3 | Enforces Java/Maven baseline and dependency policy |
| Maven Surefire | Per-module, currently 3.6.1 for Jakarta extension modules | JUnit provider version must be explicit where needed |

The Maven Wrapper pins the distribution URL and SHA-256 checksum. Developer and CI builds should use `./mvnw`, not an arbitrary system Maven installation.

## Security rationale

The previous Quarkus BOM was 4.0.2. Quarkus 4.0.2.1 is an emergency security release that fixes two critical HTTP path normalization and authorization bypass issues affecting Quarkus 4.0.0 through 4.0.2.

The 4.0.2.1 upgrade is intentionally a patch-level alignment, not a broad framework migration. Keep Quarkus BOM and Quarkus extension Maven plugin versions aligned through the shared `quarkus.platform.version` property.

Official release note: https://quarkus.io/blog/quarkus-4-0-2-1-released/

## Build enforcement

The root Maven Enforcer execution requires:

- Java version in `[25,26)`.
- Maven version in `[3.10.3,4.0)`.
- Existing dependency policy prohibiting direct/transitive `gamelan-engine-core` in Andalus modules.

Maven 4 remains a release candidate and is not adopted as the production build baseline. Re-evaluate Maven 4 only after a GA release and a separate compatibility audit.

## Verification

The required release gate remains:

```bash
./mvnw -B -ntp clean verify -Pci
```

The focused Jakarta extension gate is:

```bash
./mvnw -B -ntp -Pci \
  -pl runtime/andalus-jakarta-agentic-ai-deployment -am verify
```

This document records the intended baseline. The toolchain update must not be described as verified until the focused extension gate and full reactor CI complete successfully.
