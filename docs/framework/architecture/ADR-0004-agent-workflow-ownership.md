# ADR-0004: Separate Agent Runtime and Durable Workflow Ownership

- **Status:** Accepted
- **Date:** 2026-12-17
- **Decision owners:** Andalus Framework and Runtime maintainers
- **Related decisions:** [ADR-0001 — Execution context ownership](ADR-0001-execution-context-ownership.md), [ADR-0002 — Checkpoint contract ownership](ADR-0002-checkpoint-contract-ownership.md), [ADR-0003 — Execution lifecycle, cancellation and resume](ADR-0003-execution-lifecycle-cancellation-resume.md)
- **Related project:** [Gamelan](https://github.com/andalus-ai/gamelan)

## Context

Andalus is the agentic framework and runtime and is the primary product-level comparison target against agent development frameworks such as Google ADK. Gamelan is a separate, general-purpose workflow execution engine. Gamelan prioritizes agentic workloads as its first demanding qualification workload, but it must remain independent of Andalus and agent-specific semantics.

Both systems necessarily expose execution-related concepts. Without an explicit ownership boundary, they can accumulate duplicate lifecycle managers, graph models, schedulers, checkpoint stores, retry policies, cancellation implementations, tool registries, and observability models. Such duplication creates competing sources of truth and makes the combined system harder to operate than either project independently.

The goal is not to move all workflow functionality into Andalus or make Gamelan mandatory for every agent. The goal is to make Andalus excellent as an independent agent framework/runtime and make the optional Andalus + Gamelan combination stronger for durable, distributed, long-running agentic workloads.

## Decision

Keep Andalus and Gamelan as independent projects with explicit, non-overlapping primary ownership.

### 1. Andalus owns agent semantics and agent execution

Andalus owns:

- Agent definitions, identity, versions, capabilities and lifecycle semantics.
- Agent invocation and execution modes, including single-turn, task and conversation semantics.
- Reasoning loops, planning, evaluation, reflection and agent-specific state transitions.
- Agent delegation, specialist agents and agent-as-tool behavior.
- Model/provider abstractions, routing, fallback and inference policies.
- Tool contracts, discovery, authorization integration and invocation semantics.
- MCP, A2A and other agent protocol integrations.
- Agent memory, conversation context, RAG and knowledge access.
- Agent-specific budgets, safety policies and governance.
- Agent execution traces and agent/model/tool observability.
- Portable agent invocation, result, error, cancellation and checkpoint contracts.

Andalus MUST remain usable without Gamelan. It may provide an embedded or local execution path for bounded, interactive and lightweight agent execution. This path must not grow into a second durable distributed workflow engine.

### 2. Gamelan owns workflow semantics and durable orchestration

Gamelan owns:

- Workflow definitions, workflow modes, graph validation and compilation.
- Typed workflow/node ports, data bindings and compiled execution plans.
- Workflow run identity, lifecycle arbitration and authoritative run state.
- Scheduling, dispatch, executor placement and worker coordination.
- Durable execution history, checkpoints, leases, fencing and recovery.
- Generic retry, timeout, deadline, cancellation and suspension/resumption semantics.
- Generic fan-out, fan-in, joins, nested workflows and bounded dynamic sub-executions.
- Workflow-level idempotency coordination, failure reconciliation and compensation primitives.
- Workflow execution events and workflow-level observability.

Gamelan MUST remain usable without Andalus. Its kernel and public workflow contracts MUST NOT import agent domain types or require an LLM, model provider, memory system, MCP implementation or agent framework.

Agentic execution is a priority workload and qualification profile, not a new mandatory workflow mode and not a reason to add agent-specific semantics to the kernel.

### 3. Integration is through explicit adapters and versioned contracts

The integration direction is:

`Wayang / application -> Gamelan executor adapter -> Andalus agent invocation API`

The adapter translates a generic executor request into an Andalus invocation and maps the structured result, error and lifecycle signals back to Gamelan.

The integration MUST:

- Use stable, versioned, language-neutral invocation envelopes at process boundaries.
- Propagate authenticated execution identity, tenant scope, trace context, deadline and cancellation through an explicit execution-context envelope.
- Keep trusted identity and security metadata separate from user-controlled workflow input.
- Define idempotency and retry behavior for agent invocations and external tool side effects.
- Make unsupported pause/resume/checkpoint capabilities explicit; never claim resumability unless the configured agent implementation, provider, tool executor and checkpoint store support it.
- Avoid passing Andalus implementation classes into Gamelan's portable contracts.
- Avoid making Gamelan's workflow run state the agent's conversation memory, or making agent memory the authoritative workflow run state.

Andalus may offer a Gamelan integration module, but the core Andalus framework MUST NOT depend on Gamelan.

### 4. One owner per capability

Before adding an execution-related class, API, SPI, service or persistence model, contributors MUST search both repositories and the integration modules. If a capability already exists, extend or adapt its owning contract rather than introducing a parallel abstraction.

A concept may appear in both projects only when its semantics and scope differ and the boundary is explicit. For example:

- Agent invocation lifecycle (Andalus) is distinct from workflow run lifecycle (Gamelan).
- Agent checkpoint/context (Andalus) is distinct from workflow execution checkpoint/history (Gamelan).
- Agent reasoning/coordination graph (Andalus) is distinct from durable executable workflow graph (Gamelan).
- Agent/tool trace (Andalus) is distinct from workflow/node execution history (Gamelan).
- Agent budget (Andalus) is distinct from workflow scheduling/resource quota (Gamelan).

Shared wire formats or neutral value contracts should be extracted only when there are multiple genuine consumers and a stable semantic owner. Do not create a third "common" project merely to hide unclear ownership.

### 5. Wayang owns business composition and authoring

Wayang owns business-facing workflow and application semantics, including visual authoring and composition of agentic, integration/EIP, BPMN, DMN, BI and human-operation capabilities.

Wayang Studio is an authoring and management surface, not the runtime authority. It may inspect and author definitions for Andalus and Gamelan, but must not duplicate either engine's execution lifecycle, scheduler, checkpoint store or agent reasoning runtime.

## Ownership matrix

| Capability | Authoritative owner | Integration/consumer |
|---|---|---|
| Agent identity, definition and lifecycle | Andalus | Wayang, Gamelan adapter |
| Agent reasoning, planning and evaluation | Andalus | Gamelan invokes through executor |
| Model/provider routing | Andalus | Agent implementations |
| Agent tools, MCP and A2A | Andalus | Agent implementations |
| Agent memory, conversation and RAG | Andalus | Agent implementations |
| Agent invocation contract | Andalus | Gamelan adapter, applications |
| Workflow definition and graph compiler | Gamelan | Wayang, applications |
| Workflow/node typed ports and bindings | Gamelan | Workflow authors and executors |
| Workflow run lifecycle and scheduler | Gamelan | Runtime hosts and SDKs |
| Durable workflow state and recovery | Gamelan | Persistence adapters |
| Generic worker/executor SPI | Gamelan | Andalus adapter, other frameworks |
| Agent-specific execution policy | Andalus | Adapter maps supported policy |
| Workflow retry, lease and dispatch policy | Gamelan | Executors |
| Business process semantics and visual authoring | Wayang | Andalus and Gamelan |
| Cross-engine identity/trace propagation | Explicit versioned integration envelope | All participating runtimes |

## Alternatives considered

### Move all Gamelan workflow functionality into Andalus

Rejected. It would make the agent framework own a general-purpose workflow engine, couple workflow consumers to agent dependencies and semantics, and remove Gamelan's independent value for non-agent workloads. It would also make Andalus larger and harder to embed in applications that need agents but not durable orchestration.

### Keep Gamelan but make it mandatory for Andalus

Rejected. Interactive assistants, single-turn agents, embedded applications and simple agent tasks should not require a workflow service or durable workflow store.

### Let both projects implement their own durable workflow engines

Rejected. It creates duplicate schedulers, run managers, retry/cancellation semantics, checkpoint stores and recovery behavior. The projects may have separate scoped lifecycle contracts, but only Gamelan owns durable workflow orchestration.

### Make Gamelan agent-specific

Rejected. Agentic workloads are its first priority for engineering and qualification, not its kernel's domain. Gamelan must continue to support integration, BPMN, DMN, data processing and other workflow workloads without Andalus.

## Consequences and follow-up

1. Maintain a cross-repository capability inventory with one authoritative owner and named adapters.
2. Audit existing overlapping types and services before adding new public APIs.
3. Reconcile existing Andalus execution graph, workflow graph and provenance graph concepts by scope; do not merge or delete them without consumer mapping.
4. Reconcile existing checkpoint stores by payload and recovery guarantee; do not conflate agent context, agent checkpoint, workflow checkpoint and generic state snapshot.
5. Consolidate Andalus-to-Gamelan integration behind one supported adapter path; remove duplicate bridges only after downstream consumers and compatibility are mapped.
6. Ensure Gamelan's framework is plain-JVM portable and Andalus remains usable without Gamelan.
7. Add cross-project contract tests for invocation, identity propagation, cancellation, timeout, idempotency, failure mapping and supported recovery semantics.
8. Keep this ADR, repository guidance, architecture diagrams and roadmaps aligned.

This ADR establishes ownership. It does not claim that the implementation has already completed the required consolidation or production verification.
