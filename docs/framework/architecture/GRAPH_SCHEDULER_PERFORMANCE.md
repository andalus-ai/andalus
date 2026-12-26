# Workflow Graph Scheduler - Focused Performance Improvement

Date: 2026-12-26
Status: Implemented as a focused optimization; CI validation pending
Scope: framework/andalus-workflow only

## Decision

Keep the declarative workflow graph and GraphScheduler as the canonical graph representation and readiness contract. This change does not introduce another graph engine, scheduler SPI, checkpoint abstraction, or Gamelan dependency.

## Change

DefaultGraphScheduler.computeReadySet previously iterated every graph node and called graph.incomingEdges(node.id()) for each pending node. The default graph implementation answers that query by scanning the full edge set. For V nodes and E edges, readiness calculation therefore performed O(V * E) edge inspections in the worst case.

The scheduler now builds a local incoming-edge index in one pass over graph.edges(), then evaluates each node against only its incoming edges. The scheduling pass is O(V + E) time and O(E) temporary index space. The index is local to one call, so there is no mutable cache, invalidation problem, cross-execution state, or synchronization overhead. The graph remains immutable and the public API is unchanged.

The implementation preserves the existing dependency rules:

- HARD: predecessor must be COMPLETED.
- SOFT: predecessor may be COMPLETED or SKIPPED.
- OPTIONAL: predecessor must be terminal.
- EXCLUSIVE: predecessor must be COMPLETED (unchanged existing semantics).

## Regression coverage

Added a deterministic test covering all four dependency semantics and an independent root node. Existing topology and sequential-readiness tests remain.

## Deliberate non-goals

- No benchmark numbers are claimed; a repeatable benchmark should be added only after the build/test baseline is restored.
- No changes to graph construction, public graph contracts, execution lifecycle, persistence, pause/resume, or graph storage.
- No changes to the legacy executable-node graph family; its compatibility mapping remains governed by EXECUTION_GRAPH_OWNERSHIP_AUDIT.md.
- No changes to Gamelan integration or dependencies. Gamelan remains optional and is not replaced by a second durable workflow engine.

## Validation status

The source and test changes are prepared for CI. Maven was not executed in this environment, so module test results must be taken from the pull request checks rather than inferred from the source edit.
