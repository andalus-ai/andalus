package tech.kayys.andalus.workflow.graph;

import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class WorkflowGraphTest {

    @Test
    void testExecutionGraphConstructionAndTopology() {
        NodeId startId = NodeId.of("start");
        NodeId procId = NodeId.of("process");
        NodeId endId = NodeId.of("end");

        ExecutionNode startNode = DefaultExecutionNode.of(startId, NodeType.OPERATION);
        ExecutionNode procNode = DefaultExecutionNode.of(procId, NodeType.OPERATION);
        ExecutionNode endNode = DefaultExecutionNode.of(endId, NodeType.OPERATION);

        ExecutionEdge edge1 = DefaultExecutionEdge.dependsOn(startId, procId, DependencySemantics.HARD);
        ExecutionEdge edge2 = DefaultExecutionEdge.dependsOn(procId, endId, DependencySemantics.HARD);

        ExecutionGraph graph = DefaultExecutionGraph.builder()
                .id(ExecutionGraphId.of("graph-1"))
                .addNode(startNode)
                .addNode(procNode)
                .addNode(endNode)
                .addEdge(edge1)
                .addEdge(edge2)
                .build();

        assertEquals(3, graph.nodes().size());
        assertEquals(2, graph.edges().size());

        assertEquals(1, graph.outgoingEdges(startId).size());
        assertEquals(procId, graph.outgoingEdges(startId).iterator().next().to());

        assertEquals(1, graph.incomingEdges(procId).size());
        assertEquals(startId, graph.incomingEdges(procId).iterator().next().from());
    }

    @Test
    void testGraphSchedulerReturnsEmptyForEmptyGraph() {
        ExecutionGraph graph = DefaultExecutionGraph.builder()
                .id(ExecutionGraphId.of("empty-graph"))
                .build();

        ReadySet ready = new DefaultGraphScheduler().computeReadySet(graph, Map.of());

        assertFalse(ready.hasReadyNodes());
        assertTrue(ready.blockedNodeIds().isEmpty());
    }

    @Test
    void testGraphSchedulerReadySet() {
        NodeId n1 = NodeId.of("n1");
        NodeId n2 = NodeId.of("n2");
        NodeId n3 = NodeId.of("n3");

        ExecutionNode node1 = DefaultExecutionNode.of(n1, NodeType.OPERATION);
        ExecutionNode node2 = DefaultExecutionNode.of(n2, NodeType.OPERATION);
        ExecutionNode node3 = DefaultExecutionNode.of(n3, NodeType.OPERATION);

        ExecutionEdge e1 = DefaultExecutionEdge.dependsOn(n1, n2, DependencySemantics.HARD);
        ExecutionEdge e2 = DefaultExecutionEdge.dependsOn(n2, n3, DependencySemantics.HARD);

        ExecutionGraph graph = DefaultExecutionGraph.builder()
                .id(ExecutionGraphId.of("graph-sched"))
                .addNode(node1)
                .addNode(node2)
                .addNode(node3)
                .addEdge(e1)
                .addEdge(e2)
                .build();

        GraphScheduler scheduler = new DefaultGraphScheduler();

        ReadySet ready = scheduler.computeReadySet(graph, Map.of());
        assertEquals(Set.of(node1), ready.readyNodes());
        assertTrue(ready.hasReadyNodes());

        ready = scheduler.computeReadySet(graph, Map.of(n1, NodeState.COMPLETED));
        assertEquals(Set.of(node2), ready.readyNodes());

        ready = scheduler.computeReadySet(graph, Map.of(n1, NodeState.COMPLETED, n2, NodeState.COMPLETED));
        assertEquals(Set.of(node3), ready.readyNodes());

        ready = scheduler.computeReadySet(graph, Map.of(n1, NodeState.COMPLETED, n2, NodeState.COMPLETED, n3, NodeState.COMPLETED));
        assertFalse(ready.hasReadyNodes());

        assertTrue(scheduler.isGraphFinished(graph, Map.of(n1, NodeState.COMPLETED, n2, NodeState.COMPLETED, n3, NodeState.COMPLETED)));
        assertEquals(GraphState.COMPLETED, scheduler.deriveGraphState(graph, Map.of(n1, NodeState.COMPLETED, n2, NodeState.COMPLETED, n3, NodeState.COMPLETED)));
    }

    @Test
    void testGraphSchedulerPreservesDependencySemantics() {
        NodeId hardSource = NodeId.of("hard-source");
        NodeId hardTarget = NodeId.of("hard-target");
        NodeId softSource = NodeId.of("soft-source");
        NodeId softTarget = NodeId.of("soft-target");
        NodeId optionalSource = NodeId.of("optional-source");
        NodeId optionalTarget = NodeId.of("optional-target");
        NodeId exclusiveSource = NodeId.of("exclusive-source");
        NodeId exclusiveTarget = NodeId.of("exclusive-target");
        NodeId independent = NodeId.of("independent");

        ExecutionGraph graph = DefaultExecutionGraph.builder()
                .id(ExecutionGraphId.of("graph-dependency-semantics"))
                .addNode(DefaultExecutionNode.of(hardSource, NodeType.OPERATION))
                .addNode(DefaultExecutionNode.of(hardTarget, NodeType.OPERATION))
                .addNode(DefaultExecutionNode.of(softSource, NodeType.OPERATION))
                .addNode(DefaultExecutionNode.of(softTarget, NodeType.OPERATION))
                .addNode(DefaultExecutionNode.of(optionalSource, NodeType.OPERATION))
                .addNode(DefaultExecutionNode.of(optionalTarget, NodeType.OPERATION))
                .addNode(DefaultExecutionNode.of(exclusiveSource, NodeType.OPERATION))
                .addNode(DefaultExecutionNode.of(exclusiveTarget, NodeType.OPERATION))
                .addNode(DefaultExecutionNode.of(independent, NodeType.OPERATION))
                .addEdge(DefaultExecutionEdge.dependsOn(hardSource, hardTarget, DependencySemantics.HARD))
                .addEdge(DefaultExecutionEdge.dependsOn(softSource, softTarget, DependencySemantics.SOFT))
                .addEdge(DefaultExecutionEdge.dependsOn(optionalSource, optionalTarget, DependencySemantics.OPTIONAL))
                .addEdge(DefaultExecutionEdge.dependsOn(exclusiveSource, exclusiveTarget, DependencySemantics.EXCLUSIVE))
                .build();

        ReadySet ready = new DefaultGraphScheduler().computeReadySet(graph, Map.of(
                hardSource, NodeState.FAILED,
                softSource, NodeState.SKIPPED,
                optionalSource, NodeState.FAILED,
                exclusiveSource, NodeState.SKIPPED
        ));

        assertEquals(Set.of(softTarget, optionalTarget, independent),
                ready.readyNodes().stream().map(ExecutionNode::id).collect(java.util.stream.Collectors.toSet()));
        assertEquals(Set.of(hardTarget, exclusiveTarget), ready.blockedNodeIds());
    }

    @Test
    void testConditionEvaluationAndLoopPolicy() {
        ConditionExpression expr = ConditionExpression.equals("status", "SUCCESS");
        assertTrue(expr.evaluate(Map.of("status", "SUCCESS")));
        assertFalse(expr.evaluate(Map.of("status", "FAILURE")));
        assertFalse(expr.evaluate(Map.of()));

        ConditionNode condNode = new ConditionNode(
                NodeId.of("cond-1"),
                expr,
                BranchSet.binary(NodeId.of("success-branch"), NodeId.of("fail-branch")),
                null
        );
        assertEquals(Optional.of(NodeId.of("success-branch")), condNode.branches().select("true"));
        assertEquals(Optional.of(NodeId.of("fail-branch")), condNode.branches().select("false"));

        LoopPolicy loop = LoopPolicy.maxIterations(5);
        assertEquals(5, loop.maxIterations());
        assertEquals(LoopBackoff.none(), loop.backoff());
    }
}
