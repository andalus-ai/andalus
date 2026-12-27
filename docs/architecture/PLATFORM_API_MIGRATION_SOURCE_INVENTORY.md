# Platform API migration: current source inventory

**Status:** implementation gate; no production API behavior changed.  
**Date:** 2026-12-19  
**Baseline:** Andalus main at `d5848746a4242beb975a6ebd60f4517a12a61999`.

## Decision

Do not implement the legacy platform and command endpoints by wiring them to the current Java SDK or to the existing Framework command helper. The inspected source tree does not contain a complete authoritative application service for these operations. The next code change must first establish explicit service ownership and composition in the Runtime host/application layer, then adapt REST, gRPC and CLI together.

This is not a reason to remove endpoints or RPCs. Their contracts remain compatibility-sensitive.

## Current source inventory

| Concern | Current evidence | What it can authoritatively provide |
|---|---|---|
| Runtime model metadata | `ModelCatalogManager` in `runtime/andalus-runtime-core` implements the Framework `ModelCatalogReader`, publishes immutable snapshots, tracks per-source refresh status and retains last-known-good batches. | Model/provider metadata represented by configured `ModelDescriptorSource` implementations. It does not prove provider installation, runtime health, authorization or invocability. |
| Runtime health/readiness | Framework `andalus-observability` exposes `HealthCheck`, `HealthRegistry`, `HealthResult` and `HealthStatus` contracts. The inspected Framework tree has no `HealthRegistry` implementation. Runtime has individual MicroProfile Health checks and readiness-related checks, but no discovered shared application service that produces the legacy platform status/readiness envelopes. | Individual health observations only. A neutral aggregate contract and Runtime adapter are still required; do not infer aggregate readiness from a partial list of probes. |
| Product surfaces and profiles | Historical Wayang catalog is product-specific. Current inspected Runtime source did not establish a canonical host-owned product catalog service. | No neutral default catalog should be invented. This belongs to a consuming product/host integration. |
| SDK boundary metadata | No canonical current source or service was identified in the inspected Runtime tree. | Requires one versioned metadata owner; REST/gRPC must not each maintain a handwritten catalog. |
| Commands/workbench | Framework has `andalus-command/AndalusCommandApi`, but it delegates to legacy `AndalusAqliSdk`. `AndalusCommandDiscoveryService` filters a supplied model/list; it does not register commands or own tenant/auth policy. The module is omitted from the default Framework reactor, declares an inconsistent parent version, and has no dependencies for its legacy imports. | Filtering/value helpers only, subject to repair and decoupling. Not a command registry, discovery source or production application service. |
| Current Java SDK | `api/andalus-sdk` exposes `tech.kayys.andalus.sdk.client.AndalusClient`, created from an `AndalusAgent` and workspace path, with provider/model/inference/project/session/execution/sandbox/artifact APIs. | Those SDK concerns only. It is not a replacement for the old platform or workbench facade. |

## Transport and consumer consequences

### REST

`PlatformResource` and `CommandResource` still import the legacy `tech.kayys.andalus.client`, `.command` and `.workbench` packages and construct the old SDK locally through `Andalus.local()`. The REST POM still declares `tech.kayys.andalus:andalus-aqli-sdk`, but that dependency declaration is not proof that the artifact contains the required legacy classes.

The current REST source tree contains no dedicated `PlatformResourceTest` or `CommandResourceTest`. Existing route behavior therefore needs explicit contract fixtures before adapter migration.

### gRPC

`AndalusGrpcService` uses the same missing legacy facade family. The protobuf contract in `api/andalus-api-grpc/src/main/proto/andalus_api.proto` remains the source of RPC/message/field identity and must remain unchanged during the service migration. The separate `GrpcSdkService` is a real model-catalog projection over injected `ModelCatalogReader`; it is not the implementation for platform status, product metadata or commands.

The standalone `AndalusServe` path now passes an explicit `ModelCatalogManager` to `GrpcSdkService`; the earlier constructor mismatch is fixed. It currently creates the manager with no `ModelDescriptorSource` providers, so its catalog is intentionally empty until standalone source registration and refresh ownership are defined. Quarkus CDI composition and the manual standalone server remain distinct hosting models; neither supplies the other's lifecycle implicitly.

### CLI

The CLI still uses the older `tech.kayys.andalus.client.AndalusClient` facade for platform and workbench commands. It has existing command-level tests and golden fixtures that should be captured as compatibility evidence. CLI migration is part of the same cross-transport change, not an optional cleanup after REST/gRPC.

## Required implementation order

1. Capture REST response fixtures for all existing platform and command routes, protobuf descriptor/RPC inventory, and CLI JSON/text golden outputs. Include error, unknown-ID and uninitialized states.
2. Establish the neutral health/readiness contract by auditing and evolving the existing Framework health API. Preserve existing `HealthCheck` and `HealthResult` compatibility where practical; add stable component identity, activation/policy, unavailable/not-applicable and freshness semantics additively.
3. Implement the Runtime health adapter from actual MicroProfile Health observations and current Runtime checks. Avoid duplicate probes and avoid double-counting overlapping aggregate checks.
4. Define host-owned ports for product catalog/profile lookup, SDK boundary metadata and command/workbench registry access. These ports must carry authenticated caller/tenant context where the data is tenant-scoped; no global static registry is an acceptable substitute.
5. Compose shared application services in the Runtime host/application layer. Framework contracts remain framework-neutral and must not depend on Runtime Core; REST/gRPC/CLI remain adapters.
6. Migrate REST, gRPC and CLI in one coordinated change. Preserve route paths, protobuf package/service/RPC/message/field identity, JSON envelope keys, CLI command names and error semantics.
7. Add behavior and parity tests for empty vs missing data, uninitialized sources, source failure, invalid filters, cross-surface profile mismatch, authorization denial, tenant isolation, stale observations and REST/gRPC equivalence.
8. Validate Quarkus 4.0.2 / Java 25 full reactor build and the standalone launcher separately. Do not claim migration completion from a single-module compile.

## Explicit non-goals

- Do not add the current AQLI SDK artifact as a compile-only workaround.
- Do not activate the orphan Framework command module without repairing its parent/dependency graph and removing its dependence on the legacy SDK facade.
- Do not create fake `AndalusPlatformApi`, `AndalusCommandApi`, registry or health implementations that return synthetic/empty success.
- Do not delete routes, RPCs, generated types or CLI commands to make the build pass.
- Do not treat model-catalog presence as provider health or invocation readiness.
- Do not make Framework depend on Runtime Core or transport modules.

## Validation performed

- Inspected current main source for `PlatformResource`, `CommandResource`, `AndalusGrpcService`, `GrpcSdkService`, `ModelCatalogManager`, CLI platform/workbench consumers and the protobuf descriptor.
- Inspected Framework `HealthCheck`/`HealthRegistry` and the orphan `andalus-command` source/POM and default reactor module list.
- Inspected the current `andalus-sdk` entry point and AQLI/Framework source trees for the legacy facade class declarations.
- Confirmed the inspected REST source tree has no dedicated platform/command resource tests.
- Documentation-only inventory. No source changes, build, or tests are claimed.
