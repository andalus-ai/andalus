# Runtime readiness transport adapter implementation plan

**Status:** implementation gate; no REST route, gRPC RPC, protobuf message, or MicroProfile Health endpoint is changed by this document.
**Date:** 2026-12-20
**Scope:** Runtime Core readiness composition and its REST/gRPC consumers.

## Decision

Reuse `RuntimeHealthReadinessService` as the single Runtime-owned readiness composition service. It already discovers CDI `HealthProbe` beans, validates unique component IDs, executes enabled probes, converts probe exceptions or identity mismatches to bounded `UNAVAILABLE` observations, and delegates the aggregate decision to Framework's `HealthReadinessEvaluator`.

Do not add another registry, duplicate MicroProfile Health probes, or put a new readiness DTO in the REST/gRPC modules. Do not treat a successful readiness report as a platform-status payload.

## Source-confirmed contract

The Framework `HealthReadinessReport` is an immutable record containing:

- `evaluatedAt`: the single instant used for freshness evaluation;
- `status`: `READY` or `NOT_READY`;
- `components`: ordered `HealthComponentEvaluation` entries.

Each component evaluation carries its descriptor, optional observation, evaluation state, and `blocksReadiness`. The evaluator fails closed for enabled required components with missing, stale, future-dated, or non-UP observations. Optional and diagnostic-only components remain visible without blocking; disabled components are excluded.

Runtime Core's `RuntimeHealthReadinessService` has a CDI constructor that consumes `Instance<HealthProbe>` and the configured failure-observation TTL. Its package-private constructor permits deterministic tests with an explicit probe list and clock. It rejects an empty probe set rather than reporting a false READY state.

## Dependency and consumer findings

- `andalus-runtime-core` directly declares `andalus-health-api` and provides `RuntimeHealthReadinessService`.
- `andalus-api-rest` currently declares `andalus-runtime-core` (with a hard-coded `0.0.1` version), so the Runtime readiness service is on its declared compile dependency path.
- `andalus-api-grpc` does not currently declare `andalus-runtime-core`; it therefore has no explicit dependency path to the Runtime readiness composition service.
- The existing gRPC `GetReadiness` response remains `ReadinessReply.readiness_json` (field 1). The protobuf descriptor and RPC identity must remain unchanged.
- The existing REST `/api/v1/platform/readiness` route delegates to the unresolved legacy `AndalusPlatformApi`, as do the other platform routes. Replacing that facade for only readiness would leave a partially migrated resource with unresolved imports.
- The existing profile route and `GetReadinessProfile` RPC promise profile-specific evaluation, but `RuntimeHealthReadinessService` currently evaluates one host-configured probe set; it has no profile registry or profile-selection argument. A profile registry cannot be inferred from the current readiness report.

## Implementation sequence

1. Resolve the legacy facade dependency for the REST resource and gRPC service as one cross-transport migration. Do not restore the old AQLI dependency blindly.
2. Add an explicit, version-aligned Runtime Core dependency to gRPC only when the adapter migration is ready to consume the Runtime service. Keep Framework health contracts free of transport dependencies.
3. Define one Runtime-owned JSON projection for `HealthReadinessReport` (including stable component ID, activation, aggregation policy, evaluation state, observation status/freshness, and blocker flag). Reuse it from REST and gRPC; do not independently serialize different report shapes in each adapter.
4. Preserve the REST route and gRPC reply field. Map empty/uninitialized readiness sources to an explicit unavailable/service-unavailable outcome; never fabricate an empty READY report.
5. Keep profile-specific operations unavailable until a real host-owned profile definition and evaluator exists. Preserve the existing public route/RPC identity while specifying a compatibility response/error behavior with fixtures; do not silently treat every profile ID as the default profile.
6. Add Runtime unit tests for projection and negative states, then Quarkus REST and gRPC contract tests that assert identical JSON semantics and unchanged protobuf descriptors.
7. Keep native `/q/health/ready` and `/q/health/live` behavior unchanged. The transport adapter consumes the existing Runtime readiness service; it must not execute the same probes a second time through a second registry.

## Explicit non-goals

- No new health registry, probe scheduler, CDI scanner, or duplicate readiness probe.
- No conversion of Runtime health into a Wayang/product-branded component status model.
- No product catalog, SDK boundary catalog, command registry, or workbench behavior in the readiness service.
- No tenant-specific readiness unless the host supplies authenticated tenant context and an explicit authorization policy.
- No protobuf field, service, method, or package changes.

## Validation record

Source inspection on 2026-12-20 covered:

- Runtime Core `RuntimeHealthReadinessService` and its existing unit tests;
- Framework `HealthReadinessReport`, `HealthReadinessEvaluator`, `HealthComponentEvaluation`, `HealthEvaluationState`, and `HealthReadinessStatus`;
- REST `PlatformResource` and `andalus-api-rest/pom.xml`;
- gRPC `AndalusGrpcService`, `andalus_api.proto`, and `andalus-api-grpc/pom.xml`.

This is a source/contract audit. No production source was changed, and no Maven build, test suite, or CI run is claimed.
