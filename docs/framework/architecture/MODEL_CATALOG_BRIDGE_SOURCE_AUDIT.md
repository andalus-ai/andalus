# Model Catalog and Provider Bridge — Source Audit

## Status

This document records the current Framework implementation and defines the safe next step for connecting provider metadata to inference planning. It is an audit and design decision, not a claim that a complete model catalog already exists.

## Executive summary

Framework already contains a provider invocation bridge:

- `andalus-provider` defines the legacy `tech.kayys.andalus.inference.InferenceProvider` and `ModelInfo` contracts.
- `andalus-inference-provider-bridge` adapts legacy providers to the lightweight `InferenceProviderAdapter` execution SPI.
- `andalus-inference-provider-bridge-quarkus` discovers CDI provider beans and composes a `DefaultInferenceRuntime`.

This solves provider composition and invocation. It does **not** yet provide a trustworthy catalog that turns advertised provider models into planner candidates with verified capabilities, limits, deployment locality, or pricing.

The catalog must not infer those facts from model IDs, provider names, deployment assumptions, or generic defaults.

## Current source map

| Area | Existing contract / implementation | Current responsibility |
|---|---|---|
| Legacy provider | `framework/andalus-provider/.../inference/InferenceProvider.java` | Generate/stream completions; list model IDs; return model information |
| Legacy model metadata | `framework/andalus-provider/.../inference/ModelInfo.java` | Model ID, display name, provider ID, capability strings, arbitrary metadata |
| Execution adapter | `framework/andalus-harness/.../inference/InferenceProviderAdapter.java` | Provider identity, model support check, request execution |
| Legacy bridge | `framework/andalus-inference-provider-bridge/.../AndalusInferenceProviderAdapter.java` | Maps runtime requests/results to/from legacy provider calls |
| CDI composition | `framework/andalus-inference-provider-bridge-quarkus/.../AndalusInferenceRuntimeProducer.java` | Discovers provider beans, validates provider identity, composes runtime |
| Planner candidate | `framework/andalus-inference-api/.../planning/InferenceCandidate.java` | Model/provider identity, locality boolean, capabilities, limits, telemetry |
| Planner limits | `framework/andalus-inference-api/.../planning/InferenceCandidateLimits.java` | Context/output limits and streaming/structured-output booleans |
| Planner | `framework/andalus-inference-api/.../planning/DefaultInferencePlanner.java` | Feasibility filtering and DIRECT/ADAPTIVE selection |

The Quarkus producer reads `listModels()` and `ModelInfo.provider()`. It rejects missing/inconsistent provider identity and duplicate provider IDs, then creates execution adapters. It does not create `InferenceCandidate` instances or populate a planning catalog.

## Verified gaps and risks

### 1. Legacy model metadata is partly optional and partly untyped

`ModelInfo` contains `id`, `name`, `provider`, `capabilities`, and `metadata`. The default `InferenceProvider.getModelInfo(modelId)` implementation returns provider `"unknown"`, an empty capability set, and empty metadata. A provider that does not override it therefore does not supply a trustworthy provider identity or capability declaration.

The Quarkus producer correctly rejects missing provider identity. It does not currently validate that the returned `ModelInfo.id()` matches the requested model ID, nor does it expose a catalog-level provenance/freshness contract.

### 2. Candidate defaults manufacture operational facts

The `InferenceCandidate` canonical constructor replaces a null limits value with `InferenceCandidateLimits.standard(8192, 2048)`. The `standard` factory also marks streaming and structured output as supported.

Those values are useful explicit convenience defaults for tests or manually configured candidates, but they are not safe defaults for discovered provider models. A discovered model with unknown limits must not silently become an 8,192-context, 2,048-output, streaming-capable, structured-output-capable model.

The candidate also requires a primitive `boolean local`. That cannot distinguish verified local, verified remote, and unknown deployment location.

### 3. Planner feasibility depends on those facts

`DefaultInferencePlanner.evaluateFeasibility` uses:

- `candidate.local()` for LOCAL_ONLY and CLOUD_ONLY restrictions;
- candidate capability strings for required capabilities;
- `supportsStructuredOutput()` for JSON/structured requirements;
- `maxContextTokens()` when estimated input tokens are present.

Consequently, false locality assumptions or fabricated limit/capability defaults can admit an infeasible candidate or reject a valid one. Unknown locality must not be treated as remote for CLOUD_ONLY or as local for LOCAL_ONLY. Unknown required capability/limit must not satisfy a hard requirement.

### 4. Execution and planning remain separate composition concerns

The Quarkus producer composes `InferenceRuntime` from execution adapters. The planner accepts registered `InferenceCandidate` objects separately. There is no verified end-to-end catalog path in this bridge that derives planner candidates from provider declarations with metadata provenance.

This separation is not inherently wrong: execution and planning are distinct responsibilities. The missing piece is a typed, explicit catalog-description seam—not a second provider registry or another inference runtime.

### 5. Provider model enumeration is not necessarily a full catalog

`listModels()` provides identifiers. `getModelInfo()` may provide richer data, but the legacy contract does not establish:

- whether capabilities are provider-verified, operator-configured, inferred, or stale;
- when the metadata was observed and how long it remains valid;
- context and output token limits;
- locality / deployment region;
- structured-output and streaming support per model;
- modality and embedding-space compatibility;
- pricing or cost-estimation basis;
- model revision / artifact identity.

Absence of a value is not evidence that the capability is absent, and it is not evidence that the capability is present. Preserve unknown explicitly.

## Recommended architecture

Keep the existing execution bridge. Add a separate, additive model-description contract only after agreeing on its semantics.

A future descriptor should carry:

- exact `providerId`, `modelId`, and optional immutable revision;
- typed capabilities with explicit declaration status and provenance;
- optional context/output limits and optional feature support;
- optional deployment locality/region rather than a guessed boolean;
- optional pricing with currency, unit, source, and observation time;
- optional modality and embedding-space identity/version;
- metadata source, observed-at time, and optional expiry/refresh information.

Use explicit states for known/unknown (and, where useful, unsupported). Do not encode unknown as zero, false, a generic standard limit, or a guessed provider default.

A narrow additive SPI can expose descriptions from the already registered provider adapter/bridge. It should not introduce a second provider registry, a second model-invocation SPI, or a new runtime. The runtime composition root should remain the source of provider instances. The planner should consume only normalized descriptors that satisfy the constraints being evaluated.

### Proposed flow

```mermaid
flowchart TB
    CDI["Existing provider composition root"] --> P["Legacy InferenceProvider"]
    P --> M["listModels() / getModelInfo()"]
    M --> B["Existing AndalusInferenceProviderAdapter"]
    B --> D["Typed model description (proposed, additive)"]
    D --> N["Normalize + validate identity and provenance"]
    N --> C["Trusted model catalog view"]
    C --> PL["Existing InferencePlanner"]
    PL --> R["Existing InferenceRuntime"]
    R --> X["Exact provider adapter execution"]

    M -. "unknown values stay unknown" .-> D
    N -. "hard requirements need verified values" .-> PL
```

The catalog is a description/index over the providers already composed by the runtime. It is not a second provider lifecycle or invocation mechanism.

## Behavioral rules for the eventual implementation

1. Exact provider/model identity is mandatory. Never infer provider identity from a model name.
2. Reject blank or mismatched model IDs and inconsistent provider identities.
3. Treat an empty capability set as no declared capabilities, not wildcard support.
4. A required capability is eligible only when declared by an accepted source/provenance policy.
5. If a request requires a context/output limit and the limit is unknown, exclude the candidate with a distinct reason such as `MODEL_LIMIT_UNKNOWN`.
6. LOCAL_ONLY and CLOUD_ONLY require a known deployment classification. Unknown locality is ineligible for both.
7. Unknown cost/latency must remain unknown. Do not rank it as zero; existing adaptive planner behavior should continue to treat missing telemetry as unavailable for ranking.
8. A pinned model/provider remains exact. A catalog refresh must not silently substitute another model/provider.
9. Provider-reported values and operator overrides must retain distinct provenance. An override must be explicit and auditable.
10. Preserve existing public constructors and serialized forms during the first additive contract release. Do not change the current record shape without a compatibility and migration plan.
11. Keep the catalog optional. A deployment that only invokes explicitly pinned models need not enable discovery-based routing.
12. Keep AQLI optional; it may contribute descriptions through the same provider boundary but must not become a required catalog dependency.

## Implementation sequence

- **M0 — Contract and semantics:** agree on descriptor fields, unknown-state semantics, provenance vocabulary, and compatibility policy.
- **M1 — Provider description adapter:** adapt existing `ModelInfo` to the descriptor without inventing missing values; validate identity and preserve source metadata.
- **M2 — Catalog view:** expose an immutable snapshot over already composed providers, including refresh/failure semantics; do not add another provider registry.
- **M3 — Planner integration:** add a compatibility-aware path from descriptors to planning candidates; reject candidates when a hard constraint depends on unknown metadata.
- **M4 — Conformance tests:** test legacy providers with missing metadata, mismatched IDs, shared model IDs across providers, unknown locality/limits, stale metadata, and provider refresh failures.
- **M5 — Runtime integration:** wire the catalog into the Andalus runtime composition root; keep provider secrets and raw credentials out of catalog metadata.

## Required tests before enabling automatic catalog routing

- Missing `ModelInfo`, blank model ID, mismatched `ModelInfo.id()`, and missing provider identity fail closed.
- A model with only an advertised ID does not gain inferred capabilities or limits.
- Unknown context/output limits cannot satisfy requests that require those limits.
- Unknown locality is rejected for both LOCAL_ONLY and CLOUD_ONLY constraints.
- Explicitly verified local and remote models behave correctly under deployment restrictions.
- Capability provenance is checked against policy; model-name heuristics never satisfy capability requirements.
- Shared model IDs across providers remain ambiguous unless an exact provider is specified.
- Catalog refresh does not mutate an in-flight plan or silently alter a pinned request.
- Unknown cost is not interpreted as free; unknown latency is not interpreted as zero.
- The duplicate inference planner/runtime implementations in `andalus-harness` and `andalus-inference-api` retain semantic parity.

## Non-goals

- Do not create a new `InferenceProvider` SPI or replace the existing bridge.
- Do not create another provider registry beside existing CDI/extension composition.
- Do not make AQLI mandatory.
- Do not add vendor-specific model-name heuristics.
- Do not move tenant policy, authorization, budget reservation, or product-specific routing into Framework.
- Do not make the catalog a prerequisite for exact pinned-model execution.


## M2 contract status — immutable snapshot value

The Framework now provides ModelCatalogSnapshot in
tech.kayys.andalus.inference.catalog. It is a deterministic immutable value
view over already discovered ModelDescriptor values. It indexes by composite
provider/model identity, permits a shared model ID across providers, rejects a
duplicate composite identity, and returns all matches for an ID-only lookup.
It does not own discovery or refresh lifecycle.

The runtime integration remains outstanding: the existing composition root
must construct a replacement snapshot from a successful provider refresh and
publish it atomically. Provider-specific failures must retain that provider's
last-known-good descriptors while recording that the data is stale; a failed
initial discovery must not be presented as a successful empty catalog. These
operational states belong to the runtime catalog manager rather than this
portable value type.


## Additional registry and runtime-provider boundary findings

A separate provider API is used by the agent execution path:
`tech.kayys.andalus.provider.Provider` exposes a provider ID and supported
modalities, but does not enumerate model IDs or expose per-model metadata.
The legacy inference-provider bridge described above is a distinct API and
must not be assumed to be the same registration population.

The existing `DefaultModelRegistry` is a static-seed/in-memory
`ModelSpec` registry. Its previous lookup path fuzzy-matched model IDs and
synthesized specifications with guessed provider, capabilities, context,
pricing, latency, quality and locality. That behavior is unsafe for routing:
an unknown model could become a plausible candidate without any explicit
registration. The registry now performs exact, case-sensitive lookup and
returns empty for unknown IDs. It does not itself discover providers or prove
that a seed entry is available.

Consequently, runtime catalog integration must not pretend that the current
`Provider` SPI supplies model descriptors. A future bridge needs an explicit
model-description source (provider declaration or operator configuration)
with provenance, or a reviewed additive SPI change. Do not infer the missing
data from provider IDs, model names, or `supportedModalities()`.
