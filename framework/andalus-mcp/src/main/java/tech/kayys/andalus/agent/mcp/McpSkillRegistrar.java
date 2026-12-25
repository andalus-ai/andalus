package tech.kayys.andalus.agent.mcp;

import tech.kayys.andalus.agent.spi.AgentSkill;

/**
 * Narrow integration port used by the MCP module to publish discovered tools
 * as Andalus agent skills without depending on a particular registry
 * implementation or another agent framework.
 *
 * <p>Runtime composition may provide a registrar that delegates to its
 * canonical skill registry. If no registrar is installed, MCP discovery and
 * direct tool access remain available, but discovered tools are not published
 * into the agent skill registry.</p>
 */
public interface McpSkillRegistrar {

    /** Registers or replaces a skill with the same stable ID. */
    void register(AgentSkill skill);

    /** Removes a previously registered skill; absent IDs should be ignored. */
    void unregister(String skillId);

    /** No-op registrar for deployments that do not expose MCP tools as agent skills. */
    static McpSkillRegistrar noop() {
        return new McpSkillRegistrar() {
            @Override
            public void register(AgentSkill skill) {
                // Skill publication is intentionally disabled.
            }

            @Override
            public void unregister(String skillId) {
                // Skill publication is intentionally disabled.
            }
        };
    }
}
