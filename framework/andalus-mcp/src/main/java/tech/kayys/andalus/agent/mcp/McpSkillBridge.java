package tech.kayys.andalus.agent.mcp;

import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import tech.kayys.andalus.agent.spi.AgentSkill;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@ApplicationScoped
public class McpSkillBridge {

    private final McpToolClient client;
    private final McpSkillRegistrar skillRegistrar;
    private final Map<String, List<McpToolDescriptor>> toolsByServer = new LinkedHashMap<>();

    @Inject
    public McpSkillBridge(McpToolClient client, Instance<McpSkillRegistrar> registrarInstance) {
        this(client, resolveRegistrar(registrarInstance));
    }

    public McpSkillBridge(McpToolClient client, McpSkillRegistrar skillRegistrar) {
        this.client = Objects.requireNonNull(client, "client");
        this.skillRegistrar = Objects.requireNonNull(skillRegistrar, "skillRegistrar");
    }

    public Uni<List<McpToolDescriptor>> connect(McpServerConfig server) {
        if (!server.enabled()) {
            unregisterServerSkills(server.id());
            toolsByServer.remove(server.id());
            return Uni.createFrom().item(List.of());
        }
        return client.listTools(server)
                .map(tools -> {
                    List<McpToolDescriptor> normalized = tools.stream()
                            .map(tool -> withServerContext(server, tool))
                            .toList();
                    unregisterServerSkills(server.id());
                    normalized.forEach(tool -> skillRegistrar.register(new McpSkillAdapter(tool, client)));
                    toolsByServer.put(server.id(), normalized);
                    return normalized;
                });
    }

    public Uni<Void> disconnect(String serverId) {
        unregisterServerSkills(serverId);
        toolsByServer.remove(serverId);
        return client.disconnect(serverId);
    }

    public List<McpToolDescriptor> activeTools() {
        return toolsByServer.values().stream()
                .flatMap(List::stream)
                .toList();
    }

    private McpToolDescriptor withServerContext(McpServerConfig server, McpToolDescriptor tool) {
        return new McpToolDescriptor(
                server.id(),
                tool.name(),
                tool.description(),
                tool.inputSchema(),
                McpTransportContext.merge(server, tool.metadata()));
    }

    private void unregisterServerSkills(String serverId) {
        List<McpToolDescriptor> previous = toolsByServer.getOrDefault(serverId, List.of());
        previous.forEach(tool -> skillRegistrar.unregister(tool.id()));
    }

    private static McpSkillRegistrar resolveRegistrar(Instance<McpSkillRegistrar> instance) {
        if (instance == null || instance.isUnsatisfied()) {
            return McpSkillRegistrar.noop();
        }
        if (instance.isAmbiguous()) {
            throw new IllegalStateException("Multiple MCP skill registrars are available; select one explicitly");
        }
        return instance.get();
    }
}
