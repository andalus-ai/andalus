# Andalus execution ownership: source-level audit tranche

**Status:** Source/POM findings verified; consolidation decisions remain provisional pending consumer and call-site mapping.  
**Repository:** `andalus-ai/andalus`  
**Baseline:** `c648ae8dd75a63fa32c3408ee8b69f3a8885b261`  
**Date:** 2027-01-01

## Executive conclusion

The current source does not yet demonstrate one canonical execution and recovery model. At least three independently expressed surfaces coexist:

1. Portable invocation contracts/defaults in `andalus-execution-api` and `andalus-execution-core`.
2. Harness execution state, checkpoint, action-journal and recovery coordination.
3. Graph/agent/workflow/skill execution contracts in `andalus-engine`, composed by Runtime Core.

There are also Agent-level orchestration in `andalus-agent` and graph-based multi-agent orchestration in `andalus-orchestration`.

These are not automatically redundant: invocation, graph scheduling, governance journaling and durable host recovery can be distinct concerns. The problem is unclear ownership and authority. **Do not add another execution abstraction until these boundaries are resolved.**

## 1. Verified module inventory

Tracked Java source counts from `src/main/java` and `src/test/java`:

| Module | Main | Test | Total |
|---|---:|---:|---:|
| `andalus-agent` | 27 | 10 | 37 |
| `andalus-harness` | 810 | 100 | 910 |
| `andalus-knowledge` | 827 | 9 | 836 |
| `andalus-execution-api` | 386 | 3 | 389 |
| `andalus-execution-core` | 77 | 34 | 111 |
| `andalus-engine` | 71 | 5 | 76 |
| `andalus-orchestration` | 31 | 5 | 36 |
| `andalus-workflow` | 42 | 1 | 43 |
| `andalus-spi` | 268 | 9 | 277 |
| `andalus-plugin` | 46 | 12 | 58 |
| `andalus-extension` | 39 | 0 | 39 |
| `andalus-runtime-core` | 218 | 194 | 412 |

Counts are complexity/verification signals, not evidence that a module should be deleted. In particular, Knowledge's 827 main Java files and 9 test Java files warrant a coverage audit; tests may exist in other forms or modules.

## 2. Execution authority findings

### 2.1 Execution API/Core is the clearest portable invocation boundary

Evidence:
- `execution.AgentInvocation` pairs `AgentRequest` with `ExecutionContext`.
- API contains invocation factory/handler/chain/interceptor and pipeline contracts.
- Execution Core contains `DefaultAgentInvocation` and default pipeline implementations.
- Their POM descriptions explicitly distinguish contracts from defaults.

**Direction:** Retain this as the canonical portable invocation boundary. Keep host persistence and durable recovery out of this API.

### 2.2 Harness contains an independent execution/recovery subsystem

Evidence:
- `harness.execution.ExecutionCoordinator` exposes state store, checkpoint manager, action journal, recovery strategy, checkpoint, restore and recover operations.
- `DefaultExecutionCoordinator` defaults to in-memory state, checkpoint, journal and recovery implementations.
- `ExecutionLifecycleCoordinator` describes durable state as authoritative and HarnessLifecycle as a process-local projection.
- Checkpoint types exist under both `harness.execution.checkpoint` and `harness.consistency.checkpoint`.
- Recovery types exist under `harness.execution.recovery`, `harness.consistency.recovery` and `harness.journal`.

Harness POM claims abstract/envelope classes and "core infrastructure with no external dependencies", yet depends directly on inference API, extension, core, SPI, tool, workflow, governance, security API, execution API/core, state API/core and Knowledge.

**Direction:** Treat Harness as a governance/action-journal/compensation substrate candidate, not a second durable agent lifecycle authority. Map every type to action compensation, context snapshot, lifecycle checkpoint or recovery evidence before consolidating. These data semantics are not interchangeable merely because they use similar names.

### 2.3 Engine is a separate graph/workflow/skill execution facade

Evidence:
- `engine.ExecutionEngine` executes AgentDefinition, WorkflowDefinition and SkillDefinition and also exposes pause/resume/cancel/status/result by execution ID.
- `service.ExecutionService` separately starts agents, skills and workflows, lists executions and exposes pause/resume/cancel.
- Engine depends on Execution API, CDI API, Core, Workflow, SPI and Event.
- Runtime Core depends on Engine as well as Execution API, Harness and Agent.

**Direction:** Graph scheduling may remain a distinct capability, but its lifecycle operations must project/delegate to the Runtime's authoritative execution record. It must not create a competing durable state machine.

### 2.4 Agent and Orchestration expose overlapping orchestration surfaces

Evidence:
- `andalus-agent` contains Agent, AgentOrchestrator, ReAct/Plan-and-Solve/Reflection/Research agents, runtime registration and memory helpers.
- `andalus-orchestration` contains WorkflowGraph, CompiledWorkflow, AgentNode, MultiAgent, state reducers, coordination leases/barriers/blackboard and tool mapping.
- Orchestration depends on Agent, Provider, Tool, SPI, Jackson and provided Vert.x.

**Direction:** Prefer one user-facing orchestration model. Graph scheduling can be an optional advanced strategy behind it. Do not force application developers to choose between competing orchestration APIs for ordinary multi-agent work. Their semantic differences, state ownership, cancellation and persistence need call-site verification first.

### 2.5 Runtime Core is a composition hotspot

Its POM depends on Agent, Execution API, Engine, Harness, SPI, Provider, A2A, Plugin SPI, observability, health, resilience, memory and embedding. It also includes Quarkus Arc, REST client/server, OpenAPI, health, Vert.x, Hibernate ORM/Panache, AWS KMS, Mutiny, JGit and Caffeine. The POM describes it as bridging to the Harness governance/checkpoint substrate.

**Direction:** Keep Runtime Core as host/composition root for now. Split only proven optional adapters when a real consumer needs to omit them. Do not mechanically split by dependency count.

## 3. Concrete maintainability/correctness signals

### E-01 — Harness POM metadata does not match its dependency surface

The POM describes an abstract/envelope library with no external dependencies, but has a substantial set of direct Andalus dependencies listed above. This is a low-risk metadata correction candidate, but update it with an accurate module scope.

### E-02 — Knowledge POM repeats the Harness description

Knowledge POM repeats the same abstract/envelope description while depending on Extension, Core, Project, RAG, Embedding and Execution API, plus provided CDI API. Its metadata does not explain Knowledge ownership. Correct after package ownership mapping; do not relocate classes based on POM text alone.

### E-03 — AgentOrchestrator has unmanaged executor and mutable registry

In `AgentOrchestrator`:
- Creates `Executors.newVirtualThreadPerTaskExecutor()` as an instance field.
- Exposes no close/shutdown lifecycle.
- Stores registrations in mutable `LinkedHashMap` without documented thread-confinement/synchronization.
- Registration can occur while parallel/routed operations read or iterate the map.

**Impact:** Long-lived instances have no explicit executor release contract; concurrent registration/execution can race.

**Direction:** Prefer caller-owned executor injection or explicit close lifecycle; define registration as immutable after build or provide safe registry semantics. Do not introduce another orchestration framework to solve this local issue.

### E-04 — Agent configuration is mutable on the Agent instance

`Agent` and `BaseReActAgent` expose mutators for provider, model, memory, system prompt, tools, approval mode, workspace, cancellation token, checkpoint bridge and execution ID.

**Impact:** If an Agent instance is shared across concurrent invocations, execution-scoped state may be overwritten or leak across requests unless Runtime isolates instances or enforces serialization.

**Direction:** Trace Runtime construction and invocation first. Prefer immutable agent definition/configuration plus invocation-scoped state where feasible. Do not change the public Agent contract until product/plugin consumers and sharing behavior are known.

## 4. Provisional canonical ownership target

| Concern | Canonical responsibility | Adapter / non-owner |
|---|---|---|
| User-facing Agent API | `andalus-agent` | Provider-specific implementation |
| Single invocation contract | `andalus-execution-api` | Execution Core defaults |
| Durable execution identity/state/checkpoint/recovery | Runtime host, one authoritative transaction | Harness journal/compensation; DB adapters |
| Graph scheduling | Engine or reviewed graph adapter | Must delegate lifecycle to Runtime |
| Advanced multi-agent graph | Orchestration as optional strategy | Not a competing lifecycle |
| Workflow engine | Optional Gamelan adapter | No mandatory second workflow runtime |
| Governance/action journal/compensation | Harness, after package ownership review | No parallel durable execution state machine |
| Knowledge/RAG/memory | One package-level ownership map across Knowledge, Memory, RAG, Context and Project | Stores/providers opt-in |
| Host composition | Runtime Core / deployment profile | Transport, DB, KMS, git and vendor adapters selectable |

This target preserves current modules and public contracts pending consumer mapping. It is not authorization to delete or merge modules.

## 5. Required next work

1. Build a public type/import/call-site graph for Harness, Knowledge, Execution API/Core, Engine, Orchestration and Runtime Core.
2. Trace the actual request path: transport/auth -> trusted tenant/principal -> Agent resolution -> invocation -> provider/tool -> checkpoint/journal -> terminal state/recovery.
3. Identify Runtime producers/factories that instantiate or mutate Agent; prove whether an instance is shared across concurrent requests.
4. Verify graph engine pause/resume/cancel/status delegates to the same Runtime execution record.
5. Inventory checkpoint/recovery formats and consumers before choosing one durable transaction model.
6. Run supported Java 25 Maven reactor and focused module tests. This document is static inspection, not build/test evidence.

## 6. Non-claims

- No claim that the Maven reactor builds.
- No claim that all modules are externally consumed or publishable.
- No claim that Harness and Execution API checkpoint models are interchangeable.
- No claim that Agent instances are currently shared concurrently; Runtime path verification is required.
- No source, module, API, field, method, import, schema or test was removed or changed in this audit tranche.
