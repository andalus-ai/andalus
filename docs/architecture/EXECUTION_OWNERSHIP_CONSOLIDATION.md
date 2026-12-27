# Execution ownership consolidation

**Status:** first consolidation tranche; ownership decisions and migration constraints  
**Date:** 2026-12-27  
**Scope:** `framework/andalus-execution-api`, `framework/andalus-execution-core`, `framework/andalus-engine`, and `runtime/andalus-runtime-core`

## Why this audit exists

The monorepo has one canonical repository and one Maven root reactor, but execution responsibilities are still distributed across several modules. This document records source-backed boundaries and a safe consolidation direction. It does not authorize deleting modules or changing published coordinates.

## Verified current responsibilities

### 1. `andalus-execution-api` — portable invocation contracts

The module describes itself as the execution API and exposes contracts including:

- `AgentInvocation`, `AgentInvocationHandler`, `AgentResult`, `ExecutionContext`, `ExecutionMetadata`, and `ExecutionLifecycle`;
- cancellation contracts;
- `ExecutionPipeline` in the `execution.pipeline` package;
- checkpoint, attempt, capability, interaction and other execution-related contracts.

Its POM depends on Framework communication and security APIs, but does not directly depend on Quarkus or CDI. Keep this module as the canonical owner of portable invocation and lifecycle contracts. Do not add runtime persistence or transport implementations here.

### 2. `andalus-execution-core` — reusable default invocation implementation

The module contains `DefaultAgentInvocation`, `DefaultExecutionContext`, `DefaultExecutionPipeline`, interceptor composition, cancellation implementations, lifecycle transitions, and additional default execution services.

Its POM depends on `andalus-execution-api` plus communication/security implementations. This is a valid implementation layer when it remains reusable and does not take ownership of host-specific persistence, CDI composition, provider selection or deployment policy.

Keep the module for now. Audit its public implementation surface and its consumers before considering any merge or package move.

### 3. `andalus-engine` — legacy/general graph execution model and compatibility facade

The module currently contains a second execution vocabulary:

- `ExecutionGraph`, `ExecutionNode`, `ExecutionEdge`, `GraphExecutionContext`, `ExecutionState`, `NodeResult`;
- graph `ExecutionScheduler`, scheduling strategies and node conditions;
- `ExecutionEngine`, `ExecutionResult`, `ExecutionStatus`;
- planner/reasoner and service/trigger abstractions.

Its `ExecutionEngine` contract is broader than the invocation pipeline: it executes agent definitions, workflows and skills, and provides optional pause/resume/cancel/status methods. Its graph scheduler schedules graph nodes; it is not the same abstraction as the invocation interceptor pipeline.

The module currently has a direct CDI API dependency and depends on Framework core/workflow/SPI/event modules. This makes it more than a pure execution contract module.

Do not merge it into `andalus-execution-api` merely because both use the word “execution”. The graph/node scheduler and invocation pipeline are different execution models. However, do not let both evolve into competing authoritative lifecycle engines.

### 4. `andalus-runtime-core` — host orchestration and operational authority

Runtime Core depends on `andalus-execution-api` and `andalus-engine`. Its `DefaultExecutionEngine` implements the graph-era `ExecutionEngine` facade and delegates agent work to `AgentExecutionService`, workflow work to a discoverable `WorkflowEngine`, and skill work to a discoverable `SkillRegistry`.

Runtime Core also owns the concrete ReAct execution, CDI discovery/composition, provider and tool wiring, checkpoint stores, execution state persistence and operational integration.

This is the correct layer for host-specific execution orchestration and durable recovery. Framework contracts must not become a second persistence or host composition authority.

## Consolidation decisions

1. **One invocation contract:** `andalus-execution-api` remains the canonical portable contract for an authorized agent invocation and its lifecycle.
2. **One reusable invocation pipeline implementation:** `andalus-execution-core` remains the default reusable implementation of that contract. Do not create another generic interceptor pipeline in Runtime.
3. **One durable host authority:** Runtime Core owns durable execution state, checkpoint transactions, leases/fencing, provider/tool resolution, recovery orchestration and ReAct continuation. Framework may define portable contracts and in-memory/reference implementations, but must not claim host durability.
4. **Graph execution remains distinct until migrated:** `andalus-engine` retains the graph/node scheduler and its compatibility facade during migration. It must not be described as the canonical agent invocation lifecycle or as the durable recovery authority.
5. **Workflow engine integration stays an adapter boundary:** Runtime's workflow delegation remains optional. Gamelan is an independently deployable workflow engine; Andalus must not absorb a second general-purpose workflow engine merely to unify names.
6. **No parallel lifecycle state machines:** Any future mapping between graph execution state and invocation lifecycle must be explicit, one-way at the adapter boundary, and tested. Do not infer state equivalence from enum names.
7. **No destructive module cleanup in this tranche:** Preserve existing classes, public types, serialized forms, module coordinates and tests. Deprecation or relocation requires consumer inventory, migration adapters and compatibility tests.

## Required next source work

### A. Trace actual consumers before moving anything

Build a repository-wide usage inventory for the graph-era types (`ExecutionEngine`, `ExecutionGraph`, `ExecutionNode`, `ExecutionScheduler`, `GraphExecutionContext`, `ExecutionState`, `ExecutionResult`) and invocation-pipeline types (`ExecutionPipeline`, `AgentInvocation`, `ExecutionContext`). Include source imports, CDI producers/consumers, service-loader registrations, tests, examples, generated code and public SDKs.

Classify each consumer as:
- public compatibility consumer;
- Runtime internal consumer;
- optional product/integration adapter;
- test/example only;
- unreferenced candidate (requires a second verification before removal).

### B. Define the graph adapter seam

If graph execution remains useful, define an explicit adapter that translates a graph node invocation into the canonical invocation pipeline without copying lifecycle authority. The graph scheduler may decide *which node is ready*; Runtime's execution host decides *whether and how the corresponding invocation is authorized, admitted, executed, checkpointed and recovered*.

Do not force Gamelan workflow state into the agent invocation lifecycle. Cross-engine coordination must use an explicit integration contract.

### C. Prove lifecycle correctness at the Runtime boundary

The existing continuation guardrails remain in force. In particular:
- a status transition to RUNNING is not a resumed ReAct loop;
- resume must restore the exact agent definition, provider/model revision, tool/skill implementation revisions, transcript and typed continuation cursor;
- authorization and tenant ownership must be revalidated from the current trusted caller;
- side-effect intents/outcomes must be reconciled before any replay;
- pause must quiesce provider/tool work and commit the authoritative checkpoint before publishing PAUSED;
- restart tests must prove continuation without replaying completed operations.

Keep automatic resume fail-closed until those conditions are implemented and tested.

## Build and compatibility constraints

- Preserve the current Java 25 and Quarkus 4.0.2 baseline.
- Keep Framework contracts independent of Quarkus-specific Runtime wiring.
- Do not change Maven coordinates or module membership as part of a naming cleanup.
- Do not publish a BOM until first-party artifact versions and publication eligibility are reconciled.
- Keep optional WorkflowEngine and SkillRegistry integrations optional; no-provider/no-workflow deployments must remain valid where documented.
- Preserve existing module source and tests. No files are authorized for deletion by this audit.

## Validation required for the next implementation tranche

1. Repository-wide type-reference inventory and duplicate-FQN check.
2. Dependency graph report for the four modules, including transitive dependencies and dependency scopes.
3. Focused unit tests for invocation pipeline state transitions and graph scheduler semantics.
4. Runtime component/integration tests proving the actual CDI graph and adapter mapping.
5. Full Maven reactor `clean verify -Pci`, plus explicit builds/tests for intentionally excluded modules.
6. Downstream consumer compilation for public graph and invocation APIs before any deprecation or relocation.

## Current conclusion

There is not one duplicated execution engine that can safely be deleted today. There are **two distinct models with a blurred integration boundary**: an invocation pipeline and a graph/node scheduler. The proper consolidation is to make invocation lifecycle and durable recovery authoritative in the Runtime host, preserve graph scheduling as a distinct model behind an adapter, and prevent the two from growing competing lifecycle/recovery semantics.
