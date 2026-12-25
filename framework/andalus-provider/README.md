# Andalus Provider

The `andalus-provider` module defines model-provider and inference contracts. It
covers providers, model catalogs, direct and adaptive routing, streaming
events, and provider responses.

Register providers in the model catalog and select them through `ModelRouter`.
Keep provider credentials and transport configuration in the runtime rather
than in agent definitions.


## Typed model descriptions

The `tech.kayys.andalus.inference.catalog` package provides an additive,
provider-neutral metadata snapshot:

- `ModelDescriptor` identifies a model by exact provider and model IDs.
- `ModelLimits` contains only explicitly supplied positive context/output limits.
- `ModelMetadataProvenance` records the source and observation time, with
  optional expiry and source reference.
- `ModelMetadataSource` distinguishes provider declarations, operator
  configuration, and verified registries.

Unknown limits, deployment location, streaming support, and structured-output
support are represented by empty `Optional` values. They are not defaulted.
The legacy `ModelInfo` adapter copies only its explicit identity, display name,
and capability declarations; it does not infer operational facts from model
names or arbitrary metadata keys.

Example:

```java
ModelDescriptor descriptor = ModelDescriptor.fromLegacy(
    provider.getModelInfo(modelId),
    clock.instant());
```

The descriptor is a snapshot, not a provider registry or invocation handle.
Consumers must apply their own trust policy to provenance before using
metadata to satisfy hard routing constraints.


## Model descriptor sources

`ModelDescriptorSource` is an optional discovery SPI, separate from the
agent-execution `Provider` and inference invocation contracts. A deployment
may implement it using a provider's model-description API, operator-managed
configuration, or a verified registry. Existing providers are not required to
implement discovery, and a deployment may operate without any descriptor
source.

Each call returns a complete `ModelDescriptorBatch` with a stable diagnostic
source ID, capture timestamp, and immutable descriptors. An empty batch means
the source successfully confirmed that it has no models. An incomplete or
unavailable source must complete exceptionally rather than return a partial
batch. The runtime owns timeouts, retries, trust policy, freshness checks,
atomic snapshot publication, and last-known-good retention. A source ID is not
a provider ID; one source may describe models from multiple providers.

The batch validates unique composite provider/model identities and sorts
descriptors deterministically. It preserves descriptor provenance and all
unknown optional metadata as supplied.


## Immutable catalog snapshots

ModelCatalogSnapshot is an immutable value view over descriptors that have
already been discovered and validated by the runtime composition root. It
indexes by the composite (providerId, modelId) identity and exposes descriptors
in stable order. Shared model IDs across providers remain separate;
findAll(modelId) deliberately returns every match instead of selecting one.

The snapshot defensively copies its input and exposes immutable collections.
It is not a discovery service or provider registry. Generation assignment,
atomic publication, provider-level refresh failures, last-known-good retention,
and stale-data policy remain responsibilities of the runtime that owns
provider lifecycle. Creating a new snapshot never mutates an existing one.


## Exact model registry lookup

DefaultModelRegistry is an in-memory registry of explicitly registered ModelSpec
entries (including its static seed catalog). Lookup is exact and preserves the
model identifier's case. Unknown identifiers return Optional.empty(); the
registry does not fuzzy-match aliases or synthesize capabilities, context
limits, prices, latency, quality, provider identity, or locality from a name.

Register aliases as explicit entries if an application needs them. Provider
discovery and metadata refresh are separate runtime responsibilities; the
seed catalog is configuration, not evidence that a provider is currently
available or that its metadata has been verified at runtime.
