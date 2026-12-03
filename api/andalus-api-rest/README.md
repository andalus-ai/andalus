# Andalus REST API

This module provides REST transport endpoints and runtime adapters.

## Agent client contract migration

The canonical runtime-neutral `AgentClient` contract is now owned by the Andalus Framework
runtime SPI at `tech.kayys.andalus.agent.client.AgentClient`.

The former REST-local type,
`tech.kayys.andalus.agent.core.core.AgentClient`, remains as a deprecated
compatibility alias extending the Framework contract. Existing runtime implementations
can continue implementing the local alias during migration. New integrations should
depend on `andalus-runtime-spi` rather than this REST API artifact.

Implementations must preserve `AgentCallerContext` from the trusted authentication
boundary and must override explicit-agent execution when they support it. The Framework
default deliberately fails closed instead of silently ignoring a requested agent ID.
