# Andalus MCP — Wayang compatibility bridge

The `andalus-mcp` module integrates Model Context Protocol servers with Andalus.
It supports HTTP and STDIO transports, server configuration loading, JSON-RPC
tool calls, tool descriptors, and an optional skill bridge.

## Skill integration boundary

Discovered MCP tools are adapted to the Framework-owned
`tech.kayys.andalus.agent.spi.AgentSkill` contract. The module depends only on
the narrow `McpSkillRegistrar` port for publishing those adapters into an
application's canonical skill registry.

The runtime may provide a registrar that delegates to its chosen registry.
Without one, MCP discovery and direct tool access still work, but MCP tools are
not automatically published as agent skills. This keeps the Framework module
independent of external agent-framework registry APIs.

## Transports and configuration

Configure one or more MCP servers, select HTTP or STDIO transport, and expose
the resulting tools through the MCP client or skill adapter. Configuration is
loaded from built-in resources, user configuration, registered path providers,
and optional workspace overrides.
