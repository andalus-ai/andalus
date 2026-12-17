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

## Semantics

- The reader returns one immutable snapshot; each RPC maps one snapshot
  consistently.
- Empty snapshots are valid and produce empty provider/model lists.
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
provide exactly one application-scoped `ModelCatalogReader` implementation.
A host that does not install a catalog source still exposes a valid empty
snapshot.

## Verification requirements

- Unit tests exercise the gRPC service using a small `ModelCatalogReader`
  implementation without constructing Runtime Core.
- Runtime tests continue to verify source refresh, atomic publication and
  last-known-good behavior at the manager boundary.
- Build and CDI integration tests must verify that the runtime host resolves
  one reader implementation and that API deployment works with an empty
  catalog. Source-level dependency cleanup alone is not proof of runtime
  wiring.
