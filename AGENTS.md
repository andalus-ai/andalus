# Repository guidance for AI coding agents

This file applies to the entire Andalus monorepo. Read `framework/DEVELOPMENT_GUIDELINES.md` before making Framework contract or cross-layer architectural changes.

## Repository role

- This repository contains both the reusable Framework and deployable Runtime as logically separated Maven layers.
- Portable contracts and reusable domain-neutral capabilities belong under `framework/`; concrete execution, adapters, integrations, APIs, CLI, deployment and operational wiring belong in their corresponding repository modules.
- Do not create a second public contract in Runtime when Framework already owns that concept. If a contract is missing, review the Framework change first.

## Maven publication ownership

- `andalus-ai/andalus` is the canonical source, Maven reactor, and publisher for Framework and Runtime artifacts. Do not publish new artifacts from the archived `andalus-ai/andalus-framework` repository.
- Keep release and snapshot distribution endpoints aligned with the values actually declared by the root POM and the root publisher workflow; the current endpoint is `https://maven.pkg.github.com/bhangun/andalus`, with Maven server id `github`. `andalus-ai/andalus` is the canonical source repository, but its owner is not currently the Maven package owner. Do not migrate the endpoint without package inventory, consumer validation and an explicit compatibility plan.
- Before changing artifact coordinates, package endpoints, or release workflows, inspect internal and external consumers and document a compatibility/migration plan. Never delete legacy package versions as a cleanup shortcut.
- Run `python3 scripts/verify-canonical-publication.py` after changes to the root POM or Maven publish workflow.

## Before changing code

1. Inspect the target module's `pom.xml`, README, source packages and tests.
2. Trace callers and implementations across Framework and Runtime modules for public API or lifecycle changes.
3. Check whether the target module is part of the root Maven reactor. Some modules may be intentionally excluded; do not silently enable them.
4. Prefer the smallest change that fixes the problem. Avoid unrelated refactors and broad dependency upgrades.
5. Never assume a dependency, service, database, broker or external provider is available in every deployment.

## Architecture rules

- Keep HTTP/gRPC/CLI transport concerns in API or CLI modules; do not move transport dependencies into framework contracts.
- Keep Quarkus/CDI wiring, persistence, queues, provider adapters and infrastructure-specific implementations in runtime modules.
- Depend on framework APIs rather than duplicating framework behavior.
- Keep module dependencies acyclic and as narrow as possible. Avoid depending on another module's internal packages.
- Preserve tenant, user, security and execution identity across asynchronous boundaries. Never use a null tenant or user as an implicit production default.
- Treat checkpoints, retries, cancellation, approval and resumption as durable lifecycle concerns; document their consistency and idempotency behavior.
- Read `docs/architecture/EXECUTION_OWNERSHIP_CONSOLIDATION.md` before changing execution APIs, graph scheduling, lifecycle, checkpointing or recovery.
- Keep `andalus-execution-api` as the portable invocation/lifecycle contract owner and `andalus-execution-core` as its reusable default pipeline implementation. Do not create parallel invocation pipelines in Runtime.
- Treat `andalus-engine` graph/node scheduling and its legacy `ExecutionEngine` facade as a distinct compatibility model, not as the authoritative agent lifecycle or durable recovery engine. Do not merge/delete/relocate its public types without a consumer inventory and compatibility plan.
- Runtime Core owns host orchestration, durable execution state, checkpoint transactions, leases/fencing, provider/tool revision resolution and ReAct continuation. Framework contracts and in-memory implementations are not proof of host durability.
- Keep graph scheduling, agent invocation and external workflow-engine execution distinct at explicit adapter boundaries. Never infer that their lifecycle enums or state stores are interchangeable.
- Do not log prompts, secrets, credentials, tokens, personal data or full tool payloads by default.

## Neutral platform and optional integration rules

- Andalus is a neutral agentic platform. Do not make Framework or the default Runtime distribution depend on a particular application/product, inference engine, workflow engine, database, broker, vector store, identity provider, or local developer tool.
- AQLI, Gamelan, MCP, storage engines, provider implementations, and other infrastructure integrations remain optional adapters. Keep their types and dependency graphs out of generic contracts and the base SDK unless the contract is genuinely backend-neutral.
- Keep agent-aware workflow policy, attribution, memory enrichment and tenant resolution in the Andalus-owned `AgentWorkflowFacade`, layered over `AgentWorkflowService`. `AgentGamelanService` is a compatibility bridge: retain its SDK-typed public methods, and do not add new backend-neutral behavior or SDK dependencies to the facade.
- Every new run-ID lifecycle, status or history operation must carry the trusted tenant through `AgentWorkflowFacade` → `AgentWorkflowService` → `WorkflowBackend`. Tenant-bound SPI defaults must fail closed; never fall back to legacy run-ID-only methods. Adapters must verify tenant ownership against their authoritative storage/transport scope before accessing a run.
- Do not add new application call sites for run-ID-only `AgentWorkflowService` methods; those compatibility overloads are deprecated and fail closed. Legacy Gamelan SDK-typed methods may remain for compatibility only when they verify `WorkflowTenantContext` against the configured client tenant before any SDK access.
- Generic discovery must use registered runtime services and declared descriptors. Never scan a developer's workspace, assume a source checkout layout, invoke a provider-specific CLI, or fabricate a default provider/model in a generic API.
- Treat no provider configured as a valid minimal deployment. Distinguish empty, unavailable, stale, and failed catalog states; do not hide backend failure behind a synthetic provider.
- Keep product catalogs, product-shell navigation, vertical workflows, tenant business rules, and domain persistence in consuming applications or clearly optional integration modules unless multiple unrelated consumers prove the abstraction belongs in Andalus.
- Optional modules must be removable without startup-time network/process side effects, missing CDI beans, classpath linkage failures, or accidental transitive dependencies.
- Anonymous/local-development invocation must be an explicit deployment policy. Production tenant-scoped operations fail closed when authenticated subject or tenant context is missing.
- Pin external source bootstraps to immutable tags/commit SHAs for CI and release. Keep toolchain versions and dependency manifests consistent across CI, publish, release, and documentation workflows.
- Before extracting or moving product/backend-specific code, trace public API consumers, dependency trees, persisted formats, and tests; provide a compatibility/deprecation plan.

## Java and Maven

- Follow the Java version and Maven configuration declared by the repository; currently the parent POM targets Java 25.
- Use the Maven Wrapper (`./mvnw`) rather than relying on a locally installed Maven version.
- Keep dependency versions in parent dependency management/BOMs where practical. Do not add an ad-hoc version if the project already manages it.
- Avoid adding direct dependencies to Quarkus or infrastructure libraries in modules that should remain framework-neutral.
- Do not change artifact coordinates, publishing destinations, module membership or release versions without checking all affected modules and documenting the migration.
- CI, publishing and Javadoc workflows must build Framework and Runtime through the root reactor; do not clone or install a second Framework repository. When an external consumer needs Framework artifacts, publish them from this repository's Framework modules using the shared version and release policy. Do not add new `tech.kayys.andalus:andalus-aqli-sdk` dependencies. The gRPC module does not need it; remaining legacy API/CLI consumers must be migrated separately. New AQLI integrations use canonical `tech.kayys.aqli` coordinates. The Framework A2UI module's `tech.kayys.andalus:andalus-aqli-sdk` dependency is a separate, currently unverified artifact (different group, artifact, package namespace, and build from AQLI's Gradle `tech.kayys.aqli` SDK); do not use it as evidence that AQLI publishes the legacy platform facade or as a dependency to restore.
The Runtime repository itself also has no `andalus-aqli-sdk` reactor module or source producer, despite declarations in `api/andalus-sdk`, REST and CLI. Its historical package publication owner changed from `workkayys/andalus` to `andalus-ai/andalus`; the former source repository is unavailable for verification. Treat the 1.0.0-SNAPSHOT binary as externally sourced/unverified until an authenticated package inventory or original producer workflow is inspected. Do not remove remaining consumers or recreate the artifact based only on source-tree absence.

## Tests and quality

- Add or update unit tests for behavior changes and regression tests for bug fixes.
- Add integration or contract tests when changing module boundaries, persistence, messaging, APIs, provider adapters or framework/runtime compatibility.
- Test failure paths: timeout, cancellation, retry, duplicate delivery, invalid state transition, unavailable dependency and partial failure where relevant.
- Do not weaken, skip or delete tests merely to make a build pass. Explain any unavoidable exclusion.
- Run the narrowest relevant module tests first, then the appropriate reactor verification. Record commands and results; do not claim tests passed if they were not run.

## API and compatibility

- Treat published interfaces, DTOs, event schemas, configuration keys and persisted checkpoint formats as compatibility-sensitive.
- Prefer additive changes. For breaking changes, provide migration notes and a compatibility/deprecation plan.
- Validate untrusted input at boundaries. Apply authorization before invoking tools or mutating external state.
- Keep error responses structured and avoid exposing internal stack traces or secrets to callers.

## Documentation and completion

- Update the affected module README and examples when public behavior or configuration changes.
- Document new configuration, permissions, external dependencies, operational implications and migration steps.
- In the final change summary, list changed modules, tests actually run, known limitations and any cross-layer migration required.


## Model orchestration ownership

The approved target architecture is documented in `docs/architecture/MODEL_ORCHESTRATION.md`.

- Andalus owns cross-provider application-level provider/model catalogs, capability matching, routing modes, policy evaluation, budget reservation/reconciliation, workflow planning, fallback/escalation policy, and normalized usage/decision telemetry.
- Keep this subsystem application- and runtime-neutral. Do not add Cifr, Farabi, Dalang, Kabayan, browser, desktop, or multimedia product workflows to the neutral runtime.
- Support `AUTO`, `CAPABILITY`, `PINNED_MODEL`, and `PREFERRED_MODEL` routing. A pinned model is a hard constraint; never silently substitute another provider/model. Fallback requires explicit permission and must be observable.
- Validate explicit model selections against capability, modality, context, policy, budget, provider allowlists, and runtime availability. Pinning never bypasses security, privacy, or hard budget limits.
- Separate model capability, runtime capability, application requirement, and operational constraint. Capability claims must be backed by provider/runtime declarations and versioned metadata.
- Keep provider credentials in a secrets facility; model/provider configuration stores references only. Do not log prompts, credentials, tokens, private content, or full tool payloads by default.
- AQLI is an optional execution backend. It owns its local model inventory/lifecycle, inference execution, admission, scheduling, batching, hardware/device operations, and runtime telemetry. Aljabr owns reusable ML/compute primitives. Do not make Andalus depend on AQLI or Aljabr for all model invocation.
- Before adding or changing public model contracts, inspect `framework/` for the canonical contract owner. Runtime transport/CDI/provider implementations belong here; reusable transport-neutral contracts belong in the framework.
- Model workflow nodes may invoke authorized application tools, retrieval, deterministic computation, validation, and human approval. Model routing must not grant tool permissions.
- Track requested and resolved provider/model/version, routing mode, policy decision, fallback reason, estimated and actual usage, and cost with tenant-aware privacy controls.
- Keep implementation phased: contracts/taxonomy, registries, gateway/routing, policy/budgets, workflow DAG, adaptive orchestration, then ecosystem adoption. Do not claim a phase is implemented based on documentation alone.


## Runtime model catalog lifecycle guardrails

- Use Framework-owned `ModelDescriptorSource`, `ModelDescriptorBatch`, `ModelDescriptor`, and `ModelCatalogSnapshot`; do not create runtime duplicates of these contracts.
- Keep source discovery optional and independent from the agent-execution `Provider` or inference invocation SPI. A source ID is diagnostic identity, not a provider ID.
- Refresh sources independently and retain each source's last-known-good complete batch on failure, timeout, null response, or source identity mismatch.
- Treat an empty successful batch as authoritative removal for that source; never treat failure as an empty catalog.
- Publish immutable catalog generations atomically only after validating the aggregate candidate. Cross-source duplicate provider/model identities must not be resolved by iteration order or silent overwrite.
- Preserve unknown metadata and provenance. Do not infer capabilities, limits, locality, pricing, availability, or model identity from model names or invocation-provider IDs.
- Do not expose raw provider exception messages in diagnostics; avoid logging prompts, secrets, credentials, tokens or endpoint authorization data.
- Keep refresh scheduling, freshness/trust policy, provider health, availability checks, and last-known-good retention in the runtime/host lifecycle, not in Framework value contracts.
- Do not add a mandatory provider discovery method to existing invocation SPIs. Applications without descriptor sources must remain able to start and execute explicitly pinned invocations through their existing execution path.
- Test independent source failures, timeout, authoritative empty results, duplicate source IDs, aggregate identity conflicts, immutable publication, and concurrent refresh behavior.


## Catalog-to-planner projection guardrails

- Use `ModelCatalogCandidateFactory` to project Framework catalog descriptors into Framework `InferenceCandidate` values; do not create duplicate catalog or candidate contracts.
- Preserve exact composite provider/model identity. The same model ID declared by multiple providers remains multiple candidates; never select a provider by iteration order.
- Copy only explicitly declared capabilities, limits, locality, streaming and structured-output metadata. Unknown values remain empty in `InferenceCandidateMetadata`.
- Preserve descriptor provenance as diagnostic candidate metadata; do not treat provenance as proof of trust or availability.
- A catalog candidate is a planning declaration, not an invocation handle. Dispatch must independently validate exact provider registration and model support, plus policy and authorization.
- Keep explicit pinned invocation independent of catalog discovery; do not silently substitute a provider/model when catalog data is absent or stale.
- Keep the runtime candidate projection deterministic and side-effect free. Do not perform provider health checks, network discovery, or model loading while projecting a snapshot.


## Catalog-backed inference planning guardrails
- Exclude descriptors whose provenance expiry is at or before candidate projection time; non-expiring declarations remain eligible. Expired descriptors may remain in snapshots for diagnostics but must not satisfy planning constraints.

- Derive planner candidate IDs from the exact `(providerId, modelId)` tuple using Framework's `InferenceCandidate.candidateIdFor`; never concatenate IDs with an unescaped delimiter because provider/model identifiers may themselves contain that delimiter.

- Use `ModelCatalogPlanningBridge` to project the published `ModelCatalogManager` snapshot into the existing Framework `DefaultInferencePlanner`; do not add another planner or model registry.
- The embedding host owns planner construction and refresh timing. The bridge must not start background schedulers or make catalog discovery mandatory.
- After a successful or partially failed source refresh, project the manager's published snapshot (including last-known-good source batches) and atomically replace the full planner candidate population.
- Use Framework's `replaceCandidates` operation, not repeated `registerCandidate` calls, so removed models do not remain as stale candidates and planning never sees a partially refreshed population.
- Keep provider invocation availability separate from catalog metadata. Dispatch must validate exact provider ID and model support using the invocation runtime; no silent fallback for pinned requests.
- Preserve pinned-model invocation paths when the catalog is empty, stale, or unavailable.

## Provider health and model-orchestration telemetry

- Keep provider health publication in the runtime through Framework's immutable `ProviderHealthSnapshot`; do not duplicate Framework health contracts.
- Health observations are provider-level operational signals with explicit validity windows. Expired, future-dated, and missing observations resolve to UNKNOWN.
- Health publishers must publish complete immutable snapshots atomically. Reject duplicate provider IDs before changing the published snapshot.
- Do not infer provider health from model catalog refresh, model metadata, or successful registration. Provider probes/adapters own the observation source; the runtime manager owns publication only.
- Do not add implicit network probes, timers, or startup refresh behavior to the health manager. Probe cadence and policy are deployment-owned.
- When health enforcement is enabled, inject the same snapshot supplier into planner and dispatch runtime and configure an explicit Framework `ProviderHealthPolicy`. Preserve compatibility with enforcement disabled unless an operator opts in.
- Metrics are diagnostic and must never affect routing, dispatch, health publication, or budget decisions. Use the existing `Metrics` abstraction; do not introduce a second metrics backend.
- Metric labels must be bounded enums/categories only. Never tag provider/model/tenant/request IDs, prompts, credentials, or arbitrary exception messages. Use traces or access-controlled structured observations for detailed diagnosis.
- Instrument authoritative call sites for routing outcomes, dispatch outcomes/latency, backend-reported token usage, budget decisions, and effective provider-health state. Do not report estimates as actual usage.

## Model usage and pricing guardrails

- Provider usage must be normalized into ModelUsage and retain its source (PROVIDER_REPORTED or RUNTIME_ESTIMATED); never relabel estimates as actual provider usage.
- Pricing is operator-supplied, exact-identity, effective-dated metadata. Do not infer rates from model names, provider defaults, public web prices, or catalog descriptors.
- Resolve pricing by exact provider ID, model ID, optional revision, currency, and usage observation time. No fuzzy lookup, provider fallback, or revision substitution.
- Reject overlapping pricing validity intervals for the same exact identity. Keep historical rates available for delayed usage reconciliation.
- Treat cached input and reasoning output counts as subsets of their parent token totals; do not double-count them.
- If a usage category has no explicit applicable rate, cost is UNKNOWN/INCOMPLETE, never zero. Hard monetary budgets must not approve an unknown unbounded cost unless an explicit policy says how to reserve it.
- Cost calculations use decimal arithmetic and retain currency. Do not sum different currencies without an explicit FX source, rate timestamp, and conversion policy.
- Keep the pricing calculator separate from durable usage storage and hierarchical budget enforcement. Production reservation/reconciliation requires idempotency and atomic transactions across applicable budget scopes.


## Durable model usage and budget ledger

- Keep model pricing calculation separate from usage persistence and budget enforcement.
- Use UsageAccountingStore as the runtime persistence contract; do not create a duplicate Framework inference API or reuse the tool-budget ledger for monetary model budgets.
- A production implementation must provide durable cross-process idempotency and atomic reservation/reconciliation across every applicable organization, tenant, project, application, agent, session, and task scope.
- Reserve all scopes in one transaction with deterministic lock ordering. A failure at any scope must leave all scopes unchanged.
- Persist unknown/incomplete priced usage without converting it to zero; keep its reservation held until explicit resolution/reconciliation.
- Reconcile actual cost, not reserved cost. Record overruns rather than truncating them; release only the unused reservation.
- Enforce exact currency equality. Do not aggregate currencies without explicit FX provenance and policy.
- Do not claim budget enforcement is production-ready until a durable transactional store, schema migrations, multi-instance concurrency tests, idempotency tests, and provider lifecycle integration are present.
- Do not ship a process-local or no-op store as a production CDI default.
\n\n## JDBC model usage ledger\n\n- Use the transactional JDBC store backed by the host DataSource; never use process-local state for monetary budget enforcement.\n- Apply versioned database migrations in production. initializeSchema is for controlled tests/development only.\n- Configure budgets through an authenticated operator path; never let model output choose budget limits or scope identities.\n- Preserve deterministic scope lock ordering, exact currency matching, durable idempotency, and transactionally atomic multi-scope updates.\n- Unknown/incomplete pricing persists a usage event with no amount and keeps its reservation held.\n- Validate concurrency and idempotency against PostgreSQL before enabling hard budget gates.\n

## API compatibility and dependency governance

Follow `docs/governance/API_COMPATIBILITY_AND_DEPENDENCY_GOVERNANCE.md` for public API classification, compatibility review, dependency direction, Maven enforcement rollout, and coordinated Framework/Runtime releases.

- Treat Java APIs, REST/gRPC schemas, configuration keys, events, and persisted checkpoint/state formats as compatibility-sensitive.
- Framework owns portable contracts; Runtime consumes Framework public artifacts and must not copy Framework types or depend on implementation internals.
- Do not introduce speculative global Maven bans before M0 inventories module categories and existing dependency conflicts.
- Record compatibility impact, downstream consumers, migration guidance, and tests in every public-contract change.


## Coordinated Andalus foundation consolidation
## API and dependency governance

## Platform REST and gRPC API ownership

- The REST POM still declares `andalus-aqli-sdk`; the gRPC POM removed that dependency on 2026-12-10 while `AndalusGrpcService` retained its legacy AQLI/client/command/workbench imports. Do not infer that the remaining REST dependency is a verified owner of all those types: inspect the artifact/source before using it as a migration shortcut.
- The Framework `andalus-command` module's exclusion from the default reactor and its parent mismatch predate the Wayang-to-Andalus rename; the same orphaned module existed as `wayang-command` before the rename.

- Follow `docs/architecture/PLATFORM_REST_GRPC_API_OWNERSHIP.md` before changing platform status/readiness, product catalog/profile, SDK-boundary, or command/workbench APIs.
- REST `PlatformResource`/`CommandResource` and gRPC `AndalusGrpcService` currently share legacy `tech.kayys.andalus.client` / command / workbench facade types that are absent from the current Runtime source tree. Framework's `andalus-command` contains a legacy AQLI-bound facade and filtering helpers, not an authoritative host command registry. It is also absent from the default Framework Maven reactor; its child POM parent version is inconsistent with the inspected parent POM, and its imports have no declared dependencies in that POM. Do not consume it until its intended publication/build status and missing type ownership are resolved.
- The current `tech.kayys.andalus.sdk.client.AndalusClient` is a different agent/provider/project/session SDK; it is not a replacement for platform status, readiness, product-profile, or command-discovery semantics.
- Migrate REST and gRPC together over shared application services/ports owned by the domain/runtime layer. Keep transport adapters thin; Runtime Core must not depend on REST, gRPC, or the client SDK.
- Establish authoritative status/readiness contributors, product-catalog ownership, SDK-boundary metadata source, command registry, authorization and tenant-scope behavior before implementing adapters.
- Before defining aggregate readiness, inventory every current MicroProfile `@Readiness` and `@Liveness` contributor across runtime modules, including exact response names, registration gates, optional-capability semantics and failure-data redaction. Do not treat diagnostic-only health checks as mandatory capability gates or maintain a parallel hand-written registry; see the complete source inventory in `docs/architecture/PLATFORM_REST_GRPC_API_OWNERSHIP.md`. Do not fabricate fallback catalogs, profiles, commands, or readiness values.
- Keep readiness component identity, host capability enablement, requirement policy and observed MicroProfile Health status as separate dimensions. Apply `docs/architecture/READINESS_COMPONENT_IDENTITY_AND_POLICY.md` before introducing aggregate readiness DTOs, registries or REST/gRPC/CLI adapters. Its proposed IDs are provisional; do not adopt them as public API until host capability ownership and native-health migration are verified.
- Preserve existing REST paths and protobuf service/method/message/field identities. Any deprecation or wire change requires a consumer inventory, compatibility tests, and a migration window.
- Do not add `andalus-aqli-sdk` to gRPC as a compile workaround; use canonical optional `tech.kayys.aqli` integrations only when an actual AQLI adapter is required.


- Follow `docs/governance/API_COMPATIBILITY_AND_DEPENDENCY_GOVERNANCE.md` for public API, wire-schema, configuration and dependency changes.
- Review `docs/governance/DEPENDENCY_OWNERSHIP_REVIEW.md` before changing REST/gRPC transport boundaries, the Runtime SDK dependency set, or Framework contract dependencies.
- Keep server composition separate from independently consumable protocol contracts. Do not extract modules or remove dependencies without tracing public signatures, resolved Maven dependencies and consumers.
- Treat `api/andalus-api-grpc/src/main/proto/andalus_api.proto` as a compatibility-sensitive wire contract. Preserve field numbers and existing RPCs; use additive/versioned migrations and generated-code compatibility tests.
## Andalus-only consolidation workstream

The active plan is `docs/architecture/FOUNDATION-CONSOLIDATION-PLAN.md` and governs the Framework and Runtime layers in this monorepo.

- Framework owns portable contracts and reusable domain-neutral capabilities; Runtime owns deployment, CDI, persistence, provider adapters and operational orchestration.
- Make changes in the module that owns the concern. For cross-layer changes, validate the root Maven reactor and relevant module-level compatibility tests before claiming integration success.
- Do not edit Aljabr or downstream product repositories as part of this workstream.
- Preserve public compatibility: map imports, CDI wiring, service loaders, reflection/native-image metadata, configuration, serialization and published artifact exposure before removing or relocating a type.
- Prioritize duplicate-contract ownership, plugin/capability lifecycle correctness, then checkpoint/recovery authority. Avoid broad package moves or artifact-coordinate changes without consumer evidence.
- Keep Andalus product-neutral and retain embedded, sidecar and remote hosting options; MCP/A2A are interoperability boundaries, not mandatory internal transport.


## Checkpoint API ownership and migration guardrails

Before changing execution checkpoint or recovery code, review the cross-layer consumer map in
`framework/docs/architecture/EXECUTION-RECOVERY-CONSUMER-MAP.md` and ADR-0002 in the
Framework layer.

- The current `tech.kayys.andalus.execution.CheckpointStore` used by `AgentExecutionService`
  is the Framework `andalus-runtime-spi` contract carrying `String executionId ↔ AgentContext`.
  Do not redeclare this FQN or introduce another Runtime-owned interface with the same semantics.
- Runtime's `ExecutionCheckpointStore` and `ExecutionCheckpoint` are a distinct lifecycle model.
  Keep the difference explicit until an approved migration replaces it; do not conflate the two
  stores by name.
- Reuse the versioned `AgentContextCheckpointCodec`, `ExecutionCheckpointEnvelopeCodec`, and
  `EncodedExecutionCheckpointStore`. Envelope schema v2 persists the stable attempt identity;
  schema-v1 values remain readable but cannot recover an identity that was never stored. Do not add
  Java serialization or a second object-graph codec.
- The Framework `andalus-execution-api` checkpoint contract is an immutable byte-payload port
  with sequence and integrity semantics. It is not a drop-in replacement for either Runtime store.
  Any migration needs a versioned envelope adapter, stable attempt/sequence mapping, integrity
  verification, atomic append/history behavior, and explicit reconciliation for the current
  sequential dual-write path.
- Preserve the legacy resume path and its consumers until the new path has contract tests,
  restart/round-trip coverage, an explicit compatibility window, and a coordinated Framework +
  Runtime release decision.
- The default CDI lifecycle checkpoint store is `InMemoryExecutionCheckpointStore`. PostgreSQL
  persistence is opt-in with the build-time property `andalus.execution.checkpoint-store=postgres`;
  the host application must provide a PostgreSQL DataSource/driver and apply the Runtime migration.
- The PostgreSQL value store orders Runtime envelopes with a database-generated identity and must
  accept semantically identical `(executionId, checkpointId)` replays while rejecting conflicting
  content. This order is not Framework `SequencedCheckpointStore` sequence and must not be mapped
  implicitly. Durable envelope storage is not full ReAct loop recovery.
- Do not remove `andalus-engine` as a whole to address the old checkpoint FQN collision:
  Runtime's `DefaultExecutionEngine` implements the Framework engine `ExecutionEngine`
  contract. The Framework-side fix is to remove only the unused colliding engine
  `CheckpointStore` declaration.


## Quarkus platform compatibility

- The runtime currently targets Quarkus 4.0.2 via the root `quarkus.platform.version` property. Keep the Quarkus BOM and `quarkus-maven-plugin` on the exact same version.
- Quarkus is a runtime implementation detail. Keep Framework contracts and SPIs independent of Quarkus, CDI, RESTEasy/Quarkus REST, Vert.x, and persistence implementations.
- Do not pin individual Quarkus extension or platform component versions when the platform BOM manages them. Do not work around major-version migration failures by independently downgrading managed components.
- For Quarkus major upgrades, follow `docs/architecture/QUARKUS4_MIGRATION.md` and the official Quarkus migration guide. Validate build-time augmentation, configuration, CDI, REST/gRPC, tests, packaging and native-image paths as applicable.
- Preserve the Java 25 release target unless a separately reviewed compatibility decision changes it. A platform version bump alone is not proof of migration completion.


## Tool provider discovery and execution ownership

The canonical tool contracts are owned under `framework/` (`andalus-tool` and `andalus-runtime-spi`). Before changing tool discovery or execution, inspect:
- `Tool`, `ToolDescriptor`, `ToolInvocation`, `ToolContext`, `ToolExecutionContext`
- `ToolProvider`, `ToolRegistry`, and `ToolCatalog`
- `AgentToolExecutor` and `AgentToolExecutionContext`
- the runtime's `DefaultAgentToolExecutor` governance pipeline

Rules:

- Framework owns portable tool contracts and provider SPIs; this repository owns CDI/runtime integration and concrete runtime adapters.
- Runtime agent execution must discover both direct CDI `Tool` beans and Framework `ToolProvider` contributions through the same governed execution path. Do not create a second execution pipeline for provider-supplied tools.
- Tool discovery is not authorization. Every invocation still passes schema validation, tenant/principal-aware policy, approval, guardrails, budgets, cancellation, timeout, audit and result handling.
- Tool names exposed to the model must resolve unambiguously. If distinct implementations publish the same model-facing name, exclude the ambiguous name/fail closed; never let CDI/provider iteration order select the implementation.
- Providers must be safe for application scope and concurrent calls. Per-agent, per-tenant and per-execution configuration belongs in immutable execution context/attributes, not mutable provider fields or thread locals.
- A consumer such as Wayang may own authoring metadata, connection references, operation discovery and explicit tool bindings. It must adapt those bindings to Framework tool providers/descriptors and must not implement another agent tool execution loop.
- Do not add Wayang-specific document models, connector catalogs, Studio concepts or marketplace behavior to Andalus Runtime or Framework.

- PostgreSQL ledger integration tests must exercise two independently constructed store clients against one shared PostgreSQL database, including concurrent reservations against the same hierarchical scopes and cross-instance idempotent replay.
- Keep Testcontainers-based PostgreSQL tests enabled in CI environments with Docker; when Docker is unavailable locally, report the tests as skipped rather than treating H2 coverage as equivalent.

## Trusted model budget scope derivation

- Never accept a budget scope list, tenant ID, organization ID, project ID, application ID, agent ID, or execution ID from model output, prompts, tool arguments, arbitrary request fields, or untrusted context attributes.
- Construct `TrustedBudgetScopeContext` only at the authenticated application/runtime boundary using verified principal claims and authoritative agent/execution/application ownership data.
- Use `TrustedBudgetScopeResolver` to derive the complete hierarchy. Tenant, agent, and execution identities are mandatory; organization/project/application scopes are included only when the host has verified their relationship to the tenant.
- Preserve deterministic hierarchy order and collision-free tenant-qualified composite scope IDs. Never silently drop a required scope or fall back to an unscoped reservation.
- Configure every emitted budget scope before accepting reservations. Missing configuration, missing trusted identity, or failed ownership resolution must fail closed.
- This resolver is not provider-dispatch integration. Do not claim hard model-budget enforcement until the trusted context is wired to the actual dispatch boundary and reserve/reconcile/release lifecycle.


## Provider invocation identity propagation

- When building a ReAct agent from a resolved `InferencePlan`, pass the exact selected model ID through `AgentBuilder.withModelId`; do not infer a model ID from provider identity.
- Preserve the execution ID from the trusted runtime execution/checkpoint boundary. Framework generates a separate fresh invocation ID for each actual provider stream.
- Any provider decorator (including metrics/observability wrappers) must override and forward the context-aware `Provider.streamChatCancellable(ProviderInvocationContext, ...)` overload. Never let a decorator silently downgrade to the legacy overload and discard invocation identity.
- Keep model revision explicitly unknown until an authoritative source supplies it. Do not synthesize revisions from aliases or provider configuration labels.
- Legacy provider implementations remain compatible, but their usage evidence is not sufficient for hard-budget reconciliation unless invocation-scoped attribution is independently established.
## Model budget dispatch integration

- Read `docs/architecture/MODEL_BUDGET_DISPATCH_INTEGRATION_AUDIT.md` before wiring monetary reservations into agent/provider dispatch.
- The active agent path is `AgentExecutionService` → `DefaultAgentExecution` → runtime `tech.kayys.andalus.provider.Provider` → ReAct listener. Do not assume Framework `InferenceProvider` dispatch is authoritative for this path.
- Budget accounting must be per actual provider invocation, not inferred from one aggregate agent execution. A ReAct run may invoke a provider multiple times.
- Do not build `ModelUsage` by combining the selected model with aggregate `AndalusAgentListener.onUsage` counts; that callback lacks exact per-call provider/model/revision and usage provenance.
- Do not treat `InferencePlan.estimatedCost()` as a conservative monetary reservation unless a reviewed contract establishes exact currency, pricing identity, validity, and an enforceable upper bound.
- Hard budgets require a conservative, provenance-bearing pre-dispatch estimate. Unknown or incomplete estimates fail closed; unknown is never zero.
- Construct invocation identity from authenticated caller context, authoritative agent identity, and execution identity. Optional organization/project/application scopes require authoritative host ownership resolution; never read them from prompts, model output, tool arguments, request metadata, or arbitrary attributes.
- Reserve before provider invocation. Reconcile exact invocation-scoped usage idempotently. Release only when the adapter proves no billable dispatch began. After dispatch may have begun, unknown usage/cost keeps the reservation held for recovery.
- Preserve stream, completion, error, timeout and cancellation semantics. Handle synchronous throws, null handles/stages, duplicate terminal callbacks, partial usage and process recovery.
- Keep provider decorators/CDI wiring in Runtime. Before adding public per-invocation usage or dispatch contracts, inspect Framework SPIs and extend the canonical contract owner only where existing contracts are insufficient.
- Do not enable or claim production hard-budget enforcement until invocation-scoped usage, estimator, durable recovery, PostgreSQL concurrency and end-to-end provider lifecycle tests pass.


## Durable agent execution recovery

Read `docs/architecture/DURABLE_AGENT_EXECUTION_RECOVERY_DESIGN.md` before changing agent pause, resume, retry, checkpoint or recovery behavior.

- A lifecycle status transition is not execution recovery. Never implement resume as only `PAUSED → RUNNING`; the worker must reconstruct the exact execution plan and continue the agent loop from a committed safe-point cursor.
- Do not construct a resumed execution with a null `AgentDefinition`, empty provider set, default budget, or current/latest agent revision. Resolve the exact immutable agent definition revision and the compatible provider/model and tool capability manifest captured by the execution.
- Persist secret references, never credentials. Resume re-resolves secrets and re-evaluates current caller authorization; checkpoint roles/permissions/tool grants are never authoritative.
- Pause is cooperative: do not publish PAUSED until the active worker reaches a safe point and atomically persists the continuation cursor. A pause request must not pretend to stop in-flight model/tool work.
- Persist tool invocation intent before dispatch and terminal outcome before advancing the cursor. Reconcile ambiguous side effects; do not blindly replay them. Do not promise exactly-once behavior for tools that lack idempotency or reconciliation support.
- Fence every worker transition/checkpoint/dispatch with a lease generation and compare-and-set. Attempt identity alone is not a fencing token.
- Keep the Framework/Runtime boundary: portable lifecycle/checkpoint semantics belong in Framework; durable stores, agent-definition resolution adapters, leases, invocation ledgers, recovery scheduling and operational policy belong in Runtime.
- Keep recovery unavailable or fail-closed until the full continuation path is implemented and tested. Do not add a REST/gRPC resume endpoint that only changes status.
- Require PostgreSQL restart, concurrent-resume fencing, crash-window, current-authorization and no-duplicate-side-effect tests before calling recovery production-ready.


## Framework recovery contract boundary

Read the Framework `docs/architecture/EXECUTION-RECOVERY-CONSUMER-MAP.md` section 12 before adding or changing recovery contracts.

- Reuse Framework `ExecutionCheckpoint`/`CheckpointStore`; do not add another generic checkpoint/recovery SPI without evidence of a portable multi-consumer gap.
- Do not conflate Framework lifecycle enums or mobility cursor/state with Runtime ReAct continuation.
- Do not use `ResourceLease` as an execution fencing token.
- Existing provider/model and tool registries resolve current objects; they do not provide immutable historical revisions or side-effect idempotency.
- Keep host-owned agent-definition revision resolution, provider configuration snapshots, ReAct continuation DTO, execution lease/fencing, invocation ledger and concrete persistence in Runtime.

## Provider registry and lifecycle guardrails

- Follow `docs/architecture/PROVIDER-REGISTRY-CONTRACT.md` before adding provider discovery or lifecycle APIs.
- First trace the canonical Framework provider/inference/plugin contracts and their consumers. Verify the published artifact/source for `andalus-provider` and `andalus-plugin-spi`; do not infer contract ownership from artifact names.
- Keep invocation SPI, provider descriptor/registration, configuration state, operational health, and model metadata separate. Do not merge them into one provider status or duplicate Framework contracts.
- Reuse `ProviderHealthManager` and Framework health snapshots; health observations are time-bound and must not be inferred from registration or model catalog refresh.
- Provider descriptor discovery is optional. A runtime with no provider implementation is valid; no CLI process, workspace scan, implicit default provider, or vendor dependency may be required.
- Treat registry state as discovery/diagnostics, not authorization or proof of dispatch eligibility. The dispatch boundary validates the exact provider/model pair and current policy independently.
- Provider lifecycle mutations are privileged control-plane operations with authenticated operator identity, authorization, audit, bounded execution, and isolated failure handling.
- Do not introduce a new registry implementation until the Framework contract audit establishes that existing extension/plugin mechanisms cannot supply the required lifecycle semantics.


## Provider SPI ownership guardrails

- The canonical inference invocation contracts are Framework's `andalus-inference-api` (`InferenceProviderAdapter`, `InferenceRuntime`, `InferenceCandidate`, and provider health value contracts). Do not create a second invocation SPI or registry.
- Provider inventory/registration management is distinct from invocation, model catalog metadata, provider health and plugin lifecycle. Runtime owns provider inventory and lifecycle; Framework owns the portable model metadata snapshot/read contract consumed by transport APIs. Do not move refresh orchestration or runtime source management into Framework.
- Keep logical provider ID, implementation ID/version and runtime registration/instance ID distinct. The current Framework inference runtime accepts one adapter per logical provider ID; do not silently overwrite it or add instance IDs to inference requests without a demonstrated routing need.
- Reuse Framework's generic plugin lifecycle where providers are packaged as plugins, but do not assume every CDI/ServiceLoader/direct adapter is a plugin. Runtime owns the explicit plugin-to-inference-adapter composition.
- Publish invocation adapters only after successful provider/plugin startup; withdraw them only after successful stop and request drain. Failed optional providers must not block unrelated providers or a zero-provider deployment.
- Provider health is provider-wide and time-bounded in the current contract. Do not present it as per-instance or per-model health.
- `GrpcSdkService.ListProviders` is a projection of providers represented in the published model catalog, not an installed-provider inventory. Keep this distinction explicit in API names and documentation.
- Before changing these boundaries, read `docs/architecture/FRAMEWORK-PROVIDER-SPI-AUDIT.md` and trace CDI, ServiceLoader, plugin and direct-construction consumers across Framework and Runtime modules.


## Runtime provider registration path guardrails

- Read `docs/architecture/RUNTIME-PROVIDER-REGISTRATION-AUDIT.md` before changing provider discovery or lifecycle.
- Keep the CDI agent-execution Provider path, TUI ProviderFactory, BackendProvider ServiceLoader, legacy InferenceProvider ServiceLoader, Aqli LLMProvider ServiceLoader, and generic Plugin SPI distinct until each consumer and contract is traced.
- The first provider inventory is Runtime-owned and scoped to CDI agent-execution inference providers. Do not create a universal registry that mixes workflow backends, tools, embedding, sandbox, node providers, Aqli integrations or TUI providers.
- Do not treat a ServiceLoader declaration, plugin manifest, CDI bean, model catalog descriptor or provider health observation as proof of dispatch readiness.
- Do not bind provider contributions to DefaultPluginWrapper until extension start/stop semantics are corrected and tested. A wrapper must not report ACTIVE without successful extension startup or STOPPED after swallowed shutdown failures.
- Keep Java source paths aligned with declared packages and ServiceLoader implementation class names. The AQLI, Anthropic, Gemini and Cerebras source paths have been corrected; still require Maven compilation and packaged-JAR ServiceLoader verification.
- Keep optional provider modules removable and preserve a valid zero-provider deployment.


## Plugin lifecycle implementation guardrails

- Reuse Framework's `Plugin`, `PluginState`, `PluginLifecycleManager` and existing extension hooks; do not introduce another lifecycle SPI.
- Framework lifecycle orchestration owns dependency ordering and plugin-level state coordination. Runtime wrappers own concrete extension initialization/shutdown behavior.
- The current `Extension` contract has `initialize()` and `shutdown()`, but no extension-level `start()`. Do not imply that a distinct extension start hook ran; add one only through a reviewed additive Framework contract change.
- Track only successfully initialized extensions for cleanup. Roll back them in reverse order when a later initialization fails.
- Shutdown in reverse initialization order, attempt every eligible extension, aggregate failures, and retain failed extensions for explicit cleanup retry. Never report STOPPED after swallowed cleanup failures.
- A plugin in ERROR may still own resources. The lifecycle manager must call `Plugin.stop()` before transitioning it to STOPPED or unloading it; failed cleanup remains ERROR and retryable.
- Keep lifecycle operations serialized by the Framework manager. Test idempotency, invalid transitions, partial initialization, reverse shutdown, multiple failures, cleanup retry, and dependent-plugin ordering.
- Do not publish provider/capability contributions until plugin startup succeeds; do not withdraw them until shutdown succeeds and in-flight work is drained.


## API/runtime catalog boundary guardrails

- Transport APIs consume Framework's `ModelCatalogReader` and immutable `ModelCatalogSnapshot`; do not inject Runtime's `ModelCatalogManager` into an API module.
- Runtime Core implements the Framework reader and remains the owner of source discovery, refresh, timeouts, last-known-good retention, trust policy, and atomic publication.
- A catalog snapshot is metadata only. It is not provider inventory, configuration state, health, authorization, or proof of invocation eligibility.
- gRPC `ListProviders` is a projection of providers represented in published model metadata, not an installed-provider inventory.
- Keep API projections read-only and snapshot-consistent; do not add duplicate catalog caches or refresh logic to transport modules.
- Verify CDI resolution in the assembled runtime host, including the valid zero-source/empty-snapshot case.


## Inference provider composition and lifecycle guardrails

- Keep legacy agent-execution `tech.kayys.andalus.provider.Provider`, legacy inference `tech.kayys.andalus.inference.InferenceProvider`, and Framework `InferenceProviderAdapter` distinct. Never adapt one to another without an explicit, tested bridge.
- Use the Framework `AndalusInferenceProviderAdapter` and existing `DefaultInferenceRuntime`; do not create another provider dispatch registry.
- Resolve logical provider IDs only from explicit provider metadata. Reject missing, inconsistent, or duplicate logical IDs; never infer identity from class names or model names.
- Keep provider registration separate from model catalog metadata, health, authorization, and plugin inventory.
- Treat no configured providers as a valid minimal deployment. Isolate optional provider inventory lookup failures without logging exception messages, prompts, endpoints, credentials, or tokens.
- Do not assume ServiceLoader declarations are CDI beans. Trace and test the actual discovery bridge for each deployment mode.
- Do not publish adapters before their owning plugin has completed initialization and reached ACTIVE.
- On plugin shutdown, withdraw an adapter from new dispatch first, then drain in-flight executions with a bounded policy, then release provider resources. The Framework runtime's `unregisterProvider` alone does not drain already-dispatched calls.
- Keep plugin activation/deactivation integration in Runtime composition until multiple hosts require a portable Framework lifecycle SPI. Do not add lifecycle APIs to `InferenceRuntime` just for one Quarkus host.
- Preserve failed cleanup state and retryability; never report a provider/plugin fully stopped while resources remain owned.


## Drainable inference adapter lifecycle

- For any dynamically managed inference adapter, wrap the delegate with Framework `DrainableInferenceProviderAdapter` before registering it in `DefaultInferenceRuntime`.
- Shutdown order is strict: `stopAccepting()`, unregister the same wrapper from dispatch, await bounded drain, then stop provider/plugin resources.
- A stale reference resolved before unregistration must still be rejected after `stopAccepting()`.
- A drain timeout or interruption is not permission to stop the delegate. Retain ownership and retry/escalate; do not discard the adapter/resource handle.
- Do not cancel admitted calls as a substitute for draining unless an explicit provider cancellation contract and policy exist.
- This wrapper is a lifecycle primitive, not a plugin registry or coordinator. Do not claim plugin activation/deactivation is integrated until Runtime lifecycle callbacks invoke it for the exact affected plugin and dependency closure.


## Plugin lifecycle observer integration

- Use Framework `PluginLifecycleObserver` as the host-side hook for optional runtime resources; keep the plugin lifecycle module independent of inference and provider implementations.
- `afterStarted` is invoked only after successful activation; use it for plugin-owned adapter publication.
- `beforeStopping` receives the affected active dependency closure in dependent-first order. Withdraw admission and drain the whole set before allowing plugin shutdown.
- If observer pre-stop fails or times out, the coordinator must veto delegate shutdown. Never catch that failure and continue stopping plugins.
- Maintain explicit plugin-to-adapter ownership. Do not infer ownership from class names, provider IDs, ServiceLoader presence, or arbitrary plugin extensions.
- The observer may be called again after a failed plugin stop; implementations must be idempotent and retain cleanup handles until resource shutdown succeeds.
- The default no-op observer preserves applications that do not integrate optional host resources.


## Platform API compatibility and ownership

- Before changing legacy platform, readiness, product-catalog, SDK-boundary, command or workbench APIs, read `docs/architecture/PLATFORM_REST_GRPC_API_OWNERSHIP.md` and its operation-by-operation compatibility map.
- Treat REST, gRPC and CLI as adapters over shared application behavior where semantics are identical. Do not let each transport instantiate a separate local SDK or own a duplicate registry.
- Keep runtime readiness contributors, host/product surface registries, SDK-boundary metadata and command registries as distinct semantic sources. Do not substitute the AQLI inference/model catalog for product-surface metadata.
- Preserve existing REST paths, protobuf identities and CLI command/option contracts until compatibility fixtures and migration tests pass. Do not remove or recreate the historical `andalus-aqli-sdk` dependency until its binary/API inventory and all consumers are accounted for.
- Do not fabricate product surfaces, readiness profiles, SDK boundaries or workbench commands to satisfy an endpoint. Optional host registries may legitimately be empty or unavailable and must report that state explicitly.


## Readiness identity and capability policy

- Read docs/architecture/adr/ADR-READINESS-IDENTITY-CAPABILITY-CONTRACT.md before changing readiness aggregation or health-check identities.
- Keep stable component identity and capability policy in a framework-neutral contract; keep MicroProfile Health discovery, CDI wiring and Quarkus-specific mapping in Runtime adapters. Do not add a second hand-maintained health registry.
- A MicroProfile HealthCheckResponse name is an observation label, not a stable component ID. Do not derive identity from Java class names, CDI bean names, response names or UP/DOWN-dependent labels.
- Separate capability activation, observation status and aggregation policy. Distinguish required, optional, disabled and diagnostic-only components; represent missing observations for enabled required capabilities as unavailable/unknown, never as healthy.
- Do not make every registered readiness check a mandatory platform gate. Optional integrations and diagnostics must not take down a deployment that does not require them.
- Collapse overlapping probes into one component evaluation where appropriate; retain raw health observations for operator diagnostics without double-counting them.
- Keep product-specific readiness profiles host-owned. Runtime publishes neutral component identities and observations only; it must not synthesize historical Wayang profiles or map the historical six IDs onto current Runtime checks.
- Do not implement the public contract in Runtime Core until the canonical Framework boundary has been inspected and, if absent, added there first. Preserve acyclic dependencies and standalone non-Quarkus use.


### Framework health contract reuse and Runtime probe migration

- Use Framework's `andalus-health-api` for stable component IDs, descriptors, activation, aggregation policy, observations, probe contracts and deterministic readiness evaluation. Do not recreate these contracts in Runtime or in `andalus-observability`.
- Keep Runtime Core responsible for CDI discovery, bounded probe invocation, failure containment and composition through `RuntimeHealthReadinessService`. Keep MicroProfile Health and Quarkus-specific wiring in Runtime adapters; keep those types out of Framework public contracts.
- `andalus-observability` still contains legacy `HealthCheck`, `HealthRegistry`, `HealthResult`, `HealthStatus` and the legacy observation adapter. Treat these as compatibility/observability APIs, not as a replacement for the newer portable health API.
- Migrate existing MicroProfile checks explicitly and additively: preserve their current `HealthCheck.call()` behavior, implement `HealthProbe` on the same component where semantics are one-to-one, and publish a stable namespaced ID independent of response names or class names.
- Derive activation only from authoritative host/build configuration. Assign REQUIRED only when the selected deployment profile truly depends on that capability; otherwise use OPTIONAL or DIAGNOSTIC_ONLY. Do not make optional integrations mandatory by default.
- Do not automatically adapt every MicroProfile check. Audit overlapping aggregate/component checks first and ensure one underlying dependency contributes only once to readiness.
- Health observations must have explicit freshness expiry and contain only allowlisted, redacted details. Never expose SQL, connection strings, credentials, exception messages or arbitrary diagnostic objects.
- Keep product-specific readiness profiles host-owned. Runtime publishes neutral component identities and observations only; it must not synthesize historical Wayang profiles or map historical IDs onto current Runtime checks.
- Add unit tests for both legacy MicroProfile behavior and portable probe behavior, including disabled/unavailable states and sanitization. Add CDI composition tests when wiring/discovery behavior changes.


## Explicit inference provider ownership

- A plugin owns an inference provider only when that exact `InferenceProvider` instance is present in its `Plugin.extensions()` collection.
- Resolve plugin-owned providers with Framework `PluginInferenceProviderResolver`; do not infer ownership from ServiceLoader, CDI, classloaders, package names, or provider class names.
- Keep plugin ID (lifecycle/resource owner) distinct from logical inference provider ID (routing identity from consistent `ModelInfo.provider()` metadata).
- Reject duplicate logical provider IDs across different provider instances before mutating dispatch. Deduplicate repeated references to the same extension instance.
- Keep global CDI provider composition separate from plugin lifecycle composition; prevent double registration when a Runtime host eventually combines them.
- Runtime lifecycle integration must retain exact provider/adaptor handles, stop admission, unregister exact wrappers, drain, and only then release plugin/provider resources. A drain timeout or interruption must veto shutdown and retain handles for retry.

## Provider lifecycle cleanup and retry guardrails

- Use Framework PluginLifecycleObserver.afterStopped only to release handles after the delegate has successfully stopped the corresponding plugin. Never clear ownership on beforeStopping or merely because the plugin was requested to stop.
- Keep provider handles when drain, delegate shutdown, or post-stop cleanup fails. Repeated lifecycle calls must be idempotent and retry only outstanding work.
- Unregister with DefaultInferenceRuntime.unregisterProvider(providerId, expectedAdapter) so a stale callback cannot remove a replacement registration. Do not add lifecycle mutation methods to portable InferenceRuntime.
- Before wiring plugin-owned providers into the Runtime composition root, resolve the CDI-global provider overlap explicitly. Do not let the same extension instance be independently registered by both global CDI composition and plugin lifecycle.
- A drain timeout/interruption must veto plugin shutdown. Close admission and withdraw the exact wrapper before waiting; do not release delegate resources until drain completes.

## Runtime plugin and inference composition root guardrails

- Read docs/architecture/RUNTIME-PLUGIN-INFERENCE-COMPOSITION-AUDIT.md before wiring plugin-owned inference providers.
- Do not assume Runtime Core or runtime/andalus-runtime currently constructs PluginLifecycleCoordinator. Locate and test the real application composition root before adding CDI wiring.
- Keep Framework plugin lifecycle contracts and coordinator reusable; Runtime owns the concrete provider ownership map, source policy, drain timeout, and host composition.
- Plugin-packaged inference providers are owned only through exact instance membership in Plugin.extensions(). Never infer ownership from bean names, class names, provider IDs, packages, or ServiceLoader declarations.
- Resolve overlap between the global CDI provider producer and plugin-owned provider composition before publishing either path. Do not allow one exact provider instance to be registered twice.
- Preflight provider IDs across the complete batch and all existing owners before mutating DefaultInferenceRuntime. Roll back exact adapter instances if registration fails.
- If provider source classification cannot be established before global CDI composition, fail closed at host assembly; do not defer the conflict until after plugin activation.
- Preserve zero-provider startup and unrelated providers/plugins when an optional provider fails.
- Do not add a second plugin registry, lifecycle manager, or generic provider registry to solve this integration.


## Durable agent continuation schema evolution

- Treat `AgentContinuationSnapshot` as an explicitly versioned checkpoint contract. Schema 1 remains readable; never silently reinterpret or rewrite historical metadata.
- Store host-owned immutable definition coordinates only in the optional `hostDefinitionRevision` field. Keep the generic agent identity and digest cross-checked against that coordinate.
- Wayang-backed recovery must require and resolve the exact tenant/kind/definition/version coordinate through the Wayang host adapter. Never substitute the latest published version.
- A checkpoint revision reference is not authorization. Revalidate current tenant access, execution permission and host revocation policy before resolving provider/tool dependencies or executing.
- Do not enable resume merely because schema-v2 metadata exists. Provider/model, tool, skill and execution-loop cursor restoration must all be pinned and validated first.

### Source-aware inference CDI composition

- The Framework Quarkus producer classifies plugin-owned inference providers by exact instance membership in the authoritative `PluginRegistry` and `Plugin.extensions()`; preserve this rule.
- A host enabling dynamic plugin installation must provide one authoritative CDI `PluginRegistry` bean and share it with plugin management. Do not let the producer silently use a different or secondary registry.
- If registry enumeration is ambiguous or fails, fail startup rather than publish a possibly plugin-owned provider globally.
- If no registry bean exists, treat the deployment as having no Runtime plugin installation path; standalone global CDI provider composition remains supported.
- Keep `DefaultInferenceRuntime` as the single concrete application-scoped dispatch instance. The `InferenceRuntime` CDI view must resolve to that same instance, not construct another dispatch registry.
- Global CDI composition excludes plugin-owned provider instances; plugin lifecycle integration alone may publish them after activation.


## Durable provider/model and tool revision guardrails

- Read `docs/architecture/DURABLE_AGENT_EXECUTION_RECOVERY.md` before changing continuation dependency resolution.
- Do not treat `ModelSpec`, `ModelDescriptor.revision`, `ModelCatalogSnapshot.generation`, or a current `ModelRegistry` key as an immutable provider configuration revision.
- Provider configuration history belongs to the host/application that configures and deploys the provider. Runtime stores and resolves exact tenant-scoped, host-namespaced references; it never stores secret values.
- Pin secret-reference identity/version policy separately from secret values. Do not silently substitute the latest secret or provider configuration during recovery.
- Tool implementation history belongs to the authoritative host/plugin distribution lifecycle. Do not add a parallel tool registry or resolve a checkpoint against the current tool with the same name.
- A tool schema digest does not identify the implementation artifact. Pin implementation/deployment revision and adapter compatibility as well.
- Missing, revoked, incompatible or digest-mismatched provider/tool revisions fail closed before dispatch. Revalidate current tenant authorization and revocation policy.
- Do not wire continuation into the ReAct resume path until definition, provider, tool, skill, side-effect ledger and cursor restoration are all resolvable and covered by restart tests.


## Durable tool invocation recovery guardrails

- Read the M1.4/M1.5 source audit in docs/architecture/DURABLE_AGENT_EXECUTION_RECOVERY.md before changing pause, resume or tool dispatch.
- Do not treat pause() changing RUNNING to PAUSED as a safe point. The ReAct loop must observe a cooperative pause request, stop admitting new work, quiesce in-flight work, capture a real continuation cursor and commit the authoritative checkpoint before PAUSED.
- Do not reuse cancellation as pause. Cancellation terminates work; pause must preserve a resumable continuation.
- Do not treat Framework ToolExecutionLedger, MCP McpToolCallHistoryStore, or legacy ToolInvocationRecorder as a recovery ledger. They currently lack the pre-dispatch intent, stable idempotency identity, conditional state transitions, reconciliation and fencing required for safe replay.
- Persist a stable invocation intent before external dispatch. Bind tenant/execution, ReAct tool-call identity, pinned tool implementation revision, schema digest, canonical argument digest and idempotency key.
- If dispatch may have occurred but its outcome is not authoritative, mark/retain UNKNOWN and do not blindly replay. Require adapter idempotency or external reconciliation; otherwise block automatic recovery.
- A successful audit/history write after dispatch is not proof that no duplicate side effect can occur; best-effort history must remain distinct from authoritative recovery state.
- Do not claim exactly-once semantics for arbitrary external tools. Document the guarantee and failure model per adapter.
- Before introducing a new ledger contract, identify the Runtime-owned transactional persistence boundary and prove whether an existing contract can be extended additively without breaking its audit consumers.


## Cooperative ReAct pause implementation guardrails

- Runtime owns the pause request, admission gate, checkpoint commit and lifecycle transition; Framework exposes only the narrow `BaseReActAgent.PauseBridge` needed by the ReAct loop.
- Do not schedule the next provider operation after a pause request has won admission. Do not report a safe point until the provider stream and any nested tool callback have completed.
- If a final provider response has completed without a pending tool continuation, normal completion wins over a late pause request; never discard a completed final response to force PAUSED.
- Keep `onDone` deferred until provider-stream completion so a concurrent pause can win before the execution is reported complete.
- Persist the intended PAUSED checkpoint before publishing the PAUSED lifecycle status. Secondary event/history or legacy AgentContext checkpoint failures must not invalidate an already committed authoritative checkpoint.
- Cancellation and pause are distinct. Cancellation withdraws a pending pause request and terminates work; it is not a pause mechanism.
- `completedModelSteps` is only a safe-point marker, not a resumable cursor. Never restore or replay from it.
- Keep `resume()` fail-closed until a typed ReAct cursor, exact dependency resolution, continuation entry point and process-restart tests are implemented.
- A default in-memory checkpoint store is process-local; do not claim crash-durable pause/resume without a configured durable store and restart verification.


## ReAct continuation cursor and transcript guardrails

- Read sections 20–21 of `docs/architecture/DURABLE_AGENT_EXECUTION_RECOVERY.md` before changing the continuation cursor or resume path.
- AgentContext is not the ReAct transcript. Capture the exact ordered `Memory<ChatMessage>` history explicitly; do not claim AgentContext checkpointing alone preserves conversation state.
- Do not pass ChatMessage, ContentPart, Artifact or arbitrary framework objects directly to CheckpointValueCodec. Define an explicit, versioned DTO algebra and encode only allow-listed primitive/map/list values.
- Preserve text, ToolUse, ToolResult, metadata and durable artifact references. Never silently flatten, omit or replace unsupported content; fail closed when a durable authorized artifact reference cannot be established.
- Preserve the provider-emitted tool-call ID and append the assistant ToolUse event before the corresponding ToolResult. Do not use nanoTime/random post-dispatch invocation IDs as recovery identity.
- Correlate every `ToolUseStart` and `ToolUseEnd` by the exact provider-emitted call ID; never keep only one mutable current tool name when a provider can interleave calls.
- Append exactly one assistant `ToolUse` part for each provider `ToolUseEnd`. If preceding assistant text exists, combine it with that ToolUse in the same assistant message; do not add a second ToolUse-only message.
- A safe-point cursor must identify the exact post-operation transcript and next model step. Never replay the original user prompt, completed tool calls or completed results.
- Restore memory before a dedicated continuation entry point. Do not implement resume by calling send() or the normal PENDING execution path.
- Keep resume() fail-closed until transcript round-trip, tool-call/result pairing, artifact handling, no-replay, dependency resolution and process-restart tests pass.
## Runtime Core plugin composition

- Use `runtime/andalus-runtime-core` as the only CDI composition root for the current plugin installation path.
- Reuse the Framework `DefaultPluginRegistry`, `DefaultPluginLifecycleManager`, `PluginLifecycleCoordinator`, `RuntimePluginLoader`, and `RuntimePluginManager`; do not add parallel registry or lifecycle implementations.
- The source-aware inference producer and `RuntimePluginManager` must resolve the same authoritative `PluginRegistry` bean.
- Publish plugin-owned inference providers only after activation and only from exact `Plugin.extensions()` membership. Do not infer ownership from class name, package, ServiceLoader, bean name, or logical provider ID.
- Before stopping a plugin dependency closure, close admission on every owned inference adapter, unregister exact wrapper instances, and drain in-flight calls before plugin teardown. A timeout/interruption vetoes shutdown; retain ownership until confirmed stop.
- Keep non-plugin CDI providers in the global composition. Do not package one provider instance as both a global CDI provider and plugin-owned extension unless it is present in the authoritative registry before inference composition.
- The in-memory plugin registry is not a durable installation catalog. Do not claim restart-safe plugin installation without a trusted persistent inventory, artifact verification, and restoration path.
- Read `docs/architecture/RUNTIME-PLUGIN-COMPOSITION.md` and `docs/architecture/RUNTIME-PLUGIN-INFERENCE-COMPOSITION-AUDIT.md` before changing this composition.


## Conversation snapshot contract guardrails

- Use Framework `ConversationSnapshot` as the explicit transcript value contract; do not create a second competing message/memory snapshot SPI.
- Encode only its schema-versioned primitive/map/list representation through Runtime `CheckpointValueCodec`. Never serialize ChatMessage, ContentPart or Artifact objects directly.
- Keep message and content ordering, roles, metadata, ToolUse IDs, ToolResult IDs and input values intact. Reject unsupported content/metadata rather than silently dropping it.
- Recursively reject credential-like map keys in tool inputs and content metadata (password/passphrase, secret, credential, authorization, private/API/access keys, access/refresh/ID/bearer tokens, session cookies, signing/encryption keys). Do not reject benign accounting fields such as max_tokens or token_count.
- Treat this as a structural key guard, not comprehensive redaction. Hosts must classify/redact free-form message and tool-result text before checkpointing; never claim the snapshot is secret-free.
- Resolve image artifacts through a host-owned, tenant-authorized immutable artifact reference containing an ID and content digest. Never embed artifact bytes or resolve against an unpinned mutable artifact.
- This DTO is not a ReAct cursor. The ReAct loop now records assistant ToolUse before dispatch and the matching ToolResult after a known outcome, preserving the provider call ID; retain regression tests for ordering and IDs. Do not wire it into resume until the loop restores the exact transcript and typed cursor.
- Keep resume() fail-closed until Runtime checkpoint integration, dependency pinning, continuation entry point and process-restart tests are complete.


## Runtime ReAct transcript capture guardrails

- Runtime-created ReAct agents must receive an explicit per-execution `Memory<ChatMessage>`; do not leave the builder's memory unset when checkpoint recovery is required.
- Use the non-windowing Framework `InMemoryChatMessageMemory` for the current per-execution transcript. Do not silently evict/truncate history before snapshot capture; fail closed if the snapshot bounds are exceeded.
- Append assistant text and the provider-emitted assistant `ToolUse(id,name,input)` before the matching `ToolResult`. Preserve the exact provider tool-call ID.
- Capture `ConversationSnapshot` only after provider-stream and nested tool callback quiescence. Persist its primitive value representation in the authoritative PAUSED checkpoint before publishing PAUSED.
- Until Runtime has an authorized immutable artifact resolver, image-containing transcripts must fail pause capture; never omit image content or embed arbitrary Artifact objects/bytes.
- Do not treat transcript persistence as a typed ReAct cursor or a complete resume implementation. Keep `resume()` fail-closed until cursor, exact dependency resolution, side-effect reconciliation, continuation entry point and process-restart tests are complete.


## Inference provider drain and rollback invariants

- Apply one monotonic drain budget to the complete dependent-first shutdown closure; do not grant a fresh full timeout to every adapter.
- During partial provider registration rollback, close admission and unregister exact wrappers, but retain the plugin-to-wrapper ownership record whenever any admitted call remains or the drain is interrupted.
- The lifecycle coordinator's pre-stop callback must be able to retry that retained drain. Never allow plugin teardown merely because the failed activation path already attempted rollback.
- Remove retained ownership only after all wrappers have drained or after the coordinator confirms successful plugin stop.


## Runtime plugin artifact lifecycle guardrails

- Read docs/architecture/RUNTIME-PLUGIN-ARTIFACT-LIFECYCLE-AUDIT.md before changing external plugin JAR admission, installation, removal, recovery, or classloader ownership.
- Treat manifest validation as metadata validation, never as artifact trust. Production admission requires an explicit configured trust policy, immutable artifact digest, signer authorization, and revocation policy; unsigned/development bypass must be explicit and auditable.
- Keep portable artifact identity, verification-result, trust-policy, and installation-store contracts in Framework; keep cryptographic verification, filesystem staging, durable persistence, profile policy, and operational reconciliation in Runtime adapters.
- Do not add a second plugin loader, registry, lifecycle manager, or classloader framework. Audit consumers before deprecating legacy loaders.
- Serialize install/enable/disable/uninstall per plugin. Preserve the handle, artifact, registry identity, and cleanup record until lifecycle stop and classloader close both succeed; failed cleanup must remain retryable.
- Do not claim cross-resource ACID across filesystem, database, registry, plugin callbacks, and classloader close. Use durable operation intent, monotonic state transitions, idempotent side effects, and restart reconciliation.
- Never auto-enable a restored plugin unless durable desired state requests it and the artifact passes the current trust policy.
- Do not close a plugin classloader while its extensions, provider calls, plugin-owned threads, or other resources may still be active.


## ReAct tool transcript grouping

- Preserve a provider response as one assistant conversation message containing its text and all tool-use parts, followed by one user message containing the paired tool-result parts.
- Do not interleave separate assistant tool-use messages with user tool-result messages for calls emitted in the same provider response.
- Preserve exact provider tool-call IDs and result order. Checkpoint only after the grouped tool-result message is committed.
- Keep incomplete or unknown tool outcomes explicit; never fabricate a result to make the transcript appear complete.



## ReAct continuation cursor guardrails

- Persist a typed, versioned cursor only at a quiesced provider-operation boundary; derive its transcript position from the exact captured Framework ConversationSnapshot.
- Record completed provider steps separately from transcript message count; do not conflate them.
- Use `BETWEEN_PROVIDER_OPERATIONS` only when the provider stream and nested tool callbacks have terminated and the next loop action is a model operation.
- Keep pending operation identity null unless a real durable operation ledger supplies it. Never infer pending tool IDs from transcript shape.
- Treat the cursor as descriptive continuation state, not proof of resumability. Keep `resume()` fail-closed until immutable dependency resolution, side-effect reconciliation, a restoration entry point, and process-restart tests are complete.



## Continuation checkpoint binding guardrails

- Before considering any continuation payload, bind it to the lifecycle checkpoint's execution ID, tenant ID, agent ID, principal type and principal subject.
- Require the typed ReAct cursor stored on the lifecycle checkpoint to match the cursor embedded in the continuation snapshot exactly.
- Missing or mismatched identity/cursor evidence must fail closed; never reconstruct it from transcript content or defaults.
- These checks establish checkpoint integrity only. Always re-authorize the current caller and re-resolve immutable definitions and dependencies before any resumed execution.


## External consumer and publication inventory

- Read `docs/governance/EXTERNAL_CONSUMER_AND_PUBLICATION_INVENTORY.md` before changing Andalus artifact coordinates, package endpoints, or first-party dependency versions.
- Wayang is an external Maven consumer of `tech.kayys.andalus:andalus-engine` and `tech.kayys.andalus:andalus-plugin-spi`; preserve these coordinates until a consumer-tested migration is approved.
- Do not assume Gamelan version properties are aligned across Andalus, Gamelan and Wayang. Verify producer tags, publication metadata, resolved dependency trees and clean consumer builds.
- Keep AQLI and Gamelan optional at the generic Framework boundary. In particular, review `framework/andalus-embedding` source/API coupling before moving code; make boundary changes additive and preserve compatibility.
- The inventory is source-level evidence only; do not represent it as proof of package availability or successful consumer builds.
## Durable recovery dependency identity guardrails

- Read docs/architecture/DURABLE_AGENT_EXECUTION_RECOVERY.md section M1.6 before adding continuation dependency resolution.
- Do not treat AgentDefinition.id() (the generated resource instance ID) as interchangeable with AgentDefinition.identity().id() (the stable logical identity). Audit compatibility consumers before changing the current Runtime identity mapping.
- Do not derive an immutable agent revision or definition digest from a display version, generated ID, Java object identity, or mutable in-memory definition.
- Provider ID and selected model ID are routing identity only. Require explicit immutable provider-configuration and model revision evidence; preserve unknown revision as unknown.
- A tool descriptor's name, version and schema identify its declared contract, not necessarily its implementation artifact. Require the authoritative installation owner to provide a pinned implementation revision/digest.
- Keep agent-definition history, provider configuration, and tool/plugin installation ownership in their existing host/provider/plugin systems. Runtime consumes and verifies references; do not create parallel registries or fallback-to-latest resolution.
- Missing, cross-tenant, unverified or unresolved dependency references must block continuation restoration. Never fabricate a revision or resume against whatever happens to be registered now.


## Embedding dependency boundary

- Keep provider-neutral embedding service, provider SPI, configuration, cache, tenant strategies and built-in providers free of AQLI/Gamelan imports.
- Keep AQLI provider implementation and Gamelan workflow executor integration in optional adapter boundaries; do not add their dependencies to generic embedding core.
- Before extracting or moving existing embedding classes, inventory all internal/external consumers and preserve the existing `andalus-embedding` coordinate and public class compatibility with tests.
- Do not change embedding default provider/model as a dependency-cleanup shortcut; account for vector dimensions, quality and persisted-vector compatibility.
- Read `docs/architecture/EMBEDDING-DEPENDENCY-BOUNDARY-REVIEW.md` before modifying embedding dependencies or module boundaries.
## Agent logical identity compatibility guardrails

- Keep three identities distinct: stable `AgentDefinition.identity().id()` (logical agent key), generated `AgentDefinition.id()` (definition resource instance ID), and `ExecutionIdentity.executionId()` (one execution).
- REST `RuntimeAgentClient` currently resolves by logical ID, while the default Runtime tool context/workspace mapping and `AgentDefinition.descriptor()` currently expose the generated resource ID. Do not silently swap these contracts.
- Before changing workspace resolver inputs or descriptor IDs, provide an explicit migration/compatibility path and tests for existing application-owned resolver mappings and descriptor consumers.
- Recovery must bind the stable logical ID to an immutable host-owned revision. Never use a generated resource ID as a restart-stable agent key or as revision evidence.
- A stable logical ID is not tenant authorization. Keep tenant-scoped resolution and current-caller authorization at the host boundary.


## Durable execution identity metadata

- Preserve the existing `agentId` lifecycle metadata contract; it is currently supplied by `AgentToolExecutionContext` and may feed application-owned workspace resolution.
- Persist the stable logical agent key separately as `andalus.runtime.logical-agent-id` from `AgentDefinition.identity().id()`.
- Persist the generated definition resource instance ID separately as `andalus.runtime.agent-definition-resource-id` from `AgentDefinition.id()`; never treat it as a restart-stable key or immutable revision.
- Do not use a logical agent ID as tenant authorization. Resume must re-resolve within the tenant and re-authorize the current caller.
- These metadata additions do not make a paused checkpoint executable. Keep continuation restoration fail-closed until dependency pinning, authorization, fencing and side-effect reconciliation are complete.
## Embedding consumer compatibility guardrails

- Treat `framework/andalus-knowledge:VectorKnowledgeSource` and `runtime/andalus-rag-runtime:EmbeddingServiceRagEmbedder` as confirmed internal consumers of the current embedding API.
- Treat `runtime/andalus-memory-runtime` and `runtime/andalus-runtime-core` POM dependencies as unresolved until main and test source usage is established; do not remove them from POM inspection alone.
- Preserve `META-INF/services` registrations for both Andalus `NodeProvider` and Gamelan `NodeExecutor` when extracting adapters; add discovery tests for each supported installation combination.
- GitHub code-search returning no matches is not proof of no source consumer. Use a complete checked-out source/build scan before class moves or dependency deletion.
- Do not change the `andalus-embedding` artifact's published class set or public signatures without a tested compatibility bridge.


## Continuation snapshot schema evolution

- Schema 3 must persist both `logicalAgentId` and `definitionResourceId`; never infer either from the legacy `agentId`.
- Preserve `agentId` semantics for existing workspace/checkpoint consumers.
- Schema 1/2 payloads remain readable without synthesizing new identity fields. Keep old schema host-revision matching semantics intact.
- For schema 3, bind host-owned definition revision coordinates to the stable logical agent ID and validate both new identity fields against lifecycle checkpoint metadata.
- Any missing or mismatched schema 3 identity evidence must fail closed. Do not upgrade legacy payloads by guessing identity values.
## Upstream producer publication and version guardrails

- Do not assume AQLI Maven coordinates are remotely resolvable because the Gradle build can publish them to mavenLocal(). Verify an authoritative remote publication workflow, package version, generated POM and clean CI resolution first.
- AQLI's current inspected Gradle version is 0.1.0-SNAPSHOT; its SDK modules are Gradle projects. Keep this distinction explicit when assessing Maven dependency declarations.
- Gamelan has separate Maven and Gradle publication/version lines: Maven POMs use 0.1.1, Gradle defaults to 0.1.0, and its Gradle publisher workflow defaults to 1.0.0-SNAPSHOT. Andalus and Wayang currently select different lines.
- Do not normalize Gamelan versions or alter AQLI/Gamelan dependencies until package metadata, producer publication and clean consumer builds prove the supported coordinates.
- A source POM, Gradle publication configuration, GitHub Package version, successful dependency resolution and runtime compatibility are separate evidence levels; never conflate them.


## Host-owned immutable agent revision boundary

- Wayang owns publication and historical storage of Wayang-authored agent definitions. Andalus Runtime must not add a parallel definition repository or registry for these definitions.
- The Wayang host adapter's immutable coordinate is `(hostNamespace, tenantId, definitionKind, logicalDefinitionId, publishedVersion)`, additionally bound to the canonical document SHA-256 and mapper-compatibility version.
- A mutable draft revision counter, generated `AgentDefinition.id()`, metadata version, or a lookup of the latest published definition is not an immutable recovery revision.
- Resolve the exact captured tenant/kind/logical-ID/published-version and verify the stored identity, canonical digest and mapper compatibility before mapping. Never fall back to latest.
- Revision identity is not authorization. Re-authorize the current caller and apply current revocation policy separately; the current Wayang DefinitionStore contract does not itself prove revocation status.
- Keep the existing Wayang `AgentDefinitionRevisionResolver` host-owned. Any Andalus integration must use a small portable value/port contract and an adapter in the owning host module; do not make Runtime Core depend on Wayang or the REST transport module.
- Do not claim this boundary is wired into normal execution/checkpoint creation until the exact revision reference is propagated from the host's initial authorized resolution into the execution and persisted checkpoint. Do not synthesize a reference from an AgentDefinition alone.
- Schema-3 continuation binds the host revision's definition ID to `logicalAgentId`; preserve the legacy workspace-facing `agentId` and generated resource ID semantics.
## Upstream publication validation gates

- Treat Maven publication to mavenLocal() as local-development support only; it is not evidence that external consumers or clean CI can resolve an artifact.
- Before relying on AQLI Maven coordinates, verify an authoritative remote publication workflow, generated artifact IDs/POMs, immutable package versions and clean consumer resolution.
- Treat Gamelan publication and Gamelan test validation as separate gates. Its inspected Gradle publisher uses -x test; never cite a successful publish run as proof that tests passed.
- Preserve the current Andalus/AQLI/Gamelan coordinates and version properties until actual package metadata and clean Andalus/Wayang consumer builds establish a safe compatibility line.
- Record source configuration, workflow execution, package availability, generated metadata, dependency resolution, test results and runtime compatibility as distinct evidence levels.
## Jakarta Agentic AI compatibility extension

- Keep Jakarta Agentic AI optional and isolated in its own Quarkus extension runtime/deployment artifacts. Never add the Jakarta API or extension dependency to portable Framework contracts or Runtime Core.
- Preserve the native Andalus Agent API, AgentDefinition/ReAct execution, and Gamelan workflow integration as distinct models with explicit adapters.
- Implement Quarkus CDI integration through supported ArC build-time APIs. Do not use CDI Portable Extensions; ArC does not support CDI Full portable extension lifecycle.
- Let the Quarkus extension processor generate extension metadata and build-step indexes. Never hand-maintain generated `META-INF/quarkus-build-steps.list` or generated extension descriptors.
- Treat Jakarta Agentic AI RC APIs as draft compatibility targets. Pin API/specification/TCK versions and do not claim compatibility until the official TCK passes.
- Keep the 1.0 annotated workflow sequential and synchronous unless a later specification explicitly standardizes additional behavior. Do not silently add async semantics or claim arbitrary CDI context propagation.
- Every Quarkus extension must have a deployment-module `QuarkusExtensionTest` proving augmentation and CDI integration for custom build steps/scopes. Keep pure unit tests as a separate layer; a `Context` unit test alone is not proof that ArC registered the scope.
- Workflow-scoped state must be isolated per workflow, destroyed on every terminal path, and never stored on an application-scoped agent or LLM singleton.
- Any thread-confined workflow context must enforce owner-thread and LIFO lifecycle rules, remove thread-local state after the outermost activation, and reject cross-thread use. Async/virtual-thread propagation requires a separate explicit design and tests.
- Parameter resolution, lifecycle ordering, method inheritance, validation, exception specificity, CDI interceptors, and LLM JSON-B conversion must follow the pinned specification exactly; do not infer behavior from examples alone.
- The Jakarta LLM facade must use the canonical Andalus inference dispatch and routing policy. Do not fabricate AgentDefinition values, bypass model/provider selection, replace JSON-B semantics with Jackson, or leak conversation state across workflows.
- Do not make Jakarta annotated lifecycle execution a second general-purpose workflow engine. Gamelan remains the optional durable workflow orchestration integration.
- Keep a coexistence test proving native Andalus agents and Jakarta agents can run in the same application without sharing incompatible lifecycle or conversation state.

## Build toolchain and reproducibility

- Java 25 is the repository baseline. Keep the root Enforcer rule, CI JDK and compiler release aligned.
- Use the repository Maven Wrapper (`./mvnw`) as the canonical build entry point. Keep the Maven distribution checksum pinned.
- Keep the Quarkus platform BOM and Quarkus extension plugin versions aligned through `quarkus.platform.version`.
- Apply Quarkus security patch releases promptly; verify the focused extension build and full reactor before claiming the upgrade is complete.
- Keep Maven Compiler, Jandex, Enforcer and test-runner plugin versions centrally managed where practical. Avoid relying on Maven's legacy super-POM plugin defaults.
- Do not adopt Maven 4 release candidates for production builds; require a separate compatibility review after a GA release.


## Workflow backend tenant-isolation requirements

- Keep the `WorkflowBackend` adapter inventory and transport-specific tenant evidence in `docs/framework/architecture/AGENT_WORKFLOW_BACKEND_BOUNDARY.md`; distinguish source inspection, unit tests and end-to-end integration proof.
- A tenant ID in `GamelanClientConfig`, an HTTP `X-Tenant-ID` header, or gRPC `x-tenant-id` metadata is not by itself authenticated tenant identity. Verify the authenticated credential/identity bridge at the receiving service.
- Gamelan LOCAL, REST and gRPC tenant behavior must be assessed independently. Do not infer remote tenant isolation from LOCAL behavior or from client-side configured-tenant equality checks.
- Any new `WorkflowBackend` implementation must enforce tenant ownership at its authoritative storage/transport boundary for every tenant-bound lifecycle, status and history operation. If it cannot, preserve the fail-closed SPI defaults; never fall back to run-ID-only methods.
- Add same-tenant, cross-tenant, missing-identity and no-unscoped-fallback tests for each adapter. Keep remote integration tests separate from adapter unit tests.
- Do not describe multi-tenant remote workflow isolation as verified until the authenticated tenant is demonstrably bound end to end and cross-tenant access is denied by the receiving backend.
- Portable host definition revisions live in `andalus-runtime-spi`; do not add Wayang persistence types or host-specific lookup logic to Runtime Core.
- Pass a captured `AgentDefinitionRevision` explicitly with the resolved `AgentDefinition`. Never infer a published version, digest or mapper compatibility from `AgentDefinition` metadata.
- Runtime validates the supplied revision's tenant against the trusted caller and its definition ID against `AgentDefinition.identity().id()`. Keep legacy creation overloads source-compatible.
- Persist only the allow-listed revision coordinate in lifecycle metadata. Do not treat that metadata alone as a complete continuation snapshot or authorization grant.
- Wayang's `RevisionReference` conversion belongs in `wayang-adapter-andalus`; its `DefinitionStore`, canonicalization and historical lookup must remain host-owned.
- REST `RuntimeAgentClient` and the generic Wayang workflow invoker are separate integration paths. Do not claim either is wired until each explicitly propagates the revision to its execution owner.
## Optional Jakarta Agentic AI Quarkus extension

- Keep Jakarta Agentic AI support isolated in `runtime/andalus-jakarta-agentic-ai` and its deployment module. Do not add the Jakarta API to Framework or the default Runtime distribution.
- Use Quarkus build-time extension APIs and the combined Jandex index for discovery. Do not use CDI Portable Extensions or reflective classpath scanning.
- Fail Quarkus augmentation with class-and-method-specific diagnostics for invalid annotated agent declarations; do not defer structural errors until the first event.
- Preserve Jakarta's inherited phase-method and override semantics when building effective agent metadata.
- Every discovery/validation change must include Jandex-focused unit tests and a Quarkus `QuarkusExtensionTest` that proves the deployment build step runs against an application archive.
- Treat the pinned Jakarta Agentic AI 1.0.0-RC1 API and specification as draft inputs. Do not claim final-specification or TCK compatibility without running the corresponding TCK.
- Keep trigger observer generation, phase invocation, LLM adaptation, and workflow context lifecycle as separate implementation increments. Do not introduce a second general-purpose workflow engine.
## Embedding compatibility surface guardrails

- The current artifact coordinate is `tech.kayys.andalus:andalus-embedding`; do not use the former README wording `andalus-embedding-core` as an artifact coordinate.
- Preserve the public `tech.kayys.andalus.embedding` API used by Knowledge and RAG. Knowledge consumes `EmbeddingProvider` directly, not only `EmbeddingService`.
- Keep AQLI provider and Gamelan executor references out of neutral core. CDI `Instance<T>` does not erase compile-time dependency or class-linkage requirements.
- Preserve and test both service contracts: Andalus `NodeProvider` and Gamelan `NodeExecutor`. Never leave a descriptor pointing to a class whose optional dependency is absent.
- Both `runtime/andalus-memory-runtime` and `runtime/andalus-runtime-core` currently declare `andalus-embedding` directly in their POMs. Preserve both edges until complete main/test source scans and effective dependency evidence establish whether either is redundant; Memory's focused implementation using a separate local SPI is not sufficient proof of an unused dependency.
- Before extraction, capture public/protected binary signatures and test CDI startup with no adapters, each adapter independently, and both together.
- Keep migration additive; do not delete existing classes, modules, service registrations or public APIs without explicit approval and consumer-tested migration.


## Embedding consumer source-scan guardrails

- Run `python3 scripts/audit_embedding_consumers.py --output-dir governance-reports` when reviewing the Memory Runtime or Runtime Core `andalus-embedding` dependency.
- Inspect every line-level match in the generated JSON/Markdown report; lexical matches may be comments or documentation and require semantic review.
- Treat a zero-match report as incomplete evidence, never proof of no usage. Generated sources, reflection, CDI/Jandex discovery, transitive dependencies, and external consumers require separate checks.
- Keep the scanner report-only. Do not turn source-match counts into an automatic dependency-removal or build-failure rule.
- Preserve both direct dependencies until the scan, semantic review, effective Maven model and clean consumer builds jointly justify a change.


## Tenant-scoped execution checkpoint storage

- Every authenticated execution checkpoint read, write, history query and deletion must carry the verified tenant ID from AgentCallerContext; never infer caller authority from checkpoint JSON.
- Tenant ID is part of the durable and in-memory checkpoint key together with execution ID. PostgreSQL uniqueness, history/latest indexes, advisory locks, and every query predicate must include tenant ID.
- Legacy tenantless checkpoint APIs are compatibility-only and must map exclusively to the reserved `__andalus_legacy_single_tenant__` namespace; they must never act as wildcard access to tenant-owned records.
- Authenticated callers without a tenant scope must not fall back to the legacy namespace or the unscoped AgentContext checkpoint store.
- Preserve tenant identity in AgentContext and verify it against the storage scope when decoding tenant-owned checkpoints.
- Existing rows are migrated to the reserved legacy namespace. Never backfill ownership by trusting tenantId embedded in historical JSONB payloads.
## Tenant-bound recovery plans and execution ownership

- A recovery assessment and plan created from an authenticated tenant-scoped request must carry that verified tenant ID as an immutable coordinate. Never reconstruct it from checkpoint payloads, execution metadata, or caller-supplied headers.
- Tenant-scoped planning must reject a legacy unscoped assessment or an assessment whose tenant differs from the authenticated caller, even when execution/checkpoint IDs and sequence numbers collide across tenants.
- The tenant-scoped recovery execution entry point must reject unscoped plans and plans whose tenant differs from the authenticated caller before invoking any recovery manager or store.
- Keep legacy single-tenant RecoveryPlan construction source-compatible, but do not allow legacy unscoped plans to enter tenant-scoped recovery methods.
- Tenant identity on the plan is necessary but not sufficient: checkpoint, attempt/lineage, durable execution state, lease acquisition/validation/renewal/release, fencing generation, and recovery execution must all enforce the same tenant at their authoritative persistence boundary.
- Tenant-scoped recovery manager SPI defaults must fail closed. Never implement a tenant-scoped facade by delegating to execution-ID-only methods.
- Do not enable durable tenant-scoped recovery until adapters provide composite tenant/execution keys, tenant predicates and uniqueness, tenant-bound lease/fencing scope, and cross-tenant plus crash/concurrency integration tests. In-memory isolation is not evidence of durable isolation.

## Provider invocation lifecycle evidence

- Keep provider-call identity distinct from enclosing agent invocation and execution IDs.
- Preserve the existing Consumer observer and Provider streaming overloads; lifecycle observation is additive and must not expose provider objects, prompts, messages, credentials or response content.
- Mark a call COMPLETED only after ProviderStreamHandle.completion() completes normally. Record synchronous/stream failures as FAILED and cancellation/interruption as CANCELLED; never infer success from handle creation or partial events.
- Lifecycle observer failures must not replace provider execution outcomes.
- Persist one ordered record per provider-call UUID with allow-listed identity, timestamps, terminal outcome and exception class name only. Never persist exception messages or stack traces.
- Provider/model routing IDs are not immutable configuration revisions. Keep continuation restoration disabled until the authoritative provider configuration owner supplies exact revision/digest evidence and recovery tests prove resolution.


## Provider lifecycle coverage and scanner evidence

- Ensure every concrete agent provider-dispatch path emits the shared lifecycle callbacks; do not assume a BaseReActAgent convenience method is used by the active execution loop.
- Add focused tests for normal completion, synchronous dispatch failure, exceptional completion, cooperative cancellation and interruption. Assert exactly one terminal outcome per provider-call UUID.
- Classify embedding references according to their source area: Java imports/textual references belong to Java roots; service descriptors and resource files belong to resource/configuration evidence. Keep lexical scanner limitations explicit.


## Provider deployment revision ownership guardrails

- Keep provider invocation SPI, provider plugin package lifecycle, model metadata catalog, operational health, and tenant provider deployment configuration as separate ownership domains.
- Do not treat logical provider IDs, model IDs, plugin versions, model descriptor revisions, catalog generations, deployment timestamps, or generic configuration resource versions as immutable provider deployment revisions.
- Do not use the application-scoped CDI provider producer, process-local inference adapter map, plugin `OwnedProvider` instances, or in-memory model deployment registry as durable tenant-scoped recovery authority.
- Before adding provider deployment persistence, inventory existing configuration producers and persistence implementations in every supported deployment profile; identify concrete secret-provider implementations and consumers; and verify tenant/principal authorization, transactionality, immutable revision retention, and exact historical lookup.
- Keep secret values out of checkpoints, configuration digests, manifests, logs, and provider metadata. Rehydrate secrets only at execution time through a governed lease under fresh tenant/principal authorization; test expiry, close, cancellation, and failure cleanup.
- Keep `ProviderModelReference` as the continuation coordinate unless source evidence proves it insufficient. Resolve the exact provider deployment revision and canonical non-secret digest; never fall back to latest/default/provider ID.
- Do not enable continuation restoration until provider, agent, tool/skill, authorization, side-effect reconciliation, and cursor restoration are proven end-to-end.


## Provider configuration secret hygiene

- Never commit provider API keys, passwords, tokens, private keys, or other secret values in provider YAML/JSON/properties, plugin manifests, examples, tests, or documentation. Use governed secret references and resolve them only at execution time.
- When a tracked provider configuration contains a credential-shaped value, do not repeat it in reports or logs. Treat it as exposed pending owner verification; rotate/revoke if active, replace the tracked value with a non-secret reference/example, and separately assess Git-history remediation.
- Exclude secret values from provider deployment canonical digests, snapshots, model metadata, and audit output. Do not compute a recovery digest from an unreviewed configuration file.


## Provider adapter credential-boundary guardrails

- Provider adapters must not treat generic `CompletionRequest.metadata` as a trusted API-key/credential channel. Invocation metadata is not provider deployment configuration.
- Provider adapters must not independently read `./config/providers/*.yaml`, system properties, or process-global environment variables to resolve tenant credentials. Resolve a tenant-authorized provider binding at the Runtime/host boundary.
- Do not wire a second secret SPI or conflate the raw-string Execution API `SecretProvider` with the lease-based Harness `SecretProvider`. Audit existing consumers and lifecycle guarantees before designing an adapter.
- A secret request must be bound to tenant, principal/subject, execution, provider deployment, purpose, and secret reference/version; authorization must be re-evaluated at use time. The current Harness request contract does not express all of these coordinates by itself.
- Keep raw secret values out of request metadata, provider configuration digests, continuation checkpoints, logs, traces, and error messages. Use bounded leases and close them on success, failure, timeout, and cancellation.
- If an exact provider deployment revision or authorized secret lease is unavailable, fail closed; never substitute a global environment credential or latest provider configuration.


## Runtime provider-binding architecture guardrails

- Resolve tenant-scoped provider deployment bindings only after trusted caller identity is established and a logical provider/model has been selected, but before provider dispatch.
- Do not route tenants by mutating shared application-scoped provider beans or global CDI provider maps. A binding is immutable and execution-scoped.
- Keep tenant/principal authorization, provider deployment persistence, secret leases and Quarkus composition in Runtime/host-owned modules; do not add these dependencies to the portable Framework `Provider` SPI.
- Keep `ProviderInvocationContext` a portable per-call identity. Do not place raw credentials, secret leases, persistence handles or authorization services in it.
- Preserve existing provider discovery, plugin ownership, ModelRouter selection, and legacy Provider overloads. Add a compatibility adapter/capability only after proving how the resolved endpoint/configuration and lease reach provider implementations without shared mutable state.
- Preserve the Harness inference bridge's `andalus.*` metadata allow-list; never forward arbitrary request attributes or credential values.
- Test lease release on success, failure, timeout, cancellation, interruption and pause; reauthorize and resolve the exact deployment revision on resume; fail closed on missing/mismatched revisions.


## Invocation-scoped provider credential consumption

- For provider transports that support per-invocation credentials, pass a short-lived caller-owned buffer into the invocation; do not write it into an application-scoped provider field, global configuration map, request metadata, or checkpoint.
- Clear caller-owned credential buffers in a `finally` block on every exit path. Be explicit that APIs requiring immutable `String` headers cannot guarantee in-memory zeroization of the temporary header value.
- The code that consumes a credential buffer does not replace the secret lease: the trusted Runtime caller must retain and close the lease only after the provider stream has terminated, including cancellation and failure paths.
- Do not treat a provider-side per-call credential method as tenant authorization or deployment resolution. Bind tenant, principal, execution, exact provider deployment revision, endpoint/model selection, and secret reference through a trusted Runtime boundary before dispatch.
- Preserve existing provider constructors and legacy `Provider` methods when introducing invocation-scoped credential consumption. Do not migrate the separate application-scoped inference plugin implicitly.


## Provider secret SPI suitability guardrails

- Do not treat either existing Framework secret API as a complete tenant-authorized provider deployment boundary without an explicit source-backed integration audit.
- The Harness `SecretAccessRequest` currently carries execution ID and purpose; `SecretRef` carries name and scope; `SecretLease.reveal()` returns `String`. These fields alone do not bind a lease to the trusted tenant, principal, provider deployment revision or secret version.
- The separate Execution API `SecretProvider` returns `Optional<String>` from `SecretId` and `SandboxContext`. Its context carries tenant/execution/agent IDs but no typed authenticated principal or provider deployment coordinate, and its return contract has no lease expiry/close lifecycle.
- Do not merge, substitute, or wrap these APIs as if they were interchangeable. Do not treat generic attributes as trusted principal claims.
- Before a provider adapter acquires a secret, Runtime must bind the trusted caller, execution, selected provider/model, exact immutable deployment revision, secret reference/version and fresh authorization decision. Keep this identity typed and execution-scoped.
- Hold the secret lease until the provider transport has terminated; release it exactly once on completion, synchronous dispatch failure, asynchronous failure, timeout, cancellation, interruption and pause. A buffer-clearing provider method does not itself close or authorize a lease.
- Keep this integration Runtime/host-owned. Do not add secret lease or tenant authorization dependencies to the portable Framework Provider SPI.


## Anthropic invocation credential adapter guardrails

- Preserve the existing `AnthropicProvider` constructor and legacy `Provider.streamChat` behavior; invocation-scoped credential consumption is an additive entry point.
- The caller transfers ownership of the supplied `char[]`; provider code clears it in `finally`. The caller still owns secret-lease lifetime and must close it only after the blocking stream terminates.
- Do not interpret this method as authorization or provider-deployment resolution, and do not route tenants by mutating shared provider fields.
- Keep the limitation explicit: JDK HTTP headers require immutable strings, so temporary header strings cannot be explicitly zeroized.
- Keep the adapter disabled from automatic ReAct dispatch until a trusted Runtime binding supplies tenant/principal, execution, exact provider deployment revision, secret reference/version and fresh authorization.


## Inference plugin credential and stream guardrails

- Treat the `modules/provider` Gemini, Mistral and Cerebras adapters as a separate `InferenceProvider` integration surface from `runtime/andalus-runtime-provider` Framework `Provider` adapters.
- Do not expand `CompletionRequest.metadata.apiKey` as a credential mechanism. It is untrusted invocation metadata, not a tenant-authorized provider deployment binding.
- Preserve existing plugin constructors, registration and legacy invocation behavior while designing an explicit invocation-scoped credential capability.
- Do not mutate application-scoped provider bean fields or shared configuration maps to route tenant credentials.
- For iterator-backed `CompletionStream` adapters, prove cancellation and response-body closure on normal completion, non-success HTTP status, transport/parse failure and caller close before claiming secret-lease lifecycle safety. A no-op `close()` is not cancellation.
- Keep the secret lease alive until the underlying HTTP operation and stream terminate; clear transferred character buffers on every exit path, but do not confuse buffer clearing with lease closure.
- Do not remove existing YAML/environment configuration or reinterpret request metadata without an explicit compatibility migration and tests.



## Aqli canonical naming

- Use Aqli as the canonical inference runtime and integration name. New modules, packages, classes, service descriptors, configuration files, commands, documentation and APIs for this integration must use the Aqli name consistently.
- Treat any remaining pre-migration identifiers as compatibility migration targets. Preserve compatibility until their consumers and external contracts are inventoried; do not remove or rename public identifiers blindly.
- Keep the Aqli provider plugin disabled in the Maven aggregator until its current SPI/SDK implementation compiles and passes focused tests. A directory rename is not proof of compatibility.
- Keep the standalone Aqli backend adapter outside the root reactor until its external SDK dependency and build prerequisites are reproducible.


## Aqli CLI and configuration naming

- CLI/TUI source filenames and provider configuration paths for Aqli must use Aqli naming. Keep filenames aligned with their declared Aqli Java types.
- The canonical local provider configuration path is `config/providers/aqli.yaml`; keep bootstrap lookup and packaged/deployment configuration paths consistent.
- Do not rename external SDK package names or service-provider interface types solely because they contain a legacy product name. Verify the authoritative dependency and all service-loader consumers first.
