# Andalus REST API

This module provides REST transport endpoints and runtime adapters.

## Model catalog API

`GET /api/v1/models` exposes the current immutable Framework model catalog
through the Runtime-owned `ModelCatalogManager`.

The endpoint:

- is disabled by default and requires explicit `andalus.model-catalog.visibility=deployment` configuration;
- requires an authenticated principal and a trusted `tenantId` security attribute;
- supports deterministic `providerId` and `capability` filters;
- supports bounded offset pagination (`limit` 1–200);
- returns exact composite `providerId` + `modelId` identity, declared capabilities,
  optional limits/features, catalog generation and capture time;
- reports discovery state as `NOT_CONFIGURED`, `NOT_REFRESHED`, `AVAILABLE`,
  `EMPTY`, `DEGRADED`, or `UNAVAILABLE`, with aggregate source counts and
  last-attempt time (never raw exception messages or source identifiers);
- preserves unknown metadata as absent rather than inventing defaults;
- omits provenance references, provider credentials, endpoint configuration,
  provider health and runtime readiness.

**Visibility boundary:** the current Framework descriptor/source contract is
deployment-scoped, not tenant-scoped. Authentication establishes the caller's
tenant context, but this endpoint currently returns the deployment-wide
metadata catalog to every authenticated tenant. Do not register tenant-private
provider metadata in this shared catalog. Per-tenant provider visibility must
be added as an explicit authorization/filtering contract before supporting
tenant-private model registrations.

The endpoint is metadata discovery only. It does not refresh sources, probe
providers, load models, validate invocation readiness, or select/reroute a
model. Hosts continue to trigger catalog refresh through the existing
`ModelCatalogManager` lifecycle after source dependencies are ready.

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
