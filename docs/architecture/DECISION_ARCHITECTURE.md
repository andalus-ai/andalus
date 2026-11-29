# Andalus Decision Architecture

**Status:** Approved architectural direction; implementation is phased  
**Owner:** Andalus Runtime  
**Related contract module:** andalus-framework/framework/andalus-orchestration

## 1. Decision: deterministic foundation, optional model assistance

Andalus must not require an LLM to make every orchestration decision. Most operational decisions are better handled by deterministic, testable, explainable logic: provider allowlists, capability matching, routing-mode semantics, budget enforcement, privacy constraints, resource limits, retry eligibility, and policy evaluation.

The recommended architecture is hybrid:

1. **Decision Engine (mandatory capability):** deterministic rules, policy evaluation, capability resolution, decision tables, and routing logic. It remains operational when no model is configured or available.
2. **Decision Model (optional extension):** an AI model that interprets ambiguous natural-language requests, classifies intent, proposes capability requirements, decomposes complex tasks, and drafts structured plans.
3. **Decision Validator and Policy Enforcement (mandatory):** validates every proposal against authoritative policy, permissions, budgets, capability declarations, and execution constraints. A model proposal is never authorization.
4. **Execution Planner and Router:** converts an approved proposal into a validated execution plan and resolves models/providers according to the existing routing contract.

Do not describe the Decision Model as the authority or as a mandatory "orchestrator LLM". It is a replaceable planning assistant.

## 2. Responsibility boundaries

| Component | Responsibility | Authority |
|---|---|---|
| Decision Engine | Deterministic rules and known decision paths | Authoritative for its rule domain |
| Decision Model | Interpret ambiguous requests and propose plans | Advisory only |
| Decision Policy | Hard constraints, priorities and governance | Authoritative |
| Decision Validator | Validate proposal structure and policy compliance | Authoritative |
| Capability Resolver | Match requirements to registered capabilities | Authoritative |
| Model Router | Resolve eligible provider/model candidates | Authoritative within policy |
| Workflow Planner | Build executable DAG from approved intent | Produces plan; cannot grant permissions |
| Execution Runtime | Execute exact resolved invocation | Executes, does not reinterpret policy |

The Decision Model must not select or authorize arbitrary tools, reveal secrets, change policy, bypass budgets, or override pinned-model semantics.

## 3. Decision lifecycle

~~~mermaid
flowchart TD
  A[Application request] --> B[Normalize identity, context and constraints]
  B --> C{Deterministic rules sufficient?}
  C -->|Yes| D[Deterministic decision]
  C -->|No and model enabled| E[Configured Decision Model]
  C -->|No model / unavailable| F[Safe deterministic fallback or clarification]
  E --> G[Structured decision proposal]
  G --> H[Schema and semantic validation]
  D --> I[Policy and budget enforcement]
  H --> I
  F --> I
  I -->|Rejected| J[Structured rejection / clarification]
  I -->|Approved| K[Capability resolution]
  K --> L[Model routing and workflow planning]
  L --> M[Authorized execution]
  M --> N[Trace, usage and outcome]
~~~

The deterministic path should be preferred for simple and known operations. The model path is invoked only when it adds measurable value. Examples that generally do not need a Decision Model include a direct embedding request with a known model pin, a known transcription operation, or a simple capability lookup.

## 4. Decision Model bootstrap

Avoid recursive model selection. The Decision Model is configured explicitly by deployment administration (and optionally overridden by a more restrictive tenant policy). It is not selected by invoking itself through the general-purpose model router.

Configuration identifies a logical provider/model target and execution profile, not bundled model weights:

~~~yaml
andalus:
  decision:
    mode: hybrid # deterministic | hybrid | model-assisted
    model:
      enabled: true
      target:
        provider: local-aqli
        model: decision-small
        version: null
      execution:
        preferred-device: auto # auto | cpu | gpu
        require-structured-output: true
        timeout: 3s
      fallback:
        mode: deterministic
        on-unavailable: deterministic-or-clarify
    planning:
      max-iterations: 3
      max-proposal-tokens: 1200
~~~

This is an illustrative configuration contract, not a promise that these keys are implemented. The bootstrap target must still pass startup validation and deployment security/resource policy. AQLI may host the model locally, but any runtime implementing the relevant inference contract may be used.

No model weights should be bundled with the Andalus runtime. CPU and GPU execution are runtime capabilities, not assumptions embedded in the Decision Model API. Quantization and model format are deployment concerns.

## 5. Choosing a Decision Model

Do not prescribe a particular model family or parameter count as the architecture default. Select a model only after evaluating a representative workload on target hardware.

Evaluation dimensions:
- Structured-output/schema adherence and recovery from malformed output.
- Intent classification and capability identification accuracy.
- Plan validity, completeness, dependency ordering and unnecessary-step rate.
- Tool/capability selection precision and recall.
- Robustness to prompt injection and untrusted retrieved/tool content.
- Latency (cold and warm), memory footprint, CPU throughput and GPU utilization.
- Token consumption, energy/resource cost, and operational availability.
- Deterministic fallback behavior when inference times out or is unavailable.

A small model is a sensible deployment profile when it meets these quality thresholds, but parameter count alone is not a quality metric. Function-calling-specialized models may be useful for structured dispatch but should not automatically be treated as general reasoning/planning models. Benchmark candidate models and runtimes; keep the model replaceable.

## 6. Decision proposal contract

The model returns a bounded, versioned structured proposal. Conceptually it contains:
- normalized intent/task category;
- required capabilities and modalities;
- candidate workflow steps and dependency edges;
- rationale/evidence references (not hidden chain-of-thought);
- unresolved questions or missing inputs;
- risk/uncertainty indicators;
- optional model preferences, never privileged overrides.

The proposal must not contain executable code or bearer credentials. Tool arguments and external side effects are created only through authorized application/tool contracts. The validator rejects unknown capability IDs, invalid graph edges, cycles where a DAG is required, disallowed tools, unsupported modalities, and policy conflicts.

Record concise decision explanations and evidence references. Do not persist or expose private internal reasoning traces.

## 7. Decision tables and standards

Represent stable, inspectable business/operational rules declaratively where useful. Decision tables are appropriate for provider allowlists, routing constraints, budget tiers, and known task-to-capability mappings.

OMG Decision Model and Notation (DMN) is a candidate interoperability format for decision tables, but Andalus should not make DMN a mandatory dependency or adopt a DMN engine before validating the need. Start with a small internal, versioned decision-table contract and an adapter boundary. Add DMN import/export or execution support only when interoperability requirements justify it.

The Decision Model is not DMN: DMN expresses explicit decisions/rules; an AI Decision Model handles semantic interpretation and proposes plans. Keep these complementary.

## 8. Failure and escalation policy

- If the Decision Model is disabled, deterministic decisions continue.
- If it times out, returns invalid structured output, or is unavailable, use deterministic fallback when safe.
- If ambiguity cannot be resolved safely, request clarification instead of guessing.
- Never relax hard policy, budget, privacy, or authorization constraints during fallback.
- Stronger reasoning-model escalation is optional and governed by explicit cost, privacy, provider and latency policy.
- Bound planning iterations, tokens, wall-clock time and recursive decomposition depth.
- Prevent self-invocation loops and duplicate plan execution with stable decision/step identifiers and idempotency controls.

## 9. Observability and evaluation

Record decision mode, model target and resolved identity (when used), schema version, validation outcome, policy result, fallback/escalation reason, latency, token/resource usage, and resulting execution outcome. Redact sensitive inputs and do not log full prompts by default.

Maintain an offline evaluation set of representative application-neutral tasks. Measure decision quality and operational cost before promoting a Decision Model or changing its configuration. Use shadow evaluation before allowing a new model to influence production plans.

## 10. Ownership

- Reusable, transport-neutral proposal, policy, capability, and decision SPI contracts belong in andalus-framework, primarily the existing andalus-orchestration module after overlap review.
- Runtime bootstrap configuration, provider registry wiring, secrets references, telemetry exporters, runtime adapters and deployment profiles belong in andalus.
- AQLI provides optional model inference, local model lifecycle and CPU/GPU execution.
- Aljabr provides reusable compute/model primitives.
- Applications retain domain intent, tool permissions, and domain-specific workflow semantics.

## 11. Implementation sequence

1. Inventory existing orchestration, provider, policy and workflow contracts; avoid duplicate SPIs.
2. Define immutable framework contracts and deterministic engine conformance tests.
3. Implement deterministic decision tables and policy integration.
4. Add optional Decision Model SPI and structured proposal validation.
5. Add bootstrap configuration and inference adapter integration.
6. Add evaluation harness, CPU/GPU benchmarks, shadow mode and operational telemetry.
7. Enable model-assisted planning selectively by deployment profile.

This document is an architecture decision, not a claim that the runtime or framework already implements these components.
