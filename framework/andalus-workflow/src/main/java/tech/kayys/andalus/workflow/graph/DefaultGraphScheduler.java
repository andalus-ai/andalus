package tech.kayys.andalus.workflow.graph;

import java.util.*;

/**
 * Standard implementation of {@link GraphScheduler}.
 *
 * <p>Readiness is computed from one adjacency pass over the graph edges. This keeps
 * scheduling linear in the graph size instead of repeatedly asking the graph for
 * each node's incoming edges.</p>
 */
public class DefaultGraphScheduler implements GraphScheduler {

    @Override
    public ReadySet computeReadySet(ExecutionGraph graph, Map<NodeId, NodeState> nodeStates) {
        Objects.requireNonNull(graph, "ExecutionGraph cannot be null");
        Set<ExecutionNode> nodes = graph.nodes();
        if (nodes.isEmpty()) {
            return ReadySet.empty();
        }

        Map<NodeId, NodeState> states = nodeStates != null ? nodeStates : Map.of();
        Map<NodeId, List<ExecutionEdge>> incomingByNode = new HashMap<>(nodes.size());
        for (ExecutionEdge edge : graph.edges()) {
            incomingByNode.computeIfAbsent(edge.to(), ignored -> new ArrayList<>()).add(edge);
        }

        Set<ExecutionNode> ready = new LinkedHashSet<>();
        Set<NodeId> blocked = new LinkedHashSet<>();

        for (ExecutionNode node : nodes) {
            NodeState currentState = states.getOrDefault(node.id(), NodeState.PENDING);
            if (currentState != NodeState.PENDING) {
                continue;
            }

            boolean dependenciesSatisfied = true;
            for (ExecutionEdge edge : incomingByNode.getOrDefault(node.id(), List.of())) {
                NodeState fromState = states.getOrDefault(edge.from(), NodeState.PENDING);
                boolean satisfied = switch (edge.semantics()) {
                    case HARD -> fromState == NodeState.COMPLETED;
                    case SOFT -> fromState == NodeState.COMPLETED || fromState == NodeState.SKIPPED;
                    case OPTIONAL -> fromState.isTerminal();
                    case EXCLUSIVE -> fromState == NodeState.COMPLETED;
                };

                if (!satisfied) {
                    dependenciesSatisfied = false;
                    break;
                }
            }

            if (dependenciesSatisfied) {
                ready.add(node);
            } else {
                blocked.add(node.id());
            }
        }

        return ReadySet.of(ready, blocked);
    }

    @Override
    public boolean isGraphFinished(ExecutionGraph graph, Map<NodeId, NodeState> nodeStates) {
        if (graph == null || graph.nodes().isEmpty()) return true;
        Map<NodeId, NodeState> states = nodeStates != null ? nodeStates : Map.of();
        return graph.nodes().stream().allMatch(n -> states.getOrDefault(n.id(), NodeState.PENDING).isTerminal());
    }

    @Override
    public GraphState deriveGraphState(ExecutionGraph graph, Map<NodeId, NodeState> nodeStates) {
        if (graph == null || graph.nodes().isEmpty()) return GraphState.COMPLETED;
        Map<NodeId, NodeState> states = nodeStates != null ? nodeStates : Map.of();

        boolean hasFailed = false;
        boolean hasRunning = false;
        boolean allTerminal = true;

        for (ExecutionNode node : graph.nodes()) {
            NodeState s = states.getOrDefault(node.id(), NodeState.PENDING);
            if (s == NodeState.FAILED) {
                hasFailed = true;
            }
            if (s == NodeState.RUNNING || s == NodeState.ADMITTED) {
                hasRunning = true;
            }
            if (!s.isTerminal()) {
                allTerminal = false;
            }
        }

        if (hasFailed) return GraphState.FAILED;
        if (allTerminal) return GraphState.COMPLETED;
        if (hasRunning) return GraphState.RUNNING;
        return GraphState.READY;
    }
}
