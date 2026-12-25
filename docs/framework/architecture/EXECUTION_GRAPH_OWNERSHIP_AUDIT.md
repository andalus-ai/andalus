# Execution Graph Ownership Audit

**Audit date:** 2026-12-18  
**Scope:** Focused source and repository-search audit of the two Framework graph APIs and the scheduler types with overlapping names. This is not a complete downstream/runtime audit or build verification.

## Executive decision

The Framework currently contains two distinct graph models under the same simple type names. They are not source-, binary-, or semantically interchangeable. The declarative graph in `andalus-workflow` is the canonical graph representation for workflow composition and deterministic dependency readiness. The executable-node graph in `andalus-engine` is a legacy/parallel API whose downstream compatibility status is not yet established.

Do not delete, merge, relocate, or annotate the legacy API as deprecated solely on the evidence in this audit. First complete the consumer and artifact map described below, including the separate `andalus` runtime repository and published JAR consumers.

## 1. Graph model comparison

| Concern | `andalus-workflow.graph` | `andalus-engine.execution` |
|---|---|---|
| Primary abstraction | Declarative graph of operations and data flow | Executable graph whose nodes own execution |
| Graph identity | Typed `ExecutionGraphId`, `GraphVersion` | `UUID` |
| Node identity | Typed `NodeId` | `UUID` |
| Node content | `NodeType`, optional operation descriptor, constraints and metadata | Type/name/status, config, timeout, retry policy, parallelizable flag |
| Node execution | Not embedded in graph node contract | `ExecutionNode.execute(GraphExecutionContext)` |
| Edge semantics | Typed edge, condition, binding and `DependencySemantics` | Condition, optional label and weight |
| Graph policies | `GraphConstraints` | `validate()`, start/end node queries and metadata |
| Scheduling | `GraphScheduler` computes ready set and graph state from node states | `ExecutionScheduler` schedules executable nodes and mutates execution state |
| Default implementation found | `DefaultExecutionGraph`, `DefaultGraphScheduler` | No implementation found by focused code search; absence from search is not proof of no downstream implementation |

### Canonical ownership

Use `tech.kayys.andalus.workflow.graph.ExecutionGraph` for declarative workflow dependency/data-flow graphs. Its `GraphScheduler` owns graph readiness and graph-state derivation. This is the best fit for agent plans that must be validated before execution and for workflow definitions that are executed by an engine/worker.

The `tech.kayys.andalus.execution.ExecutionGraph` family describes a different execution model: executable nodes carry their own asynchronous behavior and mutable status. It cannot be replaced by a declarative graph without defining operation adapters, state ownership, timeout/retry mapping, edge-condition semantics, serialization and lifecycle behavior.

## 2. Scheduler names and responsibilities

Three contracts must remain distinct until a call-path audit proves otherwise:

1. `tech.kayys.andalus.workflow.graph.GraphScheduler`: computes graph readiness, terminal completion and derived graph state from node-state snapshots.
2. `tech.kayys.andalus.execution.control.ExecutionScheduler`: admits/prioritizes whole executions across runtime capacity. It is used by execution-control composition and is not a graph scheduler.
3. `tech.kayys.andalus.execution.ExecutionScheduler`: schedules graph nodes against an `ExecutionGraph` and `ExecutionState`. It is separate from whole-execution admission and is not the same contract as `GraphScheduler`.

Do not consolidate these interfaces by name. A future adapter between graph scheduling APIs would need explicit state/identity mapping and conformance tests.

## 3. Focused source evidence

Inspected source files:

- `framework/andalus-engine/.../execution/ExecutionEngine.java`
- `framework/andalus-engine/.../execution/ExecutionGraph.java`
- `framework/andalus-engine/.../execution/ExecutionNode.java`
- `framework/andalus-engine/.../execution/ExecutionEdge.java`
- `framework/andalus-engine/.../execution/ExecutionScheduler.java`
- `framework/andalus-workflow/.../workflow/WorkflowEngine.java`
- `framework/andalus-workflow/.../workflow/graph/ExecutionGraph.java`
- `framework/andalus-workflow/.../workflow/graph/ExecutionNode.java`
- `framework/andalus-workflow/.../workflow/graph/ExecutionEdge.java`
- `framework/andalus-workflow/.../workflow/graph/GraphScheduler.java`
- `framework/andalus-workflow/.../workflow/graph/DefaultGraphScheduler.java`

Repository search found a concrete `DefaultExecutionGraph` implementation for the declarative workflow graph and tests using `DefaultGraphScheduler`. Focused search did not find a concrete implementation of the legacy `andalus-engine.execution.ExecutionGraph` or its `ExecutionScheduler`. GitHub code search is not a complete proof of non-use: reflection, generated sources, service loading, runtime wiring, published artifacts and external consumers remain to be checked.

The `ExecutionEngine` interface itself exposes agent, workflow and skill execution methods; it does not accept the legacy `ExecutionGraph` as a method parameter. This is evidence of a weakly integrated legacy graph surface, not sufficient evidence to remove it.

## 4. Required follow-up before code deprecation/removal

- Search the `andalus` runtime and Wayang repositories for fully qualified imports, implementations, adapters, CDI producers, service-loader entries, reflection strings and serialization codecs.
- Inspect all modules and tests, not only indexed code-search results.
- Inspect Maven dependency trees and packaged JAR contents for the legacy graph family.
- Identify external/public consumers and any persisted graph representation.
- Decide whether the legacy graph is retained as a distinct lower-level execution API, adapted to the declarative graph, or deprecated with a compatibility bridge.
- If deprecating, add a documented migration adapter and compile-time compatibility tests before setting `forRemoval` or deleting anything.

## 5. Downstream runtime evidence

A focused inspection of the `andalus-ai/andalus` runtime repository found:

- `runtime/andalus-runtime-core/.../execution/SimpleGraphExecutionContext.java` implements the Framework `GraphExecutionContext` contract and imports/returns the legacy `ExecutionGraph` and `ExecutionNode` types. The class is used by the runtime's top-level agent request path; its documentation says graph/node accessors are currently unused on that linear path, but the type dependency remains real.
- `runtime/andalus-workflow-runtime/.../agent/integration/gamelan/graph/WorkflowGraphService.java` records Gamelan workflow definitions, runs, step executions, outputs and failures into `tech.kayys.andalus.graph.GraphStore`. This is a knowledge/property-graph projection and analytics service. It is not an implementation of either execution graph API and must not be conflated with workflow dependency scheduling.
- Focused runtime tree inspection did not find a runtime-owned `ExecutionGraph`, `GraphScheduler` or `ExecutionScheduler` source file. This does not establish that no external modules, generated code, service registrations or downstream applications consume them.

This confirms the legacy executable-node graph family is a live compile-time integration surface in the Runtime, even though the inspected context adapter does not currently populate a graph. A migration must therefore include a paired Framework/Runtime change or a compatibility adapter. Do not remove its types or change the context method signatures in a Framework-only change.

## 6. Workflow execution boundary evidence

The audit also identified two Framework workflow contracts with different levels of responsibility:

- `tech.kayys.andalus.workflow.WorkflowEngine` is a synchronous, in-process definition executor: `execute(WorkflowDefinition, Map<String,Object>)` returns a `WorkflowResult`, with optional pause/resume/cancel methods.
- `tech.kayys.andalus.agent.spi.WorkflowBackend` is a backend-neutral durable run-control SPI: create/start/suspend/resume/cancel/signal, history/status/list, health and capabilities. The Gamelan adapter implements this contract.

They should not be merged into one interface merely because both represent workflow execution. The second contract models durable run lifecycle and remote backend capabilities; the first models direct execution of the Framework's legacy `WorkflowDefinition` object.

Runtime call-path findings:

1. `DefaultExecutionEngine.executeWorkflow` resolves `WorkflowEngine` through CDI and invokes it directly. If no provider exists, it returns a failure. This path does not route through `WorkflowBackend`.
2. `GamelanBackendAdapter` implements `WorkflowBackend` using the Gamelan SDK's run operations. It is the correct adapter boundary for durable workflow lifecycle.
3. `AgentGamelanService` talks directly to `GamelanClient` for create/start/suspend/resume/cancel/signal/history/status and separately enriches inputs with agent memory. This bypasses the backend-neutral SPI.
4. `GamelanCoordinationExecutionEngine` and `GamelanCoordinationWorkflowRegistry` also use `GamelanClient` directly. They compile coordination plans into Gamelan definitions, fingerprint and register them, then create/start runs. Their definition compilation/registration concerns are not provided by `WorkflowBackend`, but their run lifecycle operations overlap it.
5. `WorkflowGraphService` is a graph projection/analytics service over `GraphStore`; it should consume lifecycle events/results and must not become a second workflow scheduler.

### Consolidation direction

- Keep `WorkflowBackend` as the canonical boundary for durable workflow run lifecycle and remote backend operations.
- Keep workflow-definition compilation/registration as a separate capability (for example a definition registry/translator), rather than expanding `WorkflowBackend` into a graph compiler.
- Migrate direct Gamelan run-control calls in `AgentGamelanService` and `GamelanCoordinationExecutionEngine` to the backend SPI where its semantics match. Preserve Gamelan-specific definition fingerprinting/registration behind its dedicated registry.
- Decide separately whether the old synchronous `WorkflowEngine` remains a lightweight local executor or is deprecated after all local consumers and definitions are mapped. Do not silently map its legacy `WorkflowDefinition` to Gamelan's native definition: their schemas and execution semantics differ.
- Add contract tests for run lifecycle parity (create/start/suspend/resume/cancel/signal/history/status) before replacing direct SDK usage. Preserve tenant labels, correlation IDs, error behavior and current memory enrichment.

This identifies a stronger duplication-reduction opportunity than merging the two graph classes: multiple runtime services own separate Gamelan run-control paths despite an existing backend SPI.

## 7. Current compatibility decision

This change is documentation-only. No graph interface, node/edge contract, scheduler, workflow engine, serialized type or runtime behavior is modified. No API is marked deprecated. The ownership clarification is intentionally conservative; the Runtime compile-time dependency is now confirmed, while full call-path, artifact and external-consumer evidence remains outstanding.
