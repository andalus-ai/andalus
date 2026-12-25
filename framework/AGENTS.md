# Repository guidance for AI coding agents

This file applies to modules under `framework/` in the Andalus monorepo. Read `framework/DEVELOPMENT_GUIDELINES.md` before making architectural or public API changes.

## Repository role

- This repository owns reusable, stable contracts and infrastructure-independent agent capabilities.
- Runtime-specific implementations, Quarkus/CDI wiring, persistence adapters, transport endpoints and deployment concerns belong in `andalus` unless a documented exception exists.
- Prefer defining a small, composable SPI over coupling a reusable capability to one runtime, vendor or deployment model.

## Before changing code

1. Read the target module's README and POM; inspect source and tests.
2. Search sibling modules for an existing contract before introducing another type or abstraction.
3. Inspect downstream runtime usage before changing public interfaces, serialized types or lifecycle semantics.
4. Check dependency direction and avoid cycles or dependencies on runtime modules.
5. Make the smallest coherent change; do not perform unrelated module-wide refactors.

## Architecture rules

- Keep API/contract modules separate from default implementations where that separation is already established and useful.
- Keep framework public APIs independent of Quarkus, CDI, databases, brokers and vendor SDKs unless the module is explicitly an adapter/integration module.
- Use interfaces and immutable value types for stable contracts; document nullability, ownership, thread-safety, cancellation and error semantics.
- Avoid duplicate concepts across `andalus-core`, `andalus-spi`, `andalus-execution-api`, state, event, workflow and runtime SPI modules. Consolidate ownership through reviewed compatibility paths, not abrupt removals.
- Keep extension points explicit, typed, discoverable and versionable. Avoid reflection-based magic when a clear SPI or registry is sufficient.
- Do not let Framework modules depend on Runtime modules or product-specific modules.
- Keep product compatibility bridges (for example, the Wayang `AgentSkill` MCP bridge) out of the default portable Framework reactor. Put them behind explicit Maven profiles, depend only on the exact external SPI they use, and document the external build prerequisite. Never leak those dependencies into core Framework contracts.

## Java and Maven

- Follow the Java version and Maven configuration declared by the repository; currently the parent POM targets Java 25.
- Use `./mvnw` for builds.
- Keep dependency versions centralized in parent dependency management.
- Keep dependencies minimal and API modules especially lightweight.
- Do not add infrastructure dependencies to a contract module merely to simplify one implementation.

## Tests and compatibility

- Test contracts independently of the runtime.
- Add compatibility/conformance tests for implementations of public SPIs.
- Test lifecycle transitions, cancellation, serialization compatibility, error semantics and extension discovery where relevant.
- Treat public interfaces, events, schemas and persisted representations as compatibility-sensitive.
- Record every new public API/SPI and adapter-owned extension point in `docs/governance/api-surface-inventory.json`; use `kind: adapter-spi` for integration ports and keep new surfaces at `status: candidate` until package-level compatibility and release policy are reviewed.
- Do not infer that an entire transport/adapter module is a stable contract module merely because it exposes a public SPI; classify the extension point and its compatibility scope explicitly.
- Prefer additive evolution and deprecation windows. Document breaking changes and provide migration guidance.
- Do not remove or weaken tests to make the build pass.

## Documentation and completion

- Every module should explain its responsibility, public types, extension points, dependencies, examples and tests.
- Document thread-safety, lifecycle, nullability, error handling and compatibility expectations for public contracts.
- In the final change summary, list affected modules, API compatibility impact, tests actually run and any runtime migration required.

## Decision architecture

The deterministic-first Decision Engine and optional AI Decision Model are documented in `docs/architecture/DECISION_ENGINE.md`.

- Deterministic rules, policy, authorization, capability resolution, budget enforcement and routing constraints remain authoritative and usable without an LLM.
- The optional Decision Model may interpret ambiguous intent and propose a bounded structured plan; its output is untrusted and advisory.
- Validate proposals for schema, semantics, capability identifiers, modality compatibility, graph validity, policy, authorization and budget before execution.
- Never let a Decision Model grant tool permissions, modify tenant/security context, bypass budgets, override pinned-model semantics, or supply secrets/executable code.
- Avoid duplicate contracts: inspect existing orchestration, inference, provider, workflow, governance, security and schema modules before introducing types.
- Keep portable contracts under `framework/`; deployment bootstrap, secrets references, concrete provider/model adapters, persistence and operational wiring belong in Runtime modules.
- Do not make DMN or a particular AI model mandatory. Consider DMN as an optional decision-table interchange adapter only when interoperability requires it.
- Do not select a Decision Model by parameter count alone. Benchmark structured-output adherence, plan validity, capability selection, injection robustness, CPU/GPU latency, memory, throughput and cost.
- Deterministic fallback or clarification must remain available when model inference is disabled, unavailable, invalid or timed out.

## Decision Engine source-audit guardrails

Before adding decision/orchestration APIs, read `docs/architecture/DECISION_ENGINE.md` and `docs/architecture/DECISION_ENGINE_SOURCE_AUDIT.md`.

- Reuse existing graph and workflow contracts; do not add a parallel PlanGraph or workflow engine. The canonical declarative dependency/data-flow graph is `tech.kayys.andalus.workflow.graph.ExecutionGraph` with `GraphScheduler`. The separate `tech.kayys.andalus.execution.ExecutionGraph` is an executable-node API with different semantics; do not treat it as an alias or silently migrate callers between them. See `docs/architecture/EXECUTION_GRAPH_OWNERSHIP_AUDIT.md` before changing either surface.
- Keep graph-node readiness (`workflow.graph.GraphScheduler`) distinct from whole-execution admission/placement (`execution.control.ExecutionScheduler`). The legacy `tech.kayys.andalus.execution.ExecutionScheduler` is a third, graph-node scheduling API and must be audited independently before deprecation.
- Keep capability routing, model routing and agent routing as distinct responsibilities.
- Reuse CapabilityRegistry/CapabilityRouter for capability selection; do not create another capability catalog.
- Reuse InferenceProvider for model invocation; a DecisionModel SPI, if needed, is a narrow semantic adapter, not a second inference-provider abstraction.
- Reuse PolicyAuthorizationService for authorization, but do not confuse authorization with budget reservation/pricing or provider/model governance.
- Address InferenceService's non-exact prefix resolution through a compatibility-aware model resolver; never silently substitute a pinned model.
- Inventory existing policy, guardrail, workflow and inference contracts before introducing decision tables or a new rules engine. DMN remains optional.
- Add deterministic-only tests before optional model-assisted behavior.

## Existing DecisionEngine API ownership

- `andalus-harness` already defines an agent-turn `DecisionEngine` over `DecisionStrategy`/`AgentDecision`; preserve its action-selection semantics.
- `andalus-knowledge` already defines a knowledge-reasoning `DecisionEngine`; preserve its knowledge-domain semantics.
- Do not add another unqualified `DecisionEngine` or merge model routing into either existing API.
- Name new seams explicitly: model resolution/routing, optional Decision Model proposal, agent-turn decision, and knowledge reasoning.
- Policy-aware provider/model routing and deployment integrations belong in the Andalus runtime; add portable Framework contracts only when shared by multiple consumers.

## Inference planning implementation guardrails

- Reuse `andalus-inference-api`'s `InferencePlanner`, `DefaultInferencePlanner`, `InferenceRequirement`, `InferenceCandidate`, `InferencePlan` and `DefaultInferenceRuntime` before adding another model-selection abstraction.
- In `DIRECT` planning, requested model and provider IDs are exact hard constraints. Never treat a provider pin as a preference or silently substitute another provider.
- When no explicit target is supplied, candidate selection must be deterministic and independent of concurrent registry iteration order.
- `andalus-harness` and `andalus-inference-api` currently carry parallel inference-planner/runtime implementations for compatibility; keep provider-pin, ambiguity, deterministic-selection, and failure semantics aligned, and run the relevant tests in both modules when changing either copy.
- Keep adaptive optimization separate from feasibility checks; missing telemetry is unknown, not a zero-cost/zero-latency claim.
- Runtime adapters are responsible for populating candidate metadata from trusted provider/model registrations and enforcing deployment policy, privacy, budgets and resource constraints before dispatch.
- Preserve the provider-neutral, JDK-only dependency boundary of `andalus-inference-api`.
- `andalus-harness` currently contains compatibility copies of inference runtime classes that overlap `andalus-inference-api`; keep provider-resolution semantics aligned in both modules and do not reintroduce fallback for an explicitly pinned provider.

## Model catalog and provider bridge guardrails

Before changing provider/model discovery or inference candidate population, read `docs/architecture/MODEL_CATALOG_BRIDGE_SOURCE_AUDIT.md`.

- Reuse the existing `InferenceProvider`, `AndalusInferenceProviderAdapter`, `InferenceProviderAdapter` and CDI composition root; do not introduce a second invocation SPI or provider registry.
- Distinguish provider invocation composition from model catalog construction. The existing Quarkus producer composes execution adapters; it does not currently populate planner candidates.
- Preserve unknown model metadata explicitly. Never infer context limits, output limits, locality, cost, modalities, embedding-space identity, streaming, or structured-output support from model names or generic defaults.
- Catalog-derived `InferenceCandidate` values must carry `InferenceCandidateMetadata`; empty optional fields remain unknown and hard feasibility constraints must exclude them with explicit diagnostic reasons.
- Keep the legacy eight-argument `InferenceCandidate` constructor source-compatible. Its historical defaults apply only to legacy callers; planner checks for catalog-derived candidates must use declared metadata, never compatibility fallback fields.
- Apply unknown-aware behavior consistently in both `andalus-inference-api` and the `andalus-harness` compatibility copy; test context limits, locality, structured output and streaming in both modules.
- Require known locality for both LOCAL_ONLY and CLOUD_ONLY constraints; unknown is not equivalent to remote or local.
- Require trusted, provenance-aware declarations for hard capability and limit constraints.
- Evolve catalog-description contracts additively and preserve existing public candidate constructors/serialized representations until a migration plan is approved.
- Keep catalog discovery optional; exact pinned-model execution must remain possible without a discovered catalog.
- Keep AQLI optional and provider-agnostic.

## Typed provider model descriptor guardrails

- Use `tech.kayys.andalus.inference.catalog.ModelDescriptor` as the additive typed metadata snapshot; do not create a parallel model-description abstraction without an explicit source audit.
- Empty optional limits, locality, streaming support, and structured-output support mean unknown. Never replace unknown with standard defaults.
- Preserve exact provider/model identity and reject missing identifiers when adapting legacy `ModelInfo`.
- Treat `ModelMetadataProvenance` as source/freshness information, not as automatic proof that a declaration is trusted. Consumers must apply policy to provenance.
- Legacy `ModelInfo` adaptation may copy only its explicit identity, display name, and capability declarations. Do not infer metadata from model names or untyped metadata keys.
- Keep descriptors immutable snapshots; do not turn them into provider registries or invocation handles.
- Preserve the legacy `ModelInfo` constructor and provider SPI compatibility.

## Immutable model catalog snapshots

- Use `ModelCatalogSnapshot` as the immutable Framework value view over validated `ModelDescriptor` instances.
- Preserve composite (providerId, modelId) identity; shared model IDs across providers are valid and must remain distinguishable.
- Keep snapshot ordering deterministic and returned collections immutable.
- Do not put provider instances, discovery, refresh scheduling, atomic publication, stale-data policy, or provider-failure recovery in the Framework snapshot contract; these belong to the runtime composition root.
- A new snapshot must not mutate or invalidate an already published snapshot or an in-flight inference plan.
- Never resolve a model ID-only lookup by choosing the first provider; preserve all matches and require an explicit provider when ambiguous.

## Exact model registry semantics

- `DefaultModelRegistry` lookup is exact and case-sensitive after surrounding whitespace is removed from identifiers.
- Unknown model IDs must return empty; never fuzzy-match, infer a provider, or synthesize operational metadata from model-name patterns.
- Register aliases and model specifications explicitly. Static seed entries are configuration, not runtime provider availability or verified metadata.
- Keep provider discovery, health, refresh and last-known-good lifecycle in the runtime composition root.

## Model descriptor source SPI

- `ModelDescriptorSource` is optional and independent of the agent-execution `Provider` and inference invocation SPIs; do not require existing providers to implement discovery.
- Use `ModelDescriptorBatch` as the immutable complete response; an empty batch is a successful empty result, while incomplete discovery must fail exceptionally rather than publish a partial batch.
- Treat `sourceId` as a diagnostic source identity, never as a provider ID. Preserve explicit provider/model identity and descriptor provenance.
- Runtime owns timeouts, retries, source health, trust/freshness policy, atomic catalog publication and last-known-good retention.
- Keep descriptor source implementations free of runtime-specific dependencies in this module; provider API, operator configuration and verified registry adapters may implement the SPI independently.


## Inference planner candidate population lifecycle

- Use `DefaultInferencePlanner.replaceCandidates(...)` when replacing a complete discovered/catalog-derived population; do not emulate refresh with a sequence of registrations that can leave stale entries or expose a partial set.
- Candidate replacement is atomic with respect to planning: a plan observes one complete prior or next population.
- Reject duplicate candidate IDs in a replacement batch and leave the previous population intact on validation failure.
- Keep `registerCandidate` for intentional incremental/legacy registration; catalog refresh integrations should replace the full population.
- Keep the duplicate planner implementations in `andalus-harness` and `andalus-inference-api` behaviorally identical and test both.


## Inference provider lifecycle

- `DefaultInferenceRuntime.unregisterProvider(providerId)` removes a provider from future dispatch resolution and returns the removed adapter when present. Blank or unknown identifiers return an empty result.
- Unregistration does not cancel requests already dispatched to an adapter. Runtime hosts must drain in-flight work before releasing provider resources.
- A planned explicit provider pin remains a hard constraint at dispatch. If that provider has been unregistered, return provider-unavailable; never fall back to another provider that happens to support the model.
- Exact pinned-model execution must remain independent of model catalog discovery. Catalog metadata guides planning; runtime dispatch resolves the exact currently registered provider.
- Keep lifecycle and no-fallback semantics aligned and tested in both `andalus-harness` and `andalus-inference-api`.

## Provider health and availability guardrails

- Keep provider health observations separate from model descriptors/catalog metadata and from provider invocation registration. Do not add another provider registry or infer health from a successful catalog refresh.
- Use `ProviderHealthObservation` and immutable `ProviderHealthSnapshot` values. Missing, future-dated, and expired observations are `UNKNOWN`, never implicitly healthy.
- Keep host-owned probing, refresh scheduling, circuit breakers, and atomic snapshot publication outside the provider-neutral inference API. The API consumes a snapshot supplier and adds no scheduler or network dependency.
- Health policy is explicit: `DISABLED` preserves legacy behavior; `REQUIRE_KNOWN` allows fresh healthy/degraded states; `REQUIRE_HEALTHY` requires a fresh healthy state.
- Capture one immutable health snapshot and one evaluation instant per planning operation. Recheck the latest published snapshot at dispatch.
- Health-aware planning may exclude unhealthy candidates for unpinned AUTO/ADAPTIVE selection. An explicit model/provider pin that is unhealthy must fail with provider-unavailable; never substitute another provider.
- Apply the same health contract, policy, planner filtering, dispatch guard, and tests in both `andalus-inference-api` and `andalus-harness`.
- Provider-wide health is not model-specific readiness. Do not claim every model is healthy because its provider is healthy; add a distinct model-scoped contract only when a real use case requires it.

## API compatibility and dependency governance

Follow `docs/governance/API_COMPATIBILITY_AND_DEPENDENCY_GOVERNANCE.md` for public API classification, compatibility review, dependency direction, Maven enforcement rollout, and coordinated Framework/Runtime releases.

- Treat public APIs, SPIs, serialized events/schemas, configuration, and persisted representations as compatibility-sensitive.
- Framework must remain independent of the Runtime repository and keep infrastructure/vendor types out of neutral contracts.
- Do not introduce speculative global Maven bans before M0 inventories module categories and existing dependency conflicts.
- Record compatibility impact, downstream consumers, migration guidance, and conformance tests in every public-contract change.


## Inference compatibility-copy guardrail

- `andalus-harness` currently carries compatibility copies of the provider-neutral inference package. Keep those copies byte-for-byte aligned with `andalus-inference-api` while that compatibility arrangement remains approved.
- Run `python3 scripts/check-inference-compatibility-parity.py` after changing inference production sources or the shared planning tests. CI runs this check before the Maven build.
- After packaging, run `python3 scripts/check-inference-artifact-compatibility.py` to verify the compiled compatibility classes and detect duplicate entries inside either JAR. This does not replace downstream dependency-tree/classpath validation.
- Keep Harness-specific integration/runtime tests distinct; do not force test-tree symmetry.
- Do not delete or relocate compatibility classes until the M0/M1 inference migration plan and an ADR document artifact/JAR evidence, downstream consumers, source/binary/serialization compatibility, deprecation window and migration path.


## Coordinated Andalus foundation consolidation

The active foundation workstream is coordinated across `andalus-ai/andalus-framework` and `andalus-ai/andalus`; both repositories should progress in parallel.

- Framework owns portable contracts, reusable semantics and framework-level implementations. Runtime owns deployment, CDI composition, concrete persistence/provider adapters and operational orchestration.
- Make each change in its owning repository. When a contract and its runtime implementation must evolve together, use paired PRs with compatible API assumptions and migration notes.
- Validate Framework and Runtime independently, then run the cross-repository compatibility gate against pinned revisions. Do not claim integration success from a single-repository build.
- Keep Aljabr and downstream products outside this foundation consolidation workstream.
- Preserve public/binary compatibility and persisted formats. Before removing or relocating a contract, map declarations, implementations, imports, CDI/service-loader wiring, resolved artifact/JAR contents and downstream consumers.
- Reuse existing contracts and lifecycle/registry abstractions; do not create parallel plugin, capability, checkpoint, execution-context or cancellation APIs merely to bypass an unfinished dependency change.
## Quarkus platform compatibility

- The optional Quarkus integration modules currently align to Quarkus 4.0.1 through the repository root `quarkus.platform.version` property.
- This version alignment does not make Quarkus a Framework-wide runtime requirement. Keep foundational contracts and portable modules free of Quarkus/CDI dependencies; only explicitly named integration/adapter modules may use them.
- Keep Quarkus BOM and any Quarkus Maven plugin versions aligned. Prefer BOM-managed extension versions and do not independently pin platform components to bypass migration failures.
- For major upgrades, follow `docs/architecture/QUARKUS4_MIGRATION.md`. Validate each Quarkus adapter and its tests separately from the plain-Java modules.
- Do not make the Quarkus integration mandatory for consumers of portable Framework artifacts. Preserve optional dependency and module boundaries.


## Provider invocation identity

- Use Framework `ProviderInvocationContext` for one actual provider stream call; do not use agent execution ID as the invocation ID.
- Generate a fresh invocation ID for every provider dispatch, including ReAct follow-up/tool rounds.
- Keep unknown model ID, model revision, and standalone execution ID explicitly absent; never infer them from provider names, aliases, prompts, or model output.
- Preserve the legacy `Provider` SPI through the context-aware overload's default delegation. Adapters that require provider-side attribution must explicitly override the context-aware method.
- Usage emitted through a provider invocation callback is scoped to that invocation; aggregate agent listener usage is not authoritative per-call usage.
- Invocation identity is correlation metadata, not authorization. It must not contain prompts, credentials, tenant claims, or budget scopes.
- Do not claim hard budget enforcement until trusted runtime identity, authoritative invocation-scoped usage, conservative reservation, and durable reconciliation are wired and tested.


## Durable agent execution recovery guardrails

Before changing agent pause, resume, retry, checkpoint, or recovery behavior, read `docs/architecture/EXECUTION-RECOVERY-CONSUMER-MAP.md`, ADR-0002, ADR-0003 and ADR-0004.

- Reuse `andalus-execution-api`'s immutable `ExecutionCheckpoint` and `CheckpointStore` as the portable checkpoint envelope and persistence port. Do not add a second generic checkpoint store or another recovery SPI without a documented consumer gap.
- Keep Runtime-specific agent execution DTOs, codecs, durable stores, transaction boundaries, recovery workers, agent-definition revision resolution, provider configuration resolution, leases/fencing and tool invocation ledgers in the Runtime repository.
- Do not treat `ExecutionDurableState`/`ExecutionCursor`, `ExecutionState`, `ExecutionStatus`, `ExecutionLifecycle` and `ExecutionLifecycleState` as interchangeable. Map each contract to its actual consumers before selecting or changing a canonical lifecycle model.
- `CheckpointRestorer` is a generic adapter seam, not proof that an agent execution can be resumed. Do not pass it a fabricated durable state or a generic workflow cursor as a substitute for a ReAct continuation state.
- `ResourceLease` is a physical-resource reservation contract, not an execution-worker lease or fencing token. Do not reuse it for worker fencing without proving its semantics and consumers.
- `ModelRegistry` and `ModelDeploymentRegistry` describe model metadata and currently registered live deployments. They do not provide immutable historical provider/model configuration revisions; never persist provider instances or assume a current deployment recreates an old run.
- `ToolResolver` resolves current tools. It does not by itself provide version pinning, idempotency, side-effect reconciliation or an invocation ledger.
- `AgentDefinition` is a definition value, not a revision repository. Its metadata version and identity must not be mistaken for a durable immutable content revision unless the host's persistence contract proves that guarantee.
- Resume revalidates current caller authorization and tenant ownership. Checkpoint data is never an authorization grant; secrets are re-resolved from the host.
- Keep pause cooperative and fail closed when a complete continuation cursor or side-effect reconciliation is unavailable.


## Cross-project ownership: Andalus and Gamelan

See [ADR-0004 — Agent and workflow ownership](docs/architecture/ADR-0004-agent-workflow-ownership.md).

- Andalus owns agent semantics and agent execution: agent definitions/lifecycle, reasoning, planning, delegation, model/provider routing, tools, MCP/A2A, memory, conversation context, agent budgets and agent-specific observability.
- Gamelan owns general workflow semantics and durable orchestration: workflow definitions/compilation, typed graph ports, run lifecycle, scheduling/dispatch, worker coordination, durable history/checkpoints, recovery, generic retry/deadline/cancellation/suspension, joins and dynamic child executions.
- Andalus MUST remain usable without Gamelan. Gamelan MUST remain usable without Andalus.
- Integrate through explicit, versioned adapter contracts. Do not add Gamelan dependencies to portable Andalus framework contracts or Andalus agent domain types to Gamelan framework contracts.
- Before adding an execution, graph, lifecycle, checkpoint, scheduler, retry, cancellation, memory or observability abstraction, inspect both repositories and existing adapters. Extend the authoritative owner's contract instead of creating a parallel implementation.
- Keep agent invocation lifecycle distinct from workflow run lifecycle; agent memory distinct from workflow state; agent reasoning/provenance graphs distinct from durable executable workflow graphs.
- Wayang owns business-facing authoring and composition; it must not reimplement either runtime's authoritative execution lifecycle.


The cross-project overlap register is [CROSS_PROJECT_CAPABILITY_CONSOLIDATION.md](docs/architecture/CROSS_PROJECT_CAPABILITY_CONSOLIDATION.md). It identifies the existing `andalus-engine` and `andalus-workflow` graph/scheduler/workflow APIs as consolidation candidates. Do not add or remove workflow APIs until their consumers and migration paths are mapped.


## Health contract boundary guardrails

- Read `docs/architecture/ADR-0005-health-contract-boundary.md` before changing `tech.kayys.andalus.health` or the `andalus-observability` module dependency graph.
- Reuse and evolve the existing `HealthCheck`, `HealthRegistry`, `HealthResult`, `HealthStatus`, `ReadinessCheck` and `LivenessCheck` surface; do not add a parallel health registry or duplicate health package.
- Do not assume `andalus-observability` is a portable contract artifact. Its POM includes engine, Quarkus Arc, Mutiny, Micrometer, OpenTelemetry, CDI and MicroProfile Config dependencies; keep the health contract free of these types and dependencies.
- Do not remove `quarkus-arc` from `andalus-observability` as a one-line cleanup: `DefaultProvenanceStore` uses `@ApplicationScoped` and `@DefaultBean`, and `AdapterRoutingMetricsCollector` uses CDI and MicroProfile Config. Separate adapter wiring only with a complete consumer and packaging map.
- Before choosing a destination for a portable health API, verify the full dependency graph and public API surface of `andalus-extension`, `andalus-core` and `andalus-spi`. `andalus-core` currently depends on `andalus-spi`, whose public signatures expose Mutiny; do not describe it as JDK-only.
- `andalus-health-api` is the portable health contract artifact. Keep it free of compile/runtime dependencies; only JDK types belong in its public signatures. Do not move legacy classes into it or add Quarkus/CDI/MicroProfile/Mutiny/metrics/tracing dependencies.
- Preserve existing health type source/binary compatibility with adapters and a deprecation window. Do not repurpose `name()` or `isEnabled()` as stable component ID or aggregation policy.


### Health readiness evaluator guardrails

- Use `andalus-health-api` for portable health identity, observation and readiness evaluation; do not create a second health registry or move the legacy `tech.kayys.andalus.health` types.
- Keep `HealthReadinessEvaluator` pure and deterministic: callers supply descriptors, latest observations and one evaluation instant. Do not add clocks, probing, scheduling, I/O, persistence, CDI or transport dependencies.
- Only enabled REQUIRED components gate readiness. Missing, stale, future-dated and non-UP required observations fail closed; unknown activation on a required component also blocks.
- OPTIONAL and DIAGNOSTIC_ONLY components remain visible but non-blocking. DISABLED activation or policy is excluded. Do not collapse these policy states into probe status.
- Reject duplicate descriptor IDs, duplicate observation IDs and observations for undeclared components; never silently choose one or count duplicate observations.
- Keep per-component evaluation state separate from its `blocksReadiness` decision so optional unhealthy observations remain visible without making the aggregate not-ready.
- Preserve the JDK-only production dependency boundary and keep all public API additions in `docs/governance/api-surface-inventory.json` as candidate until compatibility/release policy is approved.


### Legacy health compatibility adapter guardrails

- Keep `LegacyHealthObservationAdapter` in `andalus-observability`; dependency direction is legacy/adapter artifact to `andalus-health-api`, never the reverse.
- Preserve the legacy `HealthCheck`, `HealthResult` and `HealthStatus` source/binary surface. Do not change `HealthCheck.name()`, `isEnabled()`, legacy status constants, record components or factory semantics as part of adapter work.
- Require a host-supplied `HealthComponentDescriptor`; never derive stable IDs from check names, URLs, class names or implementation details.
- Preserve `DEGRADED` as `HealthObservationStatus.DEGRADED`. Do not map it to `UP` or `DOWN`; required non-UP observations must continue to fail readiness.
- Require explicit positive freshness and sanitizers for both legacy messages and arbitrary object-valued details. Never stringify arbitrary detail values by default or forward raw legacy diagnostics to endpoints/telemetry.
- Do not infer descriptor activation or aggregation policy from `HealthCheck.isEnabled()`; host integration must reconcile legacy enablement with host-owned activation policy explicitly.
- Add tests for each status mapping, timestamp/freshness behavior, sanitization, null/invalid legacy values and readiness semantics. Update ADR-0005 and the API-surface inventory for public adapter changes.
