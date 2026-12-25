# Decision Engine and Optional Decision Model

**Status:** Architecture and contract guidance  
**Module home:** andalus-orchestration (subject to existing API ownership and dependency review)  
**Runtime implementation:** andalus

## 1. Design decision

The framework should support a hybrid decision architecture without requiring an LLM.

- The **Decision Engine** provides deterministic, testable and explainable decisions.
- An optional **Decision Model** interprets ambiguous requests and proposes structured plans.
- A **Decision Validator** checks proposals against schemas, capabilities and policy.
- Policy, authorization, budgets and model routing remain authoritative deterministic boundaries.

The Decision Model is an advisory extension, not a privileged orchestrator and not a replacement for deterministic rules.

## 2. Framework/runtime split

The framework owns portable interfaces and semantics: decision inputs, typed proposals, validation outcomes, rule/decision-table abstractions where they are genuinely reusable, model-assistance SPI, and conformance tests.

The runtime owns deployment configuration, bootstrap target resolution, provider registry wiring, secrets references, concrete model adapters, persistence, telemetry exporters and operational controls.

Do not add Quarkus, CDI, provider SDKs, database dependencies, AQLI dependencies, or hardware-specific code to framework contracts. The framework must not depend on the Andalus runtime.

AQLI is an optional inference backend. A Decision Model can run through AQLI, another local runtime, or a remote provider. CPU/GPU choice and quantization belong to runtime execution configuration and capability negotiation, not to portable decision semantics.

## 3. Suggested contract surface

Before adding types, inspect existing orchestration, provider, inference, workflow, governance, security and schema modules. Reuse existing abstractions when semantics match. Do not create duplicate model invocation, policy, capability, task graph, or execution lifecycle contracts.

Potential concepts (names are illustrative until source audit and API design review):

| Concept | Meaning |
|---|---|
| DecisionRequest | Immutable input, trusted execution context reference, task description and constraints |
| DecisionEngine | Executes deterministic rules and coordinates optional assistance |
| DecisionModel | SPI for proposing a structured interpretation/plan |
| DecisionProposal | Versioned, bounded, schema-validatable proposal |
| DecisionValidator | Validates semantics, capabilities, graph structure and policy compatibility |
| DecisionOutcome | Accepted, rejected, needs-clarification, or deterministic-fallback outcome |
| DecisionTrace | Redacted audit metadata and concise decision explanation |
| DecisionTable | Declarative rule input/output contract where useful |

These are design concepts, not a directive to create one Java class per row. Prefer a small cohesive API and typed extension points.

## 4. Decision model semantics

A Decision Model may:
- classify intent and identify candidate task types;
- propose required capabilities and modalities;
- decompose a complex task into candidate steps;
- propose dependency edges and conditional branches;
- identify missing information and request clarification;
- provide concise rationale/evidence references.

It must not:
- authorize tools or external side effects;
- alter policy, budget, tenant identity or security context;
- bypass model routing constraints or explicit pinned-model requests;
- invent registered capability identifiers;
- supply executable code or secrets as a plan;
- be treated as a trusted source for provider availability, prices, model metadata or permission state.

Proposals are untrusted input and must be validated as such.

## 5. Deterministic-first lifecycle

~~~mermaid
sequenceDiagram
  participant Caller
  participant Engine as Decision Engine
  participant Rules as Deterministic Rules
  participant Model as Optional Decision Model
  participant Validator as Proposal Validator
  participant Policy as Policy / Authorization
  participant Planner as Workflow Planner
  Caller->>Engine: DecisionRequest
  Engine->>Rules: Evaluate known rules
  alt Deterministic result is sufficient
    Rules-->>Engine: Decision result
  else Ambiguous or complex
    Engine->>Model: Bounded proposal request
    Model-->>Engine: Structured proposal
    Engine->>Validator: Validate schema and semantics
    Validator-->>Engine: Valid proposal or rejection
  end
  Engine->>Policy: Enforce policy and budget
  alt Approved
    Policy-->>Engine: Approved decision
    Engine->>Planner: Create executable plan
    Planner-->>Caller: Validated plan / outcome
  else Rejected or clarification needed
    Policy-->>Engine: Rejection / clarification
    Engine-->>Caller: Structured outcome
  end
~~~

The engine should skip model inference for simple, explicit operations. Examples include a caller-pinned embedding request or a known transcription capability. If the model is unavailable, invalid, or times out, use deterministic fallback only when it is safe; otherwise return a clarification or structured failure.

## 6. Bootstrap and recursion avoidance

The runtime administrator configures the optional Decision Model target explicitly. Do not route the Decision Model's own bootstrap invocation through a planner that depends on that same Decision Model.

The configured target is still validated against enabled provider/model registration, capability declarations, privacy rules, deployment policy, resource availability and timeouts. The model target can be local or remote. No model weights are bundled in the framework.

A bounded invocation contract should expose timeout, cancellation, maximum output size/token budget, structured-output requirements and typed failure categories. Limit planning iterations and recursion depth. Do not permit model-generated plans to recursively invoke the planner without an explicit bounded policy.

## 7. Declarative decision standards

Decision tables are useful for stable operational rules. OMG DMN can be considered as an optional interchange format, but should not be a mandatory framework dependency. Start with a compact internal decision-table abstraction only if existing policy/rule modules do not already provide the needed semantics. Evaluate DMN compatibility through a separate adapter and conformance suite before adopting a full engine.

DMN and AI-assisted decision are complementary: deterministic tables express known rules; the Decision Model interprets semantic ambiguity and proposes candidate plans.

## 8. Security and trust

- Treat model output, prompts, retrieved content and tool results as untrusted.
- Bind tenant, principal and authorization context from trusted caller/runtime context, not model output.
- Run authorization and budget checks after proposal generation and immediately before protected side effects.
- Keep tool authorization independent of model choice.
- Keep secrets out of proposal schemas, prompts and traces.
- Record a concise explanation and provenance references, not hidden chain-of-thought.
- Validate graph acyclicity, node count, allowed operation types, capability identifiers and payload limits.
- Make fallback and escalation explicit and observable.

## 9. Testing and evaluation

Contract tests should cover:
- deterministic result without any Decision Model implementation;
- model disabled/unavailable/timeout/invalid output;
- schema and semantic validation failures;
- unsupported capability and modality;
- cyclic or oversized proposed plans;
- policy denial, budget exhaustion and authorization failure;
- explicit pinned-model semantics preserved through planning;
- cancellation, deadlines and bounded recursion;
- deterministic replay of rule-based decisions.

Benchmark optional models against representative application-neutral tasks on target CPU and GPU hardware. Evaluate structured adherence, plan validity, capability selection accuracy, injection robustness, latency, memory, throughput and cost. Do not select a default by parameter count alone. Promote a model only after offline evaluation and shadow testing.

## 10. Decision-table and AI model terminology

Use **Decision Engine** for the deterministic framework capability and **Decision Model** for the optional AI-assisted proposal provider. Avoid calling the latter the mandatory orchestrator model. The runtime may expose deployment profiles such as deterministic-only, hybrid-local, and hybrid-managed, but profiles are presets rather than hard-coded product limitations.


## 11. Relationship to existing Framework DecisionEngine APIs

The repository already contains two domain-specific interfaces named `DecisionEngine`:

- `andalus-harness` coordinates an agent-turn `DecisionStrategy` and validates the resulting `AgentDecision` against `DecisionConstraints`. It decides the agent's next action; it is not the federated model catalog or model router.
- `andalus-knowledge` exposes a knowledge-reasoning decision contract over `DecisionRequest` and `KnowledgeContext`. It is scoped to knowledge reasoning.

These APIs must retain their current bounded semantics. Do not broaden either interface to absorb model catalog, provider selection, pricing, hardware placement, budget reservation or workflow planning. Do not add a third unqualified `DecisionEngine` type.

For implementation, name the missing seams explicitly:

- **Model resolution/routing** deterministically resolves AUTO, CAPABILITY, PINNED_MODEL and PREFERRED_MODEL requests against trusted catalog metadata and runtime policy. The policy-aware control plane and operational integrations belong in the Andalus runtime; portable value contracts belong in Framework only when multiple runtimes/consumers need them.
- **Decision Model proposal SPI** optionally interprets ambiguous intent and proposes bounded structured requirements or a plan. It is a semantic adapter over existing `InferenceProvider`, not a second inference abstraction.
- **Agent-turn decision** remains the responsibility of the existing harness `DecisionEngine`.
- **Knowledge reasoning** remains the responsibility of the existing knowledge `DecisionEngine`.

The deterministic-first principle still applies across these boundaries: hard constraints, exact identity, policy, authorization, budget and final validation are deterministic and authoritative. Optional model output is advisory and never grants permission. See [the source audit](DECISION_ENGINE_SOURCE_AUDIT.md) for the inspected contracts and implementation guardrails.
