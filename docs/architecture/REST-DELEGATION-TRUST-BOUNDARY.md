# REST security and execution tenant-isolation boundary

**Status:** delegation identity hardening is implemented; checkpoint and execution-state contracts have tenant-scoped in-memory implementations; durable multi-tenant recovery remains blocked.
**Scope:** `api/andalus-api-rest` security, checkpoint and execution lifecycle endpoints.

## Delegation trust boundary

The REST delegation endpoint previously constructed a parent security snapshot from caller-controlled `X-Tenant-Id` and `X-Caller-Id` headers. It substituted `system` when the caller header was absent and defaulted missing capabilities/actions to wildcard grants. The CDI producer supplied a delegation policy that allowed every request. The core delegation service uses unrestricted parent constraints for a root delegation, so the policy is the critical authorization gate.

The current implementation:

1. Requires a non-anonymous Quarkus `SecurityIdentity` on delegation creation (`@Authenticated`).
2. Derives principal name and `tenantId` only from that identity. Missing identity, principal name, or tenant claim is denied.
3. Retains the legacy tenant/caller headers for wire compatibility but ignores them as authority sources.
4. Requires the explicit role `andalus.security.delegate`.
5. Requires each requested capability and action to appear in the authenticated `permissions` claim.
6. Rejects wildcard permissions and wildcard delegation requests.
7. Enforces a maximum lifetime of one hour.
8. Returns a generic denial response rather than forwarding policy/exception details.

The permissions claim must be a collection of concrete strings. The role and permissions must be populated by the deployment's trusted authentication/identity mapping layer; clients must not be allowed to set these attributes directly.

## Checkpoint and execution REST endpoints

Both resources require `@Authenticated`, derive the tenant from the authenticated `SecurityIdentity`'s `tenantId` attribute, and pass that tenant to their storage/service boundary. They do not authorize from request headers or execution/checkpoint payload metadata.

- `CheckpointResource` calls tenant-scoped `CheckpointStore.save/get/getLatest/list` for save, read, verify, history and latest operations.
- `ExecutionResource` calls tenant-scoped `ExecutionStateMachine.state/transition/history` and `ExecutionRecoveryCoordinator.assess/plan/execute` operations.
- The tenant-scoped methods on the Framework ports default to `UnsupportedOperationException`. This preserves source compatibility while failing closed when an adapter has not implemented tenant isolation.
- `InMemoryExecutionCheckpointStore` and `DefaultExecutionStateMachine` provide tenant-keyed in-memory implementations. Their composite keys include both tenant ID and resource ID; same execution/checkpoint IDs in different tenants are separate records.
- These in-memory adapters are process-local development/test implementations. They are not durable and do not establish production multi-tenant persistence readiness.

## Recovery remains unavailable for tenant-scoped REST use

The current `ExecutionRecoveryCoordinator` tenant-scoped methods still fail closed. The legacy `RecoveryManager` and `DefaultRecoveryManager` use execution-ID-only checkpoint, attempt, lease and durable-state operations. `RecoveryPlan` also has no tenant coordinate. Do not bridge the tenant-scoped REST methods to those legacy operations: doing so would reintroduce cross-tenant access during assessment, planning, lease acquisition, checkpoint selection or recovery execution.

The REST resource maps an unsupported tenant-scoped operation to a service-unavailable response. The resource unit tests assert that the default legacy recovery coordinator cannot serve tenant-scoped operations. A production recovery implementation requires an end-to-end tenant-aware contract across checkpoint storage, attempt storage, durable execution state, leases/fencing, recovery plans and the coordinator.

### Tenant-bound recovery plan contract

Tenant-scoped recovery assessment and planning now preserve the authenticated tenant in both immutable RecoveryAssessment and RecoveryPlan values. Their legacy constructors remain source-compatible and create explicitly unscoped values. Tenant-scoped planning rejects an unscoped assessment or an assessment whose tenant differs from the authenticated caller, including when checkpoint IDs and sequence numbers collide across tenants. Tenant-scoped execution rejects an unscoped plan or a plan whose tenant differs from the authenticated caller before invoking the recovery manager.

The Framework RecoveryManager exposes a tenant-scoped recovery method whose default is fail-closed. The current DefaultRecoveryManager does not yet implement it. This is deliberate: attempt storage, durable execution state and lease/fencing operations still use execution-ID-only contracts. Carrying tenant identity in a plan prevents plan replay across tenants, but does not by itself make those underlying stores tenant-safe.

## Deployment requirements and limitations

- `quarkus-security` and `@Authenticated` do not themselves authenticate requests. A deployment must configure a trusted authentication mechanism (for example, OIDC/JWT or a gateway identity integration) and map verified tenant, role and permission claims into `SecurityIdentity`.
- The exact claim mapping is deployment-specific and must be tested against the production identity provider. Do not trust raw forwarded headers unless the gateway strips client-supplied values and injects authenticated claims through a verified trust channel.
- The REST module is included through the opt-in `legacy-aqli-sdk` Maven profile, not the default Framework + Runtime reactor. CI must explicitly build and verify `api/andalus-api-rest` with that profile.
- Do not expose the legacy recovery endpoints as available multi-tenant functionality until the complete recovery chain enforces tenant ownership.
- Do not describe in-memory tenant partitioning as durable isolation. A production adapter must include tenant ID in every storage key, uniqueness constraint, query predicate, history/latest index, lock/fencing scope and ownership check.

## Required acceptance tests

- Anonymous requests are rejected by the Quarkus security layer.
- Authenticated requests without a verified tenant are denied before store access.
- Caller/tenant headers cannot override authenticated identity.
- Missing delegation role, malformed/missing permissions, wildcard grants and insufficient permissions are denied.
- Requested delegation capabilities/actions are subsets of the caller's explicit permission claims.
- Same checkpoint ID and execution ID can exist in two tenants without cross-tenant reads, verification, history leakage or mutation.
- Same execution ID can have independent state and transition history in two tenants; repeated invalid transitions are not reported as successful.
- Unsupported tenant-scoped recovery remains fail-closed and maps to service unavailable at the HTTP boundary.
- The REST module compiles and tests under the intended Maven profile, with Quarkus integration tests proving authentication and exception mapping.
- Durable checkpoint and recovery adapters have cross-tenant integration tests before production multi-tenant enablement.

## Release posture

The delegation endpoint's code-level identity checks do not prove a deployment's authentication provider or claim mapping. The checkpoint and lifecycle endpoints have tenant-scoped contracts and in-memory isolation, but durable production adapters are not established here. Recovery remains deliberately unavailable through tenant-scoped REST calls until its full persistence and lease/fencing chain is tenant-aware. These are release blockers for production multi-tenant REST exposure.
