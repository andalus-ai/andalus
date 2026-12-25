# Cross-project capability consolidation register

- **Status:** Initial source-level register; implementation mapping and build verification pending
- **Audit date:** 2026-12-17
- **Repositories:** [Andalus Framework](https://github.com/andalus-ai/andalus-framework), [Andalus Runtime](https://github.com/bhangun/andalus), [Gamelan](https://github.com/andalus-ai/gamelan)
- **Decision:** [ADR-0004 — Separate Agent Runtime and Durable Workflow Ownership](ADR-0004-agent-workflow-ownership.md)

## Purpose and rules

This register identifies capabilities that appear similar across Andalus, Gamelan, or within one repository. It is a consolidation map, not permission to delete public APIs.

Classify every apparent overlap as one of:

1. **True duplication:** same semantic responsibility, competing implementation/source of truth.
2. **Legitimate specialization:** similar mechanism but different lifecycle, payload, authority or scope.
3. **Adapter/bridge:** translation between two independently owned contracts.
4. **Legacy/unclear:** insufficient consumer or persistence evidence; do not extend until mapped.

Before removing or consolidating anything, map source references, implementations, runtime wiring, external consumers, serialized forms, persisted data and compatibility requirements. Preserve existing fields and behavior unless a reviewed migration explicitly changes them.

## Initial findings

### A. Graph and workflow execution — highest-priority overlap

| Location | Existing capability | Initial classification | Target disposition |
|---|---|---|---|
| Andalus Framework: `andalus-engine/execution/ExecutionGraph`, `ExecutionNode`, `ExecutionEdge` | Generic executable graph described as unifying workflows, agents and tools | Legacy/unclear; overlaps workflow graph | Do not expand as a second general workflow engine. Map consumers; retain only a genuinely agent-internal composition role or deprecate through a compatibility path. |
| Andalus Framework: `andalus-engine/execution/ExecutionScheduler`, scheduling strategies and state | Readiness and graph scheduling | True overlap candidate | Gamelan owns durable workflow scheduling. Remove/deprecate general workflow scheduling from Andalus after consumer migration; retain only agent-local sequencing that is not a workflow scheduler. |
| Andalus Framework: `andalus-engine/execution/ExecutionEngine` | Executes agents, workflows and skills; exposes pause/resume/cancel/status | Mixed responsibility | Keep agent/skill invocation behind Andalus agent execution contracts. Remove generic workflow execution responsibility or delegate through an explicit Gamelan adapter. Revisit broad pause/resume/cancel defaults against ADR-0003. |
| Andalus Framework: `andalus-workflow/WorkflowDefinition`, `WorkflowStep`, `WorkflowTransition`, `WorkflowEngine` | Declarative workflow model and execution SPI | Direct overlap candidate | Treat as legacy workflow abstraction unless consumer mapping proves a distinct agent composition use. Prefer Gamelan workflow definitions for durable/general workflows. Provide migration adapters where required. |
| Andalus Framework: `andalus-workflow/graph/ExecutionGraph`, `GraphScheduler`, `DefaultGraphScheduler`, node/edge/state/constraint types | A second, richer graph model and readiness scheduler | True duplication candidate within Andalus and cross-project overlap | Do not create a third graph compiler. Compare semantics with Gamelan's canonical workflow model. If this graph contains valuable agent-plan semantics, extract a clearly named agent plan/specification and compile/execute it through an adapter; otherwise deprecate it in stages. |
| Gamelan Framework/Runtime: `WorkflowDefinition`, `WorkflowDefinitionCompiler`, `CompiledWorkflowDefinition`, `WorkflowValidator`, DAG plugin/scheduler | Canonical workflow definition, validation, compilation and scheduling | Authoritative owner | Gamelan owns durable executable workflow topology and its compiled execution plan. Consolidate validation/topology so there is one authoritative compiler and one canonical compiled representation. |

**Important nuance:** Andalus has at least two graph abstractions: `andalus-engine.execution.ExecutionGraph` and `andalus-workflow.graph.ExecutionGraph`. They have different packages and shapes, but both describe executable graph structures. This is an internal Andalus consolidation issue in addition to the Andalus/Gamelan boundary.

### B. Lifecycle and cancellation

| Capability | Andalus ownership | Gamelan ownership | Disposition |
|---|---|---|---|
| Agent invocation lifecycle | Created/authorizing/running/suspended/completed/failed/cancelled for one agent invocation | None | Andalus is authoritative. |
| Workflow run lifecycle | None | Workflow run state and authoritative transitions | Gamelan is authoritative. |
| Cancellation | Stop model streams, tool calls, agent loops and delegated agent work | Cancel workflow run, node attempts and child executions; propagate cancellation to executor | Keep both scoped contracts; define propagation and race semantics in the adapter. |
| Pause/resume | Agent-specific checkpoint and continuation capability | Durable workflow suspension and signal-based resumption | Keep separate. Adapter must advertise support and must not claim agent continuation unless the agent implementation can actually restore it. |
| Deadlines | Agent invocation/model/tool budget and deadline enforcement | Workflow/node deadlines and wait expiry | Distinct scopes; propagate remaining deadline and prevent budget reset at boundaries. |

### C. Checkpoints, memory and state

| Capability | Owner | Consolidation rule |
|---|---|---|
| Agent conversation and semantic memory | Andalus | Never store workflow run state as conversational memory. |
| Agent execution checkpoint/context | Andalus | Consolidate the Framework/runtime checkpoint paths under ADR-0002/0003; map payloads and consumers before migration. |
| Workflow run/node checkpoint and history | Gamelan | Gamelan owns durable workflow recovery, dispatch reservations, leases/fencing and node results. |
| Generic application/business state | Domain/application owner | Neither agent memory nor workflow history becomes the universal business database. |
| Cross-boundary execution envelope | Integration adapter contract | Carry opaque references and versioned metadata; do not duplicate either system's authoritative state. |

The existing Andalus checkpoint contracts are not automatically interchangeable: `AgentContext`, `ExecutionSnapshot`, Framework `ExecutionCheckpoint` and state `Checkpoint` have different payloads and recovery guarantees. Continue using [ADR-0002](ADR-0002-checkpoint-contract-ownership.md) and [Execution Recovery Consumer Map](EXECUTION-RECOVERY-CONSUMER-MAP.md); do not create another store until that migration is complete.

### D. Retry, budgets and side effects

| Concern | Owner | Rule |
|---|---|---|
| Model/provider retry and fallback within one invocation | Andalus | Retry transient provider failures and route fallback within an explicit agent invocation budget. |
| Agent reasoning/iteration/tool-call budget | Andalus | Enforce agent-specific iteration, token, time and tool budgets. |
| Workflow node/executor retry | Gamelan | Own retry of a failed executor attempt, attempt identity, backoff, lease and result reconciliation. |
| Workflow-level retry/deadline | Gamelan | Own workflow scheduling and run-level retry semantics. |
| External side-effect idempotency | Operation/tool owner, coordinated by caller | Propagate idempotency keys; Gamelan cannot promise exactly-once arbitrary side effects. Andalus tool calls must declare side-effect/retry characteristics. |

Avoid nested retry amplification. The adapter must propagate remaining deadline/budget and distinguish a provider retry inside one invocation from a Gamelan retry of the entire agent invocation.

### E. Registry, dispatch and observability

| Capability | Owner | Rule |
|---|---|---|
| Agent registry, capability discovery and agent selection | Andalus | Select an agent implementation/capability; do not schedule workflow nodes. |
| Tool registry and tool authorization | Andalus | Own agent-facing tool semantics and permission checks. |
| Executor registry, placement and dispatch | Gamelan | Select and dispatch generic executors; do not interpret agent reasoning or model policy. |
| Agent trace and model/tool spans | Andalus | Explain what the agent did and why, subject to safe trace/redaction policy. |
| Workflow run history and node events | Gamelan | Explain workflow execution, state transitions, attempts and recovery. |
| End-to-end distributed trace | Shared propagation convention | Correlate spans with trace IDs; do not duplicate event stores or make either project's database authoritative for the other. |

### F. Human interaction and business semantics

- Andalus owns agent clarification, conversational interaction, agent approval semantics and agent-specific interaction context.
- Gamelan owns generic workflow suspension, external signal receipt, waiting deadlines and resumption of the workflow run.
- Wayang owns business task definitions, forms, approval policy, process authoring and the user experience that connects the two.
- A human interaction may be represented in Andalus and awaited by Gamelan, but the same request must not have two competing authoritative state machines. Define which system owns the request and which system owns the waiting workflow.

## Priority consolidation work

### C0 — Establish evidence and ownership

1. Complete a full reference map for both Andalus graph APIs and the generic workflow engine APIs.
2. Map all implementations and consumers of `WorkflowEngine`, `ExecutionEngine`, `ExecutionScheduler`, `GraphScheduler`, `ExecutionGraph`, `WorkflowDefinition` and related state/transition types.
3. Inspect the Andalus Runtime repository for CDI wiring, producers, default implementations, API endpoints and Gamelan adapters.
4. Identify serialized definitions, database tables/JSON payloads, workflow bundles and external API consumers.
5. Classify each type as keep, adapt, deprecate, merge or remove; record evidence and migration path.

### C1 — Consolidate Gamelan's own graph pipeline

1. Make one canonical workflow compiler produce one immutable compiled topology.
2. Keep fundamental structural and DAG correctness in the canonical compiler/validator.
3. Keep optional plugins for additional policies, diagnostics or scheduling strategies; they must not independently recompile topology or duplicate mandatory validation.
4. Reconcile cycle validation currently present in `WorkflowDefinition.validate()`, runtime `WorkflowValidator` and `DagValidatorPlugin`.
5. Reconcile topological ordering in `CompiledWorkflowDefinition.compile()` and `DefaultDagSchedulerService`; one canonical topological representation/order should be reused.
6. Add equivalence tests before removing any plugin behavior.

### C2 — Narrow Andalus workflow ownership

1. Preserve agent invocation and agent-specific composition.
2. Decide whether the `andalus-workflow` graph is an agent-plan specification or a legacy general workflow engine.
3. Remove general durable workflow scheduling/run lifecycle from Andalus only after downstream consumers have migrated.
4. Route durable/general workflow execution through Gamelan's adapter.
5. Keep a documented lightweight Andalus path for agents that do not need durable workflow orchestration.

### C3 — Consolidate agent recovery

1. Follow ADR-0002/0003 and the existing execution recovery consumer map.
2. Establish one canonical agent checkpoint persistence port with versioned codecs.
3. Remove sequential dual-write recovery paths only after atomicity and migration tests exist.
4. Ensure pause/resume is cooperative and actually resumes from a defined logical checkpoint.
5. Keep Gamelan workflow checkpoints separate from Andalus agent context.

### C4 — Cross-project conformance

Add contract tests for:
- Agent invocation request/result and schema compatibility.
- Tenant/security identity and trace propagation.
- Deadline and cancellation propagation.
- Retry classification and idempotency.
- Error mapping and terminal outcome races.
- Worker loss, duplicate delivery and late completion.
- Supported checkpoint/resume capability declarations.
- Recovery without duplicate external side effects.

## Verification status

- **Source inspection:** initial, targeted inspection performed on the default branches on 2026-12-17.
- **Build/test verification:** not performed for this register.
- **Consumer completeness:** not yet established.
- **Public API removals:** none authorized by this document.
- **Production readiness:** not claimed.

Update this register with commit references, exact consumers, tests and migration status as work progresses. Do not mark a candidate consolidated until the code, compatibility path and conformance tests prove it.


### G. Wayang agent-core and Gamelan integration — newly identified overlap

The Wayang default branch currently describes itself as a backend-agnostic agentic core. The inspected `README.md` lists agent contracts/orchestration, skills, tools, memory, RAG, MCP bridges, guardrails and runtime adapters. Its `core/agent/agent-core` source tree contains (among others) `MultiAgentCoordinator`, `BackendBackedAgentOrchestrator`, `AgentBuilder`, `AgentClient`, `AgentMemoryService`, `DefaultAgentMemoryManager`, `AgentProviderRegistry`, `AgentPromptService`, `AgentSecurityEnforcer`, `AgentHitlService`, `AgentCheckpointManager` and `AgentResilience`.

These are potential overlaps with Andalus's stated role as the canonical agentic framework/runtime. They are not all proven duplicates: some may be Wayang-specific application services, adapters or legacy compatibility APIs. They must be mapped before any migration.

| Wayang location | Current observed role | Initial classification | Target disposition |
|---|---|---|---|
| `core/agent/agent-spi` | Agent request/result/plan and workflow backend contracts | Legacy/unclear boundary | Retain only platform-facing contracts that Wayang genuinely needs. Prefer Andalus contracts for generic agent semantics; use explicit compatibility/adaptation where Wayang consumers require its SPI. |
| `core/agent/agent-core` | Agent orchestration, provider/agent registry, memory, prompt, security, HITL, resilience and skills | Broad overlap candidate with Andalus | Narrow to Wayang application composition, product policies and adapters. Migrate generic agent lifecycle/reasoning/memory/tool/provider capabilities to Andalus where equivalent contracts are verified. Do not delete before mapping Wayang consumers and persisted formats. |
| `core/agent/agent-backend-gollek` | Wayang inference SPI adapter to Gollek | Potential duplicate integration | Compare with Andalus's provider/inference SPI and Gollek integration. Prefer one canonical Gollek-to-Andalus provider adapter; Wayang should consume it unless it has a distinct product-specific contract. |
| `core/agent/agent-backend-gamelan` | Pure-Java `WorkflowBackend` adapter using Gamelan SDK | Legitimate adapter candidate | Keep a single supported Gamelan client adapter path. Decide whether the backend-neutral SPI has multiple real workflow backends; otherwise avoid an unnecessary second abstraction layer. |
| `core/agent/agent-integration-gamelan/AgentGamelanService` | Direct GamelanClient calls plus agent-memory enrichment and workflow audit | Duplicate integration path candidate | Refactor higher-level agent service to depend on the canonical `WorkflowBackend`/adapter facade rather than independently duplicating Gamelan SDK lifecycle calls. Move agent context through trusted execution metadata, not user-controlled workflow input. |
| `core/agent/agent-integration-gamelan/graph/WorkflowGraphService` | Projects workflow/run information into Wayang `GraphStore` for analysis | Legitimate projection candidate | Keep as a read-model/analytics/provenance projection; it must not validate, schedule or execute Gamelan workflows. Prefer consuming canonical workflow events/history. |
| `core/agent/agent-integration-gamelan/graph/WorkflowStepDefinition` | DTO for graph storage of workflow steps | Naming ambiguity | Consider a projection-specific name (e.g. `WorkflowStepGraphProjection`) after consumer mapping; it is not a canonical workflow definition. |

**Important architecture consequence:** if Andalus is the canonical agent framework/runtime, Wayang should not continue growing a second general-purpose agent runtime. Wayang should focus on platform/application composition, business-specific agent definitions and policies, authoring, integration, user experience and domain services, while consuming Andalus for generic agent capabilities.

The Gamelan integration should also have one authoritative route. The current Wayang tree contains both a backend adapter that implements `WorkflowBackend` using `GamelanClient` and a separate `AgentGamelanService` that calls `GamelanClient` directly. These may serve different use cases, but their lifecycle operations and error/identity mapping must not drift.

Write access to the Wayang repository was not available during this documentation batch; these findings are recorded here for the subsequent Wayang-owned migration plan.



## 2026-12-18 implementation audit update — evidence-based corrections

This section supersedes any earlier broad classification above where the source evidence below is more precise. The initial register was intentionally provisional; do not use its earlier shorthand as a deletion instruction.

### A.1 Andalus graph concepts are three distinct contracts, not two interchangeable graphs

The existing [Execution Graph Ownership Audit](EXECUTION_GRAPH_OWNERSHIP_AUDIT.md) is the detailed source of truth for the Framework graph APIs. This cross-project register should link to it rather than duplicate its full analysis.

| Contract | Actual semantics | Disposition |
|---|---|---|
| `tech.kayys.andalus.workflow.graph.ExecutionGraph` | Declarative operation/dependency/data-flow graph; typed IDs, graph version, constraints and edges | Keep as Andalus's declarative agent-plan/workflow-composition graph where needed. Map its compiler/execution consumers before deciding the long-term adapter to Gamelan. |
| `tech.kayys.andalus.execution.ExecutionGraph` | Legacy executable-node graph; nodes own asynchronous execution behavior and mutable status | Keep compatibility for now. It is a live compile-time Runtime integration through `SimpleGraphExecutionContext`, even though graph accessors are reportedly unused on the inspected linear request path. Do not remove in a Framework-only change. |
| `tech.kayys.andalus.execution.provenance.ExecutionGraph` | Temporal execution provenance and causality graph | Keep as observability/provenance, not executable topology and not a workflow scheduler. |

There are also three distinct scheduler contracts:

1. `workflow.graph.GraphScheduler`: computes graph-node readiness and derives graph state.
2. `execution.control.ExecutionScheduler`: admits/prioritizes whole executions against runtime capacity.
3. `execution.ExecutionScheduler`: schedules executable nodes against the legacy executable-node graph.

Do not consolidate these by simple-name matching. The third API remains an audit candidate; the first two have distinct and legitimate responsibilities.

### A.2 Workflow engine and durable workflow backend are also different contracts

The existing audit establishes two Framework contracts:

- `tech.kayys.andalus.workflow.WorkflowEngine`: synchronous in-process execution of the Framework's legacy `WorkflowDefinition` and context map, returning `WorkflowResult`, with optional lifecycle methods.
- `tech.kayys.andalus.agent.spi.WorkflowBackend`: backend-neutral durable run-control contract (create/start/suspend/resume/cancel/signal/history/status/list/health/capabilities), implemented by the Gamelan adapter.

They are not interchangeable. Preserve the distinction until all local workflow definition consumers and semantics are mapped. Durable workflow lifecycle belongs behind `WorkflowBackend`; local legacy execution may remain as a lightweight compatibility/local facility or be migrated later.

### A.3 Runtime integration reveals the highest-value immediate consolidation

The 2026-12-18 source audit found:

- `GamelanBackendAdapter` is the existing canonical `WorkflowBackend` implementation for Gamelan SDK run operations.
- `AgentGamelanService` separately invokes Gamelan run lifecycle operations directly while adding agent-memory input enrichment.
- `GamelanCoordinationExecutionEngine` and `GamelanCoordinationWorkflowRegistry` also call the Gamelan client directly. Their definition compilation/fingerprinting/registration responsibilities are separate and should remain separate, but their run-control calls overlap the backend SPI.
- `WorkflowGraphService` writes Gamelan workflow/run/step information into Wayang's graph store as a read-model/provenance projection. It is not a workflow scheduler or execution graph implementation.

**Implementation decision:** keep `WorkflowBackend` as the canonical durable run-control boundary. Migrate direct Gamelan run-control calls in the above services to that SPI where the existing contract fully covers the operation. Keep Gamelan-specific workflow definition compilation, fingerprinting and registration behind a distinct registry/translator capability; do not inflate `WorkflowBackend` into a compiler. Preserve memory enrichment, tenant/correlation metadata and error semantics. Add parity tests before switching callers.

This direct-client consolidation is a higher-confidence and lower-risk first runtime change than deleting or merging graph contracts.

### B.1 Gamelan validation and topology pipeline — current evidence

The inspected Gamelan source shows:

- `WorkflowDefinition.validate()` performs mandatory structural checks, including nodes, IDs, executor selection, dependencies, transitions, IO and DAG cycle detection.
- Runtime `WorkflowValidator` invokes `WorkflowDefinition.validate()`, then runs optional `WorkflowValidatorPlugin` implementations for DAG workflows when enabled.
- `DagValidatorPlugin` repeats cycle detection but also adds configurable DAG-specific policies: root count, orphan/connectivity, depth and width. Those extra policies are not automatically duplicates of structural validation.
- `CompiledWorkflowDefinition.compile()` builds immutable node/dependency/dependent indexes and computes DAG topological order for runtime planning.
- `DefaultDagSchedulerService` is already marked deprecated as a legacy compatibility implementation; its class documentation says the runtime uses compiled topology directly and does not invoke this service.

**Correction to the initial register:** the scheduler consolidation is partly implemented already. Do not remove `DefaultDagSchedulerService` or its SPI merely because it is deprecated; first inspect external plugin consumers and compatibility requirements. Likewise, do not remove the DAG validator plugin wholesale: isolate the duplicate cycle check from its additional configurable graph policies.

### B.2 Gamelan C1 implementation plan

1. Preserve `WorkflowDefinition.validate()` as the portable mandatory structural validation entry point unless a dedicated portable validator is introduced with a clear benefit.
2. Ensure the canonical compiler consumes only a validated definition or returns explicit compile diagnostics; do not silently compile invalid topology.
3. Keep optional plugin validators for extension-specific policy checks (root count, connectivity, max depth/width, domain constraints).
4. Remove duplicate cycle detection from `DagValidatorPlugin` only after tests prove the structural validator always runs in every supported entry path and plugin consumers do not rely on its standalone cycle rule.
5. Keep `CompiledWorkflowDefinition` as the canonical immutable topology representation used by runtime planning.
6. Keep `DefaultDagSchedulerService` deprecated and out of the runtime hot path; remove it only in a separately reviewed compatibility release after plugin API consumers are mapped.
7. Add tests for validation parity across direct `WorkflowDefinition.validate()`, runtime `WorkflowValidator`, plugin-enabled and plugin-disabled modes, and compile entry points.

### C.1 Phase 1 consumer-map status

| Surface | Evidence found | Remaining evidence required |
|---|---|---|
| Andalus declarative graph | Default graph and scheduler implementations and tests exist | All production consumers, runtime adapters, persistence/serialization and external JAR consumers |
| Andalus legacy executable graph | Framework API exists; Runtime `SimpleGraphExecutionContext` has compile-time dependency | Full Framework/Runtime/Wayang imports, service loading, generated/reflection consumers and published artifact compatibility |
| Andalus provenance graph | Separate execution-api contract and default implementation/test exist | Trace/export consumers and persistence format compatibility |
| Andalus durable workflow SPI | Gamelan backend adapter exists | Full caller map and lifecycle parity tests for every direct SDK path |
| Gamelan validator/compiler | Structural validation, plugin validation and canonical compiled topology identified | All validator plugin registrations, direct compile call sites, plugin consumers and failure behavior |
| Gamelan DAG compatibility scheduler | Explicitly deprecated; runtime hot path says it is unused | External SPI/plugin consumers and release/deprecation policy |

### C.2 Immediate implementation order

1. **First:** consolidate Wayang/Andalus runtime direct Gamelan run-control calls behind existing `WorkflowBackend` where contract parity is demonstrated. This removes real duplicate client paths without changing graph semantics.
2. **Second:** complete Gamelan validation conformance tests and remove only the proven duplicate cycle validation while preserving plugin-specific policies.
3. **Third:** complete the Framework/Runtime legacy graph compatibility map; only then propose an adapter or deprecation.
4. **Fourth:** decide the long-term mapping from Andalus declarative agent-plan graphs to Gamelan workflow definitions. Keep schema translation explicit and versioned; never assume the models are isomorphic.

### Verification record

- **Date:** 2026-12-18.
- **Method:** targeted GitHub source inspection and repository code search across current default branches.
- **Build/tests:** not run; source inspection only.
- **Runtime behavior changes:** none in this audit update.
- **Confidence:** high for the cited source-level contract distinctions; incomplete for external consumers, full dependency graph and persisted production data.
