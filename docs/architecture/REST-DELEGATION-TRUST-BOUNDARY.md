# REST delegation trust boundary

**Status:** initial hardening implemented; deployment authentication and legacy REST module verification remain open.  
**Baseline:** `andalus-ai/andalus` main at `b5c15a63e0f64acababf5faaded0108e79f68204`.  
**Scope:** `api/andalus-api-rest` security delegation endpoint.

## Findings

The REST delegation endpoint previously constructed a parent security snapshot from caller-controlled `X-Tenant-Id` and `X-Caller-Id` headers. It substituted `system` when the caller header was absent and defaulted missing capabilities/actions to wildcard grants. The CDI producer supplied a delegation policy that allowed every request. The core delegation service uses unrestricted parent constraints for a root delegation, so the policy is the critical authorization gate.

This combination did not establish an authenticated caller, a trusted tenant, or that requested delegated permissions belonged to the caller.

## Implemented hardening

The current implementation on the review branch:

1. Requires a non-anonymous Quarkus `SecurityIdentity` on delegation creation (`@Authenticated`).
2. Derives principal name and `tenantId` only from that identity. Missing identity, principal name, or tenant claim is denied.
3. Retains the legacy tenant/caller headers for wire compatibility but ignores them as authority sources.
4. Requires the explicit role `andalus.security.delegate`.
5. Requires each requested capability and action to appear in the authenticated `permissions` claim.
6. Rejects wildcard permissions and wildcard delegation requests.
7. Uses an explicit maximum lifetime of one hour; missing/non-positive lifetime retains the existing one-hour default.
8. Returns a generic denial response rather than forwarding policy/exception details.

The permissions claim must be a collection of concrete strings. The role and permissions are expected to be populated by the deployment's trusted authentication/identity mapping layer; clients must not be allowed to set these attributes directly.

## Deployment requirements and limitations

- `quarkus-security` and `@Authenticated` do not themselves authenticate requests. A deployment must configure a trusted authentication mechanism (for example, its OIDC/JWT or gateway identity integration) and map verified tenant, role, and permission claims into `SecurityIdentity`.
- The exact claim mapping is deployment-specific and must be tested against the production identity provider. Do not trust raw forwarded headers unless the gateway strips client-supplied values and injects authenticated claims through a verified trust channel.
- The current REST module is included through the opt-in `legacy-aqli-sdk` Maven profile, not the default Framework + Runtime reactor. The main CI workflow does not currently build this profile. The focused tests added with this increment therefore require a separate module build/CI gate before merge.
- The status endpoint remains informational and does not expose tenant data or create authority.

## Related endpoints not yet tenant-safe

The following resources are a separate remediation tranche:

- `CheckpointResource` uses a tenantless `CheckpointStore` API for save, read, verify, list, and latest operations. Adding `@Authenticated` alone would not partition the underlying records.
- `ExecutionResource` uses execution state and recovery APIs keyed by execution ID without a tenant-scoped contract. Adding authentication alone would not prevent cross-tenant access or transitions.

Do not expose these legacy resources in a multi-tenant deployment until the authoritative stores/services accept and enforce a verified tenant scope for every read, write, history, transition, and recovery operation. A transport-level annotation is not a substitute for storage-level isolation.

## Required acceptance tests

- Anonymous request is rejected by the Quarkus security layer.
- Authenticated request without a verified tenant is denied.
- Caller/caller-tenant headers cannot override the authenticated identity.
- Missing delegation role is denied.
- Missing, malformed, wildcard, or insufficient permission claims are denied.
- Requested capability/action must be a subset of the caller's explicit permission claims.
- Child delegation remains tenant-bound and cannot exceed parent delegation constraints.
- The REST module compiles and tests under the intended Maven profile, with a Quarkus integration test proving the authentication interceptor and identity mapping.
- Checkpoint and execution APIs have separate tenant-aware integration tests before they are enabled in a multi-tenant deployment.

## Release posture

This hardening is not a claim that the REST API is production-secure. Authentication provider configuration, deployment claim mapping, the opt-in module's build gate, and tenant-safe checkpoint/execution APIs remain release blockers.
