# Agent workflow backend boundary

Date: 2026-12-26
Status: Additive migration step
Scope: agent workflow application facade

## Finding

The repository already defines the backend-neutral `WorkflowBackend` SPI and a Gamelan adapter. However, the legacy `AgentGamelanService` still injects and calls `GamelanClient` directly for most run operations. This leaves application orchestration coupled to Gamelan even though the backend abstraction exists.

## Decision

Introduce `AgentWorkflowService` as the backend-neutral application-facing facade. It depends only on `WorkflowBackend` and Andalus `WorkflowTypes`. New agent-facing workflow operations should use this service, not a vendor SDK client.

The facade supports create, create-and-start, start, suspend, resume, cancel, signal, status, history, tenant-scoped listing, and active-run counting. Create-and-start is deliberately sequential: the backend's created run identifier is used for the subsequent start call.

## Compatibility

- Keep `AgentGamelanService` and its existing public methods unchanged during this migration.
- Do not remove Gamelan SDK dependencies while the legacy service and public SDK-typed methods still require them.
- Do not silently convert or discard Gamelan-specific fields in legacy response types.
- Migrate consumers to `AgentWorkflowService` incrementally; only consider removing the legacy service and direct SDK dependency after repository-wide usage and compatibility review.

## Tenant and input handling

Every create and list operation requires an explicit non-blank tenant identifier. Listing validates page and size before delegating. Tenant authorization and enforcement remain responsibilities of the configured backend/transport; this facade does not fetch unscoped data and filter it locally.

Create inputs are copied into an immutable map before crossing the SPI boundary. Null input maps become empty maps.

## Ownership

Andalus owns the application-facing workflow contract and in-process graph execution. Gamelan remains an optional durable/distributed workflow backend. This facade does not introduce a second workflow engine, persistence layer, scheduler, or Gamelan-specific behavior.

## Graph telemetry migration

`WorkflowGraphService` now accepts the Andalus-owned `WorkflowTypes.RunResponse` contract as an additive overload. Its existing Gamelan SDK overload remains available and retains Gamelan-specific node-count fields for compatibility. Both overloads share the same graph-recording implementation.

The graph service no longer injects `AgentGamelanService`; that dependency was unused. This removes an unnecessary runtime service dependency without deleting the legacy Gamelan response overload or changing existing callers.

This is a targeted consumer migration, not a claim that all Gamelan SDK usage has been removed from `andalus-workflow-runtime`. The legacy agent bridge and graph compatibility overload still require a deliberate later migration before the SDK dependency can be isolated.


## Legacy agent bridge migration boundary

`AgentGamelanService` remains a compatibility bridge for callers that depend on Gamelan SDK return types (`RunResponse` and `ExecutionHistory`) and its agent-memory enrichment behavior. Those methods are intentionally retained while callers and external source/binary compatibility are not fully inventoried.

The bridge's tenant-scoped active-run count now delegates through `AgentWorkflowService` rather than invoking `WorkflowBackend` directly. The tenant is still obtained from the configured Gamelan client because that is the existing transport configuration source; the operation itself crosses the Andalus-owned application facade.

New agent/application code should depend on `AgentWorkflowService` and `WorkflowTypes`. Gamelan-specific SDK methods remain only for compatibility until each operation has an equivalent backend-neutral contract and a reviewed migration plan. Do not remove the Gamelan SDK dependency from `andalus-workflow-runtime` yet: `AgentGamelanService` still has direct SDK-backed compatibility methods, history access and memory enrichment that require separate migration decisions.
## Run attribution metadata

The Gamelan adapter preserves SDK run labels in the Andalus `WorkflowRun.metadata` map when converting both newly created and listed runs. This is required because list queries no longer have access to the original create request, while labels such as `agentId` are the persisted attribution source used by legacy workflow metrics.

The adapter merges request metadata first and then overlays non-null backend labels. The returned metadata map is immutable. The backend-neutral listing contract does not expose a total count or a capability describing complete pagination, so agent metrics intentionally remain a bounded first-page sample of at most 100 runs and must not be presented as complete historical aggregates. The legacy metrics method has since moved to the backend-neutral facade while preserving that existing window, as documented below.


## Legacy agent metrics migration

`AgentGamelanService.getMetrics` now obtains its first page of at most 100 tenant-scoped runs through `AgentWorkflowService.list`, then filters by the `agentId` value in `WorkflowRun.metadata`. This is possible because the Gamelan adapter preserves persisted run labels in backend-neutral metadata.

The migration intentionally preserves the existing bounded metric window and calculation semantics; it does not claim that the values represent all historical runs. It also keeps the legacy `WorkflowMetrics` response type and method signature unchanged. The service still reads the configured Gamelan tenant scope because the compatibility bridge continues to expose Gamelan-specific operations elsewhere.

This removes one direct SDK query from the legacy service, but does not yet make `andalus-workflow-runtime` independent of the Gamelan SDK. Remaining SDK-typed lifecycle, history, memory-enrichment, and compatibility methods require separate review before dependency removal.


## Separate execution inputs from run metadata

The backend-neutral `CreateRunRequest` now has distinct `inputs` and `metadata` fields. Inputs are data supplied to workflow execution; metadata is descriptive run context such as agent attribution. The application facade exposes overloads that accept both maps and defensively copies them into immutable request state.

The previous four-argument `CreateRunRequest` constructor remains as a deprecated source-compatibility path. Its final map is treated as legacy execution inputs, matching the former Gamelan adapter behavior. New code should use the five-argument constructor or the explicit builder methods. The builder retains its former `.metadata(...)` method as a deprecated alias for execution inputs; use `.inputs(...)` and `.runMetadata(...)` to populate the separated fields.

The Gamelan SDK represents run metadata as string-valued labels. The adapter maps string metadata values to labels, retains the reserved tenant label, and rejects null/non-string values or attempts to override `tenantId` rather than silently stringify or discard metadata. This is an explicit backend limitation; other workflow backends may support richer metadata values.

The Gamelan adapter now sends only `inputs` to the SDK input payload and maps `metadata` separately to labels. This prevents workflow prompts, parameters, and other execution data from being implicitly exposed as run attribution metadata.

## Backend-neutral agent workflow operations

The legacy `AgentGamelanService` now exposes additive Andalus-contract methods for creating, starting, suspending, resuming, cancelling, signalling, inspecting status, and retrieving history for workflow runs. New integrations should use these methods (or depend directly on `AgentWorkflowService`) and consume `WorkflowTypes` values rather than Gamelan SDK response types.

The original SDK-typed methods remain unchanged for source/binary compatibility. They still use the Gamelan SDK directly and are not wrappers around the new methods: converting backend-neutral values back into SDK response/history objects would require fabricating Gamelan-specific fields and could silently lose information.

The new create methods preserve the existing agent context enrichment contract. Execution context remains in workflow inputs; `agentId` and creation/initiated timestamps are separately persisted as run metadata. The create-and-start path retains best-effort memory-context enrichment and best-effort interaction recording. At this stage, tenant scope is supplied by the then-current configured workflow client; the follow-up tenant-context change replaces this for new application-facing operations.

This step makes the backend-neutral path usable for new callers; it does not remove the legacy bridge or Gamelan SDK dependency. A later dependency-isolation step still requires a repository-wide caller inventory and a migration/compatibility decision for existing SDK-typed APIs.

## Tenant context ownership

Backend-neutral agent workflow operations no longer read tenant scope from `GamelanClient.config()`. They resolve it through the Andalus-owned `WorkflowTenantContext` contract. The default Quarkus implementation reads the trusted `tenantId` attribute from the authenticated `SecurityIdentity` and fails closed for anonymous identities, missing identity context, or absent/blank tenant attributes.

Applications using a different authentication or tenancy mechanism can provide their own CDI `WorkflowTenantContext` bean; the default implementation is a Quarkus `@DefaultBean`. Authentication integrations must populate the `tenantId` identity attribute from a verified credential/claim. The workflow API must not accept tenant IDs from untrusted workflow inputs or request payload fields.

This migration applies to the backend-neutral create/create-and-start operations, active-run count, and bounded agent metrics. Legacy Gamelan SDK-typed methods remain untouched and may continue to rely on Gamelan client configuration as part of their compatibility contract. This step therefore removes the Gamelan tenant-config dependency from the new application-facing workflow path, but does not yet remove the SDK dependency from the compatibility bridge.


## Agent workflow facade ownership

Agent-specific operations now live in `AgentWorkflowFacade`, which composes the backend-neutral `AgentWorkflowService` with `AgentMemoryService` and `WorkflowTenantContext`. It owns agent attribution metadata, input enrichment, best-effort memory context/interaction recording, tenant resolution, and the bounded metrics projection. It has no Gamelan SDK dependency.

`AgentGamelanService` remains as the compatibility boundary for existing integrations. Its additive Andalus-contract methods delegate to `AgentWorkflowFacade`; its original Gamelan SDK-typed methods remain intact because their response and history types are not interchangeable with `WorkflowTypes` without lossy or fabricated conversions. In particular, the SDK's `ExecutionHistory` contract remains available through the legacy method, while new integrations use the backend-neutral `RunHistory` contract.

The metrics projection is represented by `AgentWorkflowMetrics` in the workflow integration package. The legacy bridge adapts this value to its existing public `WorkflowMetrics` return type, preserving compatibility while keeping the agent facade independent of the Gamelan package.

The existing metric calculation remains a bounded first-page sample of at most 100 tenant-scoped runs. It is not a complete lifetime aggregate: the current workflow list contract does not guarantee a total count or complete pagination. Do not present this value as an authoritative all-time metric.

This extraction is additive at the public API boundary. Existing SDK method signatures and behavior are retained; backend-neutral behavior is moved behind the Andalus-owned facade to prevent the legacy Gamelan bridge from becoming the owner of new workflow features.


### Tenant-bound workflow backend operations

The initial audit identified that run-ID lifecycle/status/history methods accepted only a `WorkflowRunId`, which did not bind access to the authenticated tenant. The SPI now has additive tenant-bound overloads for start, suspend, resume, cancel, signal, status and history. New application-facing operations in `AgentWorkflowFacade` resolve the trusted tenant and pass it through `AgentWorkflowService` to the backend.

The existing run-ID-only methods remain for compatibility. They are not the path for new tenant-scoped application operations and must not be used as an implicit fallback.

The tenant-bound SPI defaults fail closed with `UnsupportedOperationException`; they never delegate to legacy unscoped methods. A backend must explicitly implement the tenant-bound operation and verify the tenant against its authoritative isolation boundary before reading or mutating a run.

The Gamelan adapter validates that the supplied tenant matches its configured client tenant before each tenant-bound run operation. It also validates the tenant on run creation, so a request cannot create a run labeled for a tenant different from the SDK client's configured tenant. This client-side equality check is necessary, but it is not by itself proof that a remote server authorizes the same tenant. Transport behavior was checked against the Gamelan SDK and server code on the inspected `main` revision:

- **LOCAL:** `LocalWorkflowRunClient` passes the configured `TenantId` into each `WorkflowRunManager` operation. This is the strongest directly verified path in the inspected source.
- **REST:** `RestWorkflowRunClient` sends `X-Tenant-ID`, but the server's `TenantHeaderFilter` deliberately does not trust that header. `JwtTenantFilter` derives tenant context from the verified JWT `tenant_id` claim. A remote deployment therefore needs a credential whose authenticated tenant is the same as the Andalus tenant; the configured header alone does not establish that.
- **gRPC:** `GrpcWorkflowRunClient` sends `x-tenant-id` metadata, but `GrpcTenantInterceptor` deliberately does not trust it. It only applies a default tenant when multi-tenancy is disabled. In multi-tenant mode, a verified authentication/gateway bridge must populate Gamelan's `RequestContext` before workflow operations proceed.

Consequently, remote tenant isolation is **deployment-dependent and not proven by the Andalus adapter's config comparison alone**. The remote credential/authentication bridge must bind the authenticated Gamelan tenant to the same tenant resolved by Andalus `WorkflowTenantContext`. Do not treat caller-controlled tenant headers or gRPC metadata as authorization. Until this binding is integration-tested end to end, do not claim verified multi-tenant remote isolation.

This is a safe single-configured-tenant adapter contract, not a claim that one Gamelan client instance can dynamically serve multiple authenticated tenants. A deployment serving multiple tenants must resolve a correctly tenant-bound backend/client per request or use an adapter with authoritative per-operation tenant scoping. Do not weaken the fail-closed defaults to make an unsupported adapter appear compatible.


## Legacy run-ID API hardening

The compatibility bridge retains its public Gamelan SDK-typed method signatures, including methods that accept only a run ID. Those methods now require a trusted `WorkflowTenantContext` and verify that its tenant matches the configured Gamelan client tenant before making any SDK call. They fail closed when the context is missing, blank, or mismatched. This preserves source compatibility while preventing the legacy bridge from bypassing the authenticated tenant boundary.

The backend-neutral `AgentWorkflowService` likewise retains its older run-ID-only overloads for source compatibility, but marks them deprecated and returns a failed `Uni` without calling the backend. Application code must use the tenant-bearing overloads. The tenant-free methods on `WorkflowBackend` remain only as low-level compatibility hooks for existing adapters and must not be exposed by new application-facing services.

The A2A workflow bridge is a separate callback-based integration and does not invoke the Gamelan SDK. Its lifecycle callbacks remain the responsibility of the application that supplies the workflow implementation; tenant authorization must be enforced by that supplied implementation.


## Workflow backend adapter compliance audit

Audit date: 2026-12-30
Scope: source tree on `feat/workflow-tenant-bound-operations`; Gamelan SDK/server source on the inspected `main` revision.

| Adapter / provider | SPI implemented | Tenant enforcement evidence | Assessment |
|---|---|---|---|
| `GamelanBackendAdapter` / `GamelanBackendProvider` | `WorkflowBackend` | Checks request tenant against `GamelanClientConfig.tenantId()`; transport-specific enforcement differs by LOCAL, REST and gRPC as described above | Partial: LOCAL scope is explicit; remote scope requires an authenticated identity bridge and end-to-end verification |
| `AqliBackendAdapter` / `AqliBackendProvider` | `InferenceBackend` only | Provider returns no `WorkflowBackend` | Not a workflow adapter; no workflow tenant claim |
| Other workflow backends | None found in the inspected Andalus Java source tree | No additional concrete `WorkflowBackend` implementation was identified | No additional adapter compliance claim |

The audit is a source-tree inventory, not a guarantee about downstream or application-provided SPI implementations. New adapters must be reviewed independently.

### Required adapter acceptance gates

1. Every tenant-bound lifecycle, status and history method must enforce tenant ownership at the authoritative storage or transport boundary; matching a local configuration string alone is insufficient.
2. An adapter that cannot enforce tenant scope must retain the SPI's fail-closed default and must not delegate to run-ID-only methods.
3. Remote adapters must prove that the authenticated credential's tenant is bound to the Andalus `WorkflowTenantContext` tenant. Routing headers and metadata supplied by the caller are not authentication.
4. Tests must cover same-tenant access, cross-tenant denial, missing authenticated tenant, and proof that rejected requests do not invoke unscoped backend methods.
5. Keep LOCAL, REST and gRPC transport claims separate. A passing LOCAL test is not evidence that remote tenant isolation works.
6. Re-run this inventory when adding an adapter or changing the Gamelan SDK/server tenant filters. Record the exact source revision and integration-test evidence.

### Remaining release/security gap

The Andalus Gamelan adapter currently verifies only that the requested tenant equals the configured SDK tenant. The inspected remote SDK transports send that tenant as a header/metadata value, while the inspected server interceptors intentionally refuse to trust those values. Production multi-tenant remote deployments therefore still need a verified authentication bridge and an end-to-end cross-tenant integration test. This is an explicit open gate, not a completed security guarantee.
