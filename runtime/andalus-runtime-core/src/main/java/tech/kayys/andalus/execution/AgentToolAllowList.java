package tech.kayys.andalus.execution;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import tech.kayys.andalus.core.AgentDefinition;
import tech.kayys.andalus.extension.Reference;
import tech.kayys.andalus.tool.Tool;

/**
 * The tools an agent definition names for itself. {@link AgentDefinition#tools()} is a list of references by name; when it names at least one tool,
 * the agent is offered those tools and no others, and a call to any other tool is refused. The deployment's tool beans are global, so without this
 * every agent sees every tool.
 *
 * <p>Backward compatible by design: an agent whose list is empty, or whose references carry no name, keeps the whole tool set as before. A name that
 * matches no deployed tool offers nothing for that name (the agent is not given a different tool). The tool name is the descriptor's
 * {@code name()}.
 */
final class AgentToolAllowList {

    private AgentToolAllowList() {
    }

    /** The tool names the definition lists, or {@code null} when it lists none (no restriction). */
    static Set<String> of(AgentDefinition agent) {
        if (agent == null || agent.tools() == null) {
            return null;
        }
        Set<String> names = new HashSet<>();
        for (Reference ref : agent.tools()) {
            if (ref != null && ref.name() != null && !ref.name().isBlank()) {
                names.add(ref.name());
            }
        }
        return names.isEmpty() ? null : Set.copyOf(names);
    }

    /** The tools the agent may be offered: all of them when {@code allowed} is null. */
    static List<Tool> filter(List<Tool> tools, Set<String> allowed) {
        if (allowed == null) {
            return tools;
        }
        return tools.stream().filter(t -> t.descriptor() != null && allowed.contains(t.descriptor().name())).toList();
    }

    static boolean permits(Set<String> allowed, String toolName) {
        return allowed == null || (toolName != null && allowed.contains(toolName));
    }
}
