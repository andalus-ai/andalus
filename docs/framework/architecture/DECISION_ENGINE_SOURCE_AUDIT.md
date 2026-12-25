# Decision Engine Source Audit

**Audit date:** 2026-11-29  
**Scope:** Focused source inspection of Framework contracts relevant to deterministic decisions, workflow planning, inference, capability resolution and authorization. This is not a complete repository audit or build verification.

## Executive finding

The Framework already contains substantial building blocks. The Decision Engine should be composed from these existing contracts and runtime services rather than introduced as a parallel execution/orchestration stack.

The current source does not demonstrate one cohesive, end-to-end deterministic decision service that combines request interpretation, capability constraints, policy/budget checks and model routing. It does provide reusable primitives.

## Existing source and recommended ownership

| Existing source | Existing responsibility | Decision architecture treatment |
|---|---|---|
| `andalus-agent/.../AgentOrchestrator.java` | Sequential, parallel and function-routed multi-agent coordination | Keep as agent coordination. Do not rename or duplicate as DecisionEngine. Audit its synchronous callback assumptions and lifecycle separately. |
| `andalus-engine/.../ExecutionGraph.java`, `ExecutionNode.java`, `ExecutionEdge.java` | Executable graph/DAG abstractions, dependencies, conditions and metadata | Reuse as execution-plan representation where semantics fit. Do not create a second DAG. |
| `andalus-workflow/.../WorkflowEngine.java` | Workflow execution and lifecycle methods | Reuse for execution; it is not request understanding or policy decisioning. |
| `andalus-spi/.../capability/Capability.java`, `CapabilityRegistry.java` | Capability identity, type, descriptor and provider registrations | Reuse as capability catalog foundation. Review metadata for modality, version, constraints and provenance before extending. |
| `CapabilityRouter.java`, `CapabilityRoutingRequest.java`, `CapabilityRoute.java`, `CapabilityRoutingStrategy.java` | Capability routing by provider preference and strategies: direct, first-available, local/remote-first, priority, least-load and weighted | Reuse. It is not yet the full model router contract (AUTO/CAPABILITY/PINNED_MODEL/PREFERRED_MODEL and budget/privacy/context constraints). Extend deliberately rather than duplicate. |
| `andalus-provider/.../inference/InferenceProvider.java` | Completion, streaming, async generation, model listing/info and request validation | Reuse as provider execution abstraction, subject to audit of exact model identity, cancellation, usage, structured output and capability metadata. |
| `InferenceService.java` | Singleton inference routing from model string to provider | Not sufficient as future policy-aware router: it uses a mutable model map, model-prefix matching and provider-validation fallback, which can create ambiguous/non-exact resolution. Preserve compatibility while designing canonical resolution. |
| `andalus-security-core/.../PolicyAuthorizationService.java` | Authorization backed by PolicyEngine and delegation checks | Reuse for authorization. Do not treat authorization as budget/pricing or the entire orchestration policy subsystem. |
| `andalus-execution-api` and `andalus-execution-core` | Invocation pipeline, interceptors, cancellation and execution context | Reuse for invocation lifecycle and enforcement hooks; do not duplicate the execution kernel. |

## Gaps to close before public API implementation

### 1. Keep routing domains separate

- **Capability routing:** select a provider/implementation offering an action or capability.
- **Model routing:** select an exact provider/model/version satisfying modality, capability and operational constraints.
- **Agent routing:** select an agent or workflow owner.

Existing CapabilityRouter is the first. AgentOrchestrator's function router is the third. InferenceService currently performs a basic version of the second. A future policy-aware model resolver must not replace or overload the other two.

### 2. Exact model identity and pin semantics

The current InferenceService prefix match is unsuitable for strict pinning because a request can resolve to a different model ID. The future resolver must use canonical provider/model IDs and optional immutable revisions. A pinned request either executes that exact target or returns a structured failure. Fallback is allowed only when explicitly requested and must be visible in the trace.

Do not silently change current behavior in this documentation change. Treat exact-resolution semantics as compatibility-aware implementation work.

### 3. Decision proposal is not an execution graph

A DecisionRequest/DecisionProposal (if introduced) represents interpretation and proposed requirements. An approved proposal should be translated into the existing ExecutionGraph/Workflow model. Avoid a new PlanGraph that duplicates ExecutionGraph.

A Decision Model SPI should not duplicate InferenceProvider. It should be a narrow semantic role/adapter over existing inference invocation, with bounded structured output and typed failure semantics.

### 4. Policy and budget boundaries

PolicyAuthorizationService provides authorization. The future decision path also needs policy composition for provider/model allowlists, privacy/data residency, budget reservation, cost ceilings, resource/latency constraints and escalation. These may be implemented by existing policy/governance modules or focused services; do not put cost accounting into AuthorizationService.

Authorization and budget checks must remain authoritative and be rechecked before protected execution. Model output is never permission.

### 5. Decision tables and DMN

Do not introduce a decision-table engine until existing policy/guardrail/rule capabilities are inventoried. DMN remains an optional interoperability adapter only if a concrete interchange requirement exists. Current source evidence does not justify a new generic rules engine.

## Recommended minimal implementation sequence

1. Complete ownership and call-path audit of relevant existing contracts and runtime implementations.
2. Define one narrow Decision SPI only for the missing seam: deterministic evaluation plus optional advisory proposal generation. Reuse execution graph, capability registry/router, inference provider and authorization APIs.
3. Add proposal validation and a deterministic-only implementation first; test without any model provider.
4. Add a Decision Model adapter over existing inference abstraction, with explicit bootstrap target, bounded output, timeout/cancellation and deterministic fallback.
5. Add a separate exact model resolver and budget/policy composition without breaking existing provider APIs; retain compatibility adapters during migration.
6. Integrate approved decisions with existing ExecutionGraph and execution pipeline.
7. Add CPU/GPU benchmarks and model-assisted shadow evaluation before enabling model assistance by default.

## Non-goals

- No mandatory LLM, DMN engine, model family or model weights.
- No second workflow engine, execution DAG, generic capability registry or inference provider abstraction.
- No AQLI dependency in Framework.
- No model-generated authorization, secret access or direct tool execution.
- No claim that this audit establishes build/test health or exhaustively inventories every module.


## Additional finding: existing DecisionEngine names are not the proposed model-routing engine

A focused search found two existing interfaces named `DecisionEngine`:

| Existing type | Current semantics | Treatment |
|---|---|---|
| `andalus-harness/.../harness/protocol/DecisionEngine.java` with `DefaultDecisionEngine` | Coordinates a `DecisionStrategy` for an agent turn and validates an `AgentDecision` against `DecisionConstraints`; supports an optional fallback strategy | Preserve as the agent-turn decision API. It already has useful deterministic validation and strategy extension points, but its output is an agent action (tool, inference, wait, delegate, complete, etc.), not a federated model-routing decision. Do not silently broaden its contract. |
| `andalus-knowledge/.../knowledge/reasoning/DecisionEngine.java` | Accepts a knowledge `DecisionRequest` and `KnowledgeContext`, returning a knowledge-domain `Decision` | Preserve as a knowledge/reasoning abstraction. It is not a provider/model router or workflow planner. |

The names overlap conceptually but the contracts have different bounded responsibilities. A future implementation must avoid introducing a third ambiguous public `DecisionEngine` without a package-level ownership decision and migration plan.

The current `andalus-harness` path already supplies `DecisionStrategy`, `DecisionContext`, `DecisionConstraints`, `DecisionValidator`, `DefaultDecisionValidator`, `AgentDecision` and a strategy registry. Its validator checks action/type consistency and tool/delegation constraints. It does not by itself establish provider/model catalog resolution, budget reservation, privacy policy, exact pinned-model identity or execution-graph validation.

### Implementation boundary update

For M1, do not add a parallel generic rules engine or another class named simply `DecisionEngine`. First define the missing seam as two separately named responsibilities:

1. **Model routing/resolution**: deterministic resolution of a caller's AUTO, CAPABILITY, PINNED_MODEL or PREFERRED_MODEL request against a trusted model catalog and operational policy. This belongs in the Andalus runtime control plane, with portable request/result contracts only where shared consumers need them.
2. **Decision-model proposal SPI**: optional bounded semantic interpretation/decomposition over the existing `InferenceProvider` abstraction. The proposal remains advisory and is validated by deterministic runtime policy.

The existing harness `DecisionEngine` may continue to decide an agent's next action after the runtime has supplied validated context and available capabilities. It should not own provider catalog, pricing, hardware placement or model routing.

Before creating public types, inspect the corresponding runtime call paths and downstream usage. Prefer a small capability/model-resolution contract over a new general-purpose rule framework.
