# Andalus Model Orchestration

**Status:** Approved architectural direction; implementation is phased  
**Owner:** Andalus  
**Related execution projects:** AQLI and Aljabr  
**Scope:** Provider/model registration, model selection, policy, budget, multi-model planning, and invocation across applications

## 1. Purpose

Andalus owns application-level model orchestration. Applications describe the task and their requirements; Andalus determines how to satisfy them using registered providers, models, capabilities, policies, budgets, tools, and available execution resources.

This is a general-purpose Andalus capability. It must not introduce Cifr-, Farabi-, Dalang-, Kabayan-, browser-, desktop-, or multimedia-specific concepts into the neutral runtime.

The subsystem is referred to in this document as **Andalus Model Orchestration (AMO)**.

## 2. Ownership boundaries

| Responsibility | Owner |
|---|---|
| Cross-provider provider catalog and registration | Andalus |
| Cross-provider model catalog and application-facing aliases | Andalus |
| Capability taxonomy and application requirement matching | Andalus, using runtime declarations |
| Automatic model selection across providers/runtimes | Andalus |
| Explicit provider/model pinning and preference semantics | Andalus |
| Application/project/session/task budget policy and reservation | Andalus |
| Privacy, quality, latency, cost, and availability routing policy | Andalus |
| Multi-model task planning, DAGs, fallback and escalation policy | Andalus |
| Unified application-facing model invocation contract | Andalus / framework contract |
| Concrete inference and model loading | Selected execution runtime/provider |
| Runtime-local model inventory, load/unload and health | Execution runtime (AQLI for its runtime) |
| Tensor, numerical kernels, model primitives and compute backends | Aljabr |
| Domain goals, application context, tools and domain workflow | Application |

Andalus must remain runtime-agnostic. AQLI is a supported execution runtime, not a mandatory dependency. Cloud providers, other local runtimes, remote inference services, and future execution backends may participate through adapters.

### 2.1 Andalus versus AQLI versus Aljabr

- **Andalus** decides *which model or capability composition should execute a task*, under application-level constraints.
- **AQLI** makes models available and executes inference in its serving/runtime environment. It reports technical capabilities, constraints, availability, and usage to its caller.
- **Aljabr** supplies reusable ML/compute foundations: tensors, numerical operations, model representations, tokenization and reusable execution primitives.

AQLI may retain a runtime-local registry and scheduler. These are not the same as Andalus's cross-provider application model catalog and policy router. AQLI must not become the owner of cross-provider application budgets or domain-agent workflow policy.

## 3. Routing modes

Andalus must support automatic selection and explicit developer control. These are complementary modes, not competing architectures.

| Mode | Meaning | Model choice |
|---|---|---|
| `AUTO` | Resolve from task and constraints | Andalus selects |
| `CAPABILITY` | Require one or more capabilities | Andalus selects a compatible model |
| `PINNED_MODEL` | Require an exact provider/model identity (and optionally version) | Developer selects; Andalus validates and enforces policy |
| `PREFERRED_MODEL` | Express a preference, not a hard requirement | Andalus tries the preference, then may select an alternative if allowed |

A request may carry both capability requirements and an explicit model target. In that case the pinned/preferred target must satisfy the capability requirements; a conflict is a validation error, not an invitation to silently reinterpret the request.

### 3.1 Pinning and fallback semantics

- A pinned provider/model is a hard selection constraint.
- Andalus validates model existence, enabled state, capability compatibility, modality compatibility, context limits, and runtime availability before dispatch.
- If a pinned model is unavailable or invalid, fail with a structured, actionable error by default.
- Fallback from a pinned model is permitted only when the caller explicitly opts in and supplies a fallback policy. The result/trace must disclose that the requested model was not used.
- A preferred model may fall back only when permitted by the request and governing policy.
- Organization/security/privacy policies and hard budget limits cannot be bypassed by pinning.
- Never silently substitute a different model or provider.

Provider/model identifiers should be stable registry identities. Support aliases and optional immutable version/revision pins; record the resolved canonical identity in execution metadata for reproducibility.

## 4. Capability model

Capability metadata is descriptive and validated, not an assumption based on a model name. Distinguish:

1. **Model capability:** functionality the model itself supports (e.g. text generation, image embeddings, speech recognition, tool calling).
2. **Runtime capability:** operations the selected runtime/adapter can expose (e.g. streaming, constrained decoding, batching, image preprocessing).
3. **Application requirement:** functionality and quality needed for the task.
4. **Operational constraint:** budget, latency, privacy, hardware, context, availability, tenant policy, and deployment constraints.

A candidate is eligible only when the model and runtime jointly satisfy the request. Modality support and embedding-space compatibility must be explicit. Do not assume that all embedding models support all modalities or that embeddings from different models share a vector space.

Capability taxonomy should be extensible and cover language, reasoning, planning, tool/function calling, text/image/audio/video embeddings, reranking, vision/OCR, speech recognition/synthesis, audio understanding, video understanding/generation, image generation/editing, classification, and multimodal tasks. Keep task-specific capability identifiers precise and composable.

## 5. Control plane

The control plane owns:

- **Provider Registry:** provider identity, adapter type, endpoint reference, credentials reference, tenancy, enablement, rate limits, health and operational metadata.
- **Model Registry:** canonical model identity, provider association, version/revision, aliases, supported modalities, capability declarations, context/output limits, pricing, resource estimates, and lifecycle metadata.
- **Capability Registry:** canonical capability identifiers, compatibility rules, modality contracts and versioning.
- **Policy Engine:** ordered constraints and selection preferences.
- **Budget Manager:** hierarchical limits and reservations.
- **Model Router:** candidate filtering, ranking, explainable selection and resolution.
- **Usage/Telemetry:** normalized input/output units, cost, latency, provider/model identity, errors and execution outcome.

Secrets must be stored in a secrets facility; configuration contains secret references, never raw credentials. Do not log prompts, credentials, tokens, private content or full tool payloads by default.

## 6. Budget and policy

Support organization, tenant, project, application, agent/session, and task budgets. Budget controls should distinguish hard limits from soft targets.

Before dispatch, estimate and reserve the expected cost/resources when possible. After execution, reconcile actual usage and release unused reservations. Reservations must be concurrency-safe to prevent parallel tasks overspending a shared budget.

Routing dimensions include capability fit, cost, quality, latency, context window, privacy/data residency, provider allowlists, availability, reliability, hardware/memory, throughput, and energy/resource policy.

A policy may optimize for economy, balanced operation, or quality, but hard security/privacy constraints and hard budget ceilings always take precedence. Pricing and resource estimates must carry provenance and freshness metadata; unknown cost must not be treated as zero.

## 7. Workflow orchestration

A task may require a composition of capabilities and models rather than one model call. Andalus plans a dependency graph (DAG) whose nodes can include model invocations, tools, retrieval, validation, human approval, and deterministic computation.

The planner should support dependencies, parallel branches, conditional edges, retries, timeouts, cancellation, checkpoints, streaming, result validation, escalation, and partial failure policies. Application-owned tools and data access remain under the application/tool authorization boundary; model orchestration does not grant new tool permissions.

Examples:

- Research: query planning → browser/search tools → extraction → embeddings/indexing → retrieval → reasoning/report generation.
- Computer use: instruction interpretation → screenshot/vision analysis → action planning → authorized computer-use tool → visual verification.
- Multimedia: modality understanding → compatible embeddings → vector retrieval → reranking → reasoning → optional image/video generation → validation.

These are examples of capability composition, not workflows hard-coded into Andalus.

## 8. Execution plane and gateway

The unified gateway dispatches a resolved invocation to a provider/runtime adapter. It normalizes request/response, streaming, cancellation, timeout, usage and error metadata while preserving capability-specific typed payloads.

Execution can be embedded, local, remote, cloud-hosted, or delegated to AQLI. Do not make application code depend on AQLI internals or a provider SDK.

Runtime adapters must report their supported capabilities and technical constraints. They must not override the caller's pinned selection or Andalus policy.

## 9. Reference architecture

```mermaid
flowchart TB
  APP["Applications: Cifr / Farabi / Dalang / Kabayan / others"]
  API["Andalus Model API"]
  subgraph CP["Andalus Model Control Plane"]
    PR["Provider Registry"]
    MR["Model Registry"]
    CR["Capability Registry"]
    PE["Policy Engine"]
    BM["Budget Manager"]
    ROUTER["Model Router"]
  end
  subgraph WO["Andalus Workflow Orchestration"]
    PLANNER["Execution Planner"]
    DAG["Task / Model DAG"]
    FB["Fallback and Escalation"]
    OBS["Usage and Telemetry"]
  end
  GW["Unified Model Gateway"]
  subgraph EP["Execution Adapters"]
    AQLI["AQLI adapter"]
    CLOUD["Cloud provider adapters"]
    OTHER["Other local / remote runtimes"]
  end
  ALJABR["Aljabr compute and model primitives"]
  APP --> API --> PLANNER --> PE
  PR --> ROUTER
  MR --> ROUTER
  CR --> ROUTER
  BM --> PE
  PE --> ROUTER --> DAG --> GW
  GW --> AQLI
  GW --> CLOUD
  GW --> OTHER
  AQLI --> ALJABR
  DAG --> FB
  GW --> OBS --> BM
```

## 10. Invocation sequence

```mermaid
sequenceDiagram
  participant App as Application
  participant API as Andalus Model API
  participant Planner as Planner
  participant Policy as Policy and Budget
  participant Registry as Registries
  participant Router as Router
  participant Gateway as Gateway
  participant Runtime as Provider / AQLI
  App->>API: Task + capabilities + routing mode + constraints
  API->>Planner: Build task plan
  Planner->>Policy: Resolve policy and budget
  Policy->>Registry: Query eligible provider/model/runtime candidates
  Registry-->>Policy: Capability and operational metadata
  Policy->>Router: Candidates + hard constraints + preferences
  Router-->>Planner: Explainable resolved execution plan
  Planner->>Gateway: Invoke selected model
  Gateway->>Runtime: Typed inference request
  Runtime-->>Gateway: Result + usage + execution metadata
  Gateway->>Policy: Reconcile actual usage
  Gateway-->>App: Result + resolved model identity
```

## 11. Application contract guidance

Application requests should express task intent, required capabilities, routing mode, optional provider/model/version, constraints, and fallback permission. Keep model selection independent from provider-specific SDK types.

The conceptual request shape is:

```text
ModelTask
  taskType
  input / typed capability payload
  routing:
    mode = AUTO | CAPABILITY | PINNED_MODEL | PREFERRED_MODEL
    providerId? / modelId? / modelVersion?
    requiredCapabilities[]
    allowFallback
  constraints:
    maxCost?
    maxLatency?
    privacy / residency?
    context requirements?
    resource limits?
  metadata:
    tenant / project / application / session / trace identity
```

Do not expose secrets in requests. Validate conflicting fields and return structured errors. Record requested and resolved routing modes, provider/model/version, policy decision, fallback reason, usage, and cost in an auditable execution trace, subject to privacy controls.

## 12. Security and governance

- Resolve tenant/application identity from authenticated execution context, not caller-controlled arbitrary metadata.
- Apply provider allowlists, data residency, retention, and model approval policies before candidate selection.
- Enforce hard budgets at reservation and dispatch boundaries.
- Pinning cannot bypass governance.
- Tool permissions are independent of model selection.
- Redact sensitive telemetry and define retention/access controls for routing traces.
- Make policy decisions explainable without exposing secrets or protected policy internals.

## 13. Phased implementation

1. **M0 — Contracts and taxonomy:** provider/model descriptors, capability identifiers, routing request, resolved plan, usage and error contracts.
2. **M1 — Registries:** provider/model/capability registration, configuration, discovery, validation and health metadata.
3. **M2 — Gateway and routing:** adapters, AUTO/CAPABILITY/PINNED_MODEL/PREFERRED_MODEL, deterministic selection and explicit fallback.
4. **M3 — Policies and budgets:** cost/resource estimation, hierarchical reservations, quotas, privacy and latency constraints.
5. **M4 — Workflow planning:** DAG execution, dependencies, parallelism, conditional routing, checkpoints and cancellation.
6. **M5 — Adaptive orchestration:** evaluation-driven escalation, quality gates, optimization and observability.
7. **M6 — Ecosystem integration:** application adoption through stable contracts.

Keep each phase reviewable and test the failure paths. This document defines the target architecture; it does not claim these phases are already implemented.


---

## 14. Decision architecture

See [DECISION_ARCHITECTURE.md](DECISION_ARCHITECTURE.md) for the deterministic-first Decision Engine and optional AI Decision Model architecture. The model-orchestration router must not be used to bootstrap its own Decision Model; that target is configured administratively. Decision proposals remain advisory and pass deterministic validation, policy, authorization, and budget enforcement before execution.


## 15. Runtime model catalog refresh implementation

The runtime core provides `ModelCatalogManager`, which consumes optional
Framework `ModelDescriptorSource` implementations discovered through CDI.
The manager is intentionally separate from the agent-execution `Provider`
and inference invocation contracts: existing invocation providers are not
assumed to enumerate models or supply verified per-model metadata.

The manager starts with an empty immutable generation and exposes an explicit
`refresh()` operation for the host to call after source dependencies are
ready. Sources are queried concurrently with bounded per-source timeouts.
Successful complete batches replace only their source's prior batch; failed
sources retain their last-known-good batch. An empty successful batch removes
that source's prior declarations. Aggregate provider/model identity conflicts
reject the refresh transaction rather than silently selecting a winner.
Validated candidate snapshots are published atomically.

This is a runtime catalog lifecycle primitive, not a complete routing system.
It does not itself schedule periodic refresh, establish provider availability,
or validate provenance trust. Candidate projection and planner synchronization
are handled by the separate `ModelCatalogPlanningBridge`. Catalog metadata is
not evidence that a provider is currently available or authorized to invoke a
model; the execution/dispatch boundary must independently validate the exact
provider/model target against active runtime providers.

Deployments without descriptor sources retain an empty catalog and their
existing explicit invocation paths.

## 16. CDI planner composition and refresh observability

The runtime composes the catalog and planner through CDI:

- `ModelCatalogManager` is application-scoped and discovers optional
  `ModelDescriptorSource` beans.
- `InferencePlannerProducer` provides an application-scoped
  `DefaultInferencePlanner` as a replaceable default bean. Applications can
  supply their own planner configuration.
- `ModelCatalogPlanningBridge` injects both components and exposes
  `refreshAndSynchronize()` for host-controlled discovery plus atomic
  candidate replacement, and `synchronize()` for projecting the current
  snapshot without another discovery call.
- The host explicitly triggers refresh after descriptor-source dependencies
  are ready; the runtime does not perform an implicit network refresh during
  startup.

Every completed refresh emits a `MODEL_CATALOG_REFRESH` observation through
the runtime `ObservabilityPublisher`. The event includes catalog generation,
whether publication occurred, source/health counts, last-known-good count,
catalog-conflict status, and elapsed time. It deliberately omits raw exception
messages and provider/model identifiers to avoid leaking sensitive details
and creating high-cardinality telemetry.

The Quarkus integration test exercises CDI source discovery, planner creation,
refresh and planning, provider/model disappearance from a successful source
batch, last-known-good retention after source failure, stale-candidate removal,
empty-batch publication, and refresh observation delivery. It also verifies
that an explicitly pinned provider execution succeeds without triggering
catalog discovery. Pinned execution remains an explicit invocation path and
does not require the discovery catalog to be populated.


## 17. Authenticated catalog read API

The REST module exposes `GET /api/v1/models` as a read-only projection of the
Runtime's existing `ModelCatalogManager.snapshot()`. It does not create a
second registry, trigger discovery, probe provider health, or claim invocation
readiness.

The endpoint is disabled by default and requires explicit
`andalus.model-catalog.visibility=deployment` opt-in. It also requires an
authenticated principal and trusted tenant claim,
supports provider/capability filters and bounded pagination, and returns exact
composite provider/model identity with only explicitly declared metadata.
Unknown values remain absent. Provenance references and credentials are never
returned.

The current Framework descriptor source contract is deployment-scoped, not
tenant-scoped. Consequently, the initial API exposes the deployment-wide
catalog to authenticated tenants. Tenant-private provider registrations must
not be added to this shared catalog until an explicit tenant visibility
authorization contract is implemented. This limitation is part of the API
contract, not an implicit assumption that tenant filtering exists.

The endpoint is metadata discovery only. Runtime dispatch remains responsible
for exact provider/model validation, authorization, availability, policy and
pinned-model semantics.


The response also includes an aggregate discovery status:
`NOT_CONFIGURED`, `NOT_REFRESHED`, `AVAILABLE`, `EMPTY`, `DEGRADED`,
or `UNAVAILABLE`. It distinguishes a genuinely empty successful catalog
from sources that have not refreshed or are unavailable, while exposing only
aggregate counts and the last attempt time. Raw exception messages and source
identifiers remain internal.
