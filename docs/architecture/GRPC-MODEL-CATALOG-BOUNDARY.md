# gRPC model catalog boundary

## Decision

The gRPC transport depends on Framework's `ModelCatalogReader` and immutable
`ModelCatalogSnapshot` contracts. It does not depend directly on
`ModelCatalogManager` or Runtime Core.

## Ownership

- **Framework / `andalus-provider`** owns the transport-neutral
  `ModelCatalogReader` contract and immutable catalog value types.
- **Runtime Core** owns `ModelCatalogManager`, source discovery, refresh
  orchestration, timeouts, last-known-good behavior, validation and atomic
  snapshot publication. The manager implements the Framework reader contract.
- **gRPC API** projects the published snapshot into protobuf responses. It
  does not discover providers, refresh metadata, infer readiness or own catalog
  state.
- **The deployment host** owns composition and lifecycle: it supplies the
  reader, ensures configured sources are ready, triggers the initial refresh,
  schedules subsequent refreshes where required, and closes its resources.

## Semantics

- The reader returns one immutable snapshot; each RPC maps one snapshot
  consistently.
- An empty snapshot is a valid data value and produces empty provider/model
  lists. It does **not** prove that a catalog source is configured, that
  discovery has run, or that the source returned a successfully empty catalog.
- `ListProviders` reports providers represented by published model metadata.
  It is not an installed-provider inventory or a provider-health endpoint.
- Provider IDs in model metadata remain distinct from plugin implementation
  IDs and runtime registration/instance IDs.
- Model metadata does not prove that a provider is configured, healthy,
  authorized, or currently invocable. Dispatch validates those conditions
  independently.

## Dependency rule

The gRPC module declares the Framework `andalus-provider` artifact for the
portable read contract. It must not add a direct compile dependency on
`andalus-runtime-core` merely to read the catalog. Runtime composition must
provide exactly one `ModelCatalogReader` implementation. A host may expose an
empty snapshot only when that is an intentional, documented deployment state;
it must not silently use an empty fallback to conceal a missing reader or
uninitialized catalog.

## Hosting models and current standalone gap

There are two distinct hosting paths in the current source tree:

1. **Quarkus-managed service:** `AndalusGrpcService` is registered with
   `@GrpcService`. It requires the platform/command application services
   discussed in `PLATFORM_REST_GRPC_API_OWNERSHIP.md`. The current main CI
   compile failure in that class is unrelated to model-catalog ownership.
2. **Legacy standalone launcher:** `AndalusServe` creates a raw gRPC
   `ServerBuilder` server and separately starts a JDK `HttpServer` plus
   Vert.x resources. It does not start a Quarkus CDI container. The CLI
   `serve` command invokes this launcher reflectively.

The standalone launcher currently calls `new GrpcSdkService()`, but the
service requires a `ModelCatalogReader`. The inspected production source tree
contains the Runtime Core manager but no production `ModelDescriptorSource`
implementation; the only matching source is a test fixture. The gRPC API
module also intentionally does not depend on Runtime Core. Therefore there is
no evidenced production standalone composition path that can construct and
initialize the catalog for this launcher.

Do not fix this by passing a fabricated empty snapshot, adding a static
singleton, coupling the transport module to Runtime Core, or registering an
uninitialized manager and treating generation zero as successful discovery.
Before the CLI `serve` command is advertised as a supported server mode, make
one explicit hosting decision:

- **Supported standalone host:** provide a documented bootstrap/composition
  SPI that supplies a real reader and owns source registration, initial
  refresh, refresh lifecycle, error reporting and shutdown. Require exactly
  one reader and fail startup clearly when it is missing or ambiguous.
- **Quarkus-only host:** deprecate and remove the legacy launcher/CLI route only
  through a separate compatibility change with migration notes and tests.
  Do not leave a command that appears operational while bypassing the supported
  application host.

The standalone launcher also imports Jackson 2 (`com.fasterxml.jackson`) and
uses a separate hand-built REST implementation. Include both in the Quarkus 4
and Jackson 3 migration audit; do not assume Quarkus-managed JSON providers
govern this independent process.

## Verification requirements

- Unit tests exercise the gRPC service using a small `ModelCatalogReader`
  implementation without constructing Runtime Core.
- Runtime tests continue to verify source refresh, atomic publication and
  last-known-good behavior at the manager boundary.
- Build and CDI integration tests verify that the Quarkus runtime host resolves
  exactly one reader and that source refresh is explicitly initialized.
- If standalone hosting remains supported, integration tests must exercise its
  actual bootstrap, reader discovery, initial refresh, missing/duplicate
  reader failures and shutdown.
- Tests must distinguish a successfully refreshed empty catalog from a
  not-configured or not-yet-refreshed catalog where the API exposes that
  operational distinction.
- Source-level dependency cleanup alone is not proof of runtime wiring.

**Validation:** source-tree and source-file inspection only. No production code
or wire contract was changed by this boundary update; no build or tests are
claimed.
