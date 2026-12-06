# Andalus REST API

This module provides REST transport endpoints and runtime adapters.

## Agent client contract migration

The canonical runtime-neutral `AgentClient` contract is owned by the Andalus Framework
runtime SPI at `tech.kayys.andalus.agent.client.AgentClient`. It uses the canonical
Framework `tech.kayys.andalus.agent.AgentRequest` and `AgentResponse` types, a trusted
`AgentCallerContext`, explicit agent selection, and `CompletionStage`.

The former REST-local type,
`tech.kayys.andalus.agent.core.core.AgentClient`, remains deprecated for source
compatibility. `FrameworkAgentClientAdapter` implements the Framework contract and
translates canonical requests to the legacy REST runtime client. New integrations
should depend on `andalus-runtime-spi`, not this REST API artifact.

The runtime adapter preserves the verified caller context and explicit agent ID.
The legacy `RuntimeAgentClient` remains responsible for tenant-aware definition
resolution, invocation authorization, execution budgeting, and cancellation of
its underlying execution.
