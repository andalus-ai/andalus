# Readiness Component Identity and Aggregation Policy

- **Status:** Proposed; implementation deferred
- **Date:** 2026-12-19
- **Scope:** Andalus Runtime health/readiness and the legacy platform status/readiness compatibility surface
- **Related:** [Platform REST/gRPC API ownership](PLATFORM_REST_GRPC_API_OWNERSHIP.md), [Foundation consolidation plan](FOUNDATION-CONSOLIDATION-PLAN.md)

## Context

MicroProfile Health is the current operational health mechanism. The source inventory records seven Runtime Core readiness contributors and three Memory Runtime readiness response names, plus Memory Runtime liveness. The inventory also shows that:

- Health response names are not guaranteed to be stable logical component IDs. Feedback evidence reports `feedback-admitted-ledger` when UP and `feedback-evidence-store` when DOWN.
- Registration and capability enablement are different. PostgreSQL checkpoint readiness has an explicit build-property gate; agent registration and observability intentionally treat absence as UP; feedback and shadow evaluation are registered without equivalent optional-capability gates.
- One logical subsystem can expose overlapping evidence. Memory Runtime has one combined DB+Redis readiness check and separate DB and Redis readiness checks.
- Some checks report diagnostic counters while remaining UP. Other checks fail readiness when their evidence source cannot be read.
- A check annotated `@Readiness` participates in the native MicroProfile readiness result. A separate aggregate policy cannot retroactively make that existing native endpoint treat the check as diagnostic-only.

Historical profile IDs and profile-source semantics are compatibility evidence only. They are not current Runtime component identities.

## Decision

### 1. Keep identity, enablement, observation and aggregation as separate dimensions

A future readiness component descriptor MUST distinguish:

| Dimension | Meaning | Example values |
|---|---|---|
| Stable component ID | Versioned, transport-neutral logical identity | `andalus.execution.checkpoint-store` |
| Capability ID | Host/deployment capability that owns the component | `execution.checkpointing` |
| Enablement | Whether the host has selected the capability | `ENABLED`, `DISABLED`, `UNKNOWN` |
| Requirement | How the deployment policy treats it | `REQUIRED`, `OPTIONAL`, `DIAGNOSTIC` |
| Observation | What the registered health evidence says | `UP`, `DOWN`, `UNKNOWN`, `NOT_APPLICABLE` |
| Aggregation result | Policy outcome for this component | `UP`, `DEGRADED`, `DOWN`, `EXCLUDED`, `UNKNOWN` |

Do not collapse these into one boolean. In particular, `DISABLED` is not `UP`, a missing required check is not `DISABLED`, and a diagnostic failure is not automatically a readiness failure.

### 2. Stable component IDs are owned by logical capabilities, not health-check classes

- IDs MUST be stable, lowercase, namespaced identifiers and MUST NOT be derived from Java class names, CDI bean names, package names or mutable health response names.
- Health response names are source aliases used to collect evidence. A descriptor may accept multiple aliases for a single component during a compatibility migration.
- A health response name MUST NOT be used as a transport/API identity.
- Unknown or ambiguous source-to-component mappings MUST be reported as mapping/configuration errors. They MUST NOT be silently dropped or resolved by iteration order.
- A single source response MUST NOT be counted as multiple independent top-level components. Multiple checks may contribute evidence to one logical component, but the aggregation rule must say how that evidence combines.

### 3. Aggregation semantics

The first implementation MUST use the following fail-safe rules:

| Enablement | Requirement | Observation | Component outcome | Affects aggregate readiness |
|---|---|---|---|---|
| DISABLED | any | NOT_APPLICABLE | EXCLUDED | No |
| ENABLED | REQUIRED | UP | UP | Yes; satisfies |
| ENABLED | REQUIRED | DOWN | DOWN | Yes; fails |
| ENABLED | REQUIRED | UNKNOWN or missing | UNKNOWN | Yes; fails closed |
| ENABLED | OPTIONAL | UP | UP | No |
| ENABLED | OPTIONAL | DOWN | DEGRADED | No |
| ENABLED | OPTIONAL | UNKNOWN or missing | UNKNOWN | No; surfaced explicitly |
| ENABLED | DIAGNOSTIC | any observation | EXCLUDED from readiness, retain diagnostic result | No |
| UNKNOWN | any | any | UNKNOWN | Policy validation error; production readiness cannot be declared UP |

Additional constraints:

- An invalid descriptor, duplicate component ID, duplicate alias assigned to different components, unknown requirement, or missing required mapping is a configuration error, not a healthy empty result.
- A production policy MUST fail closed when a required enabled component has no registered evidence or its evidence cannot be read.
- Optional and diagnostic outcomes remain visible in reports; exclusion from the readiness decision must not erase their state.
- A disabled capability must be explicit and traceable to host configuration. The aggregator must not infer disabled state from a missing CDI bean or a missing health response.
- Profiles select policy over declared components; they do not create capabilities, synthesize health checks, or override source observations.
- Native MicroProfile readiness and a profile-based platform aggregate are separate outputs until an intentional, tested migration aligns their behavior.

### 4. Provisional current identity catalogue

The following IDs are proposed for design and fixture work. They are not yet a public API, and must be confirmed against the owning host configuration and capability lifecycle before code adopts them.

| Proposed component ID | Current source response name(s) | Initial policy consideration |
|---|---|---|
| `andalus.agent.registration` | `agent-runtime-registration` | Optional unless distributed registration is enabled; NOT_CONFIGURED is a valid non-enabled state |
| `andalus.execution.checkpoint-store` | `execution-checkpoint-store` | Required only when PostgreSQL checkpoint backend is selected |
| `andalus.feedback.evidence-store` | `feedback-admitted-ledger`, `feedback-evidence-store` | Required only when durable feedback evidence is enabled/required; resolve current unconditional registration mismatch |
| `andalus.shadow-evaluation.trust` | `shadow-evaluation-trust` | Required only when shadow evaluation is enabled/required; resolve current unconditional registration mismatch |
| `andalus.execution.lease-heartbeats` | `execution-lease-heartbeats` | Required only for deployments that rely on heartbeat-enabled lease ownership; validate idle-worker semantics |
| `andalus.observability.publisher` | `observability-publisher` | Optional; absence is supported; worker failure is observed separately from queue/drop diagnostics |
| `andalus.identity.anp-key-rotation-recovery` | `anp-key-rotation-recovery` | Required when durable ANP key-rotation recovery is installed; backlog/dead-letter counts remain diagnostic |
| `andalus.memory.service` | `memory-service-readiness` | One logical memory capability; combined DB+Redis result is the aggregate evidence |
| `andalus.memory.database` | `database` | Supporting evidence under memory service, not a second top-level readiness contribution by default |
| `andalus.memory.redis` | `redis` | Supporting evidence under memory service, not a second top-level readiness contribution by default |

The three memory IDs are a provisional hierarchy, not an instruction to count all three as independent gates. The current three readiness methods overlap. Until the source checks are refactored or explicitly grouped, the native MicroProfile endpoint continues to aggregate all three as readiness checks.

### 5. Ownership and module placement

- MicroProfile Health remains the operational source of registered health observations. Do not add a second CDI scanner or repeat database/network probes in an aggregator.
- Host composition owns capability enablement and whether a capability is required, optional or diagnostic. Runtime checks own only the operational evidence they can actually observe.
- REST, gRPC and CLI are projections of one application-level aggregate; they must not each implement policy.
- Runtime Core must not depend on REST, gRPC or the client SDK.
- No new public SPI module is selected by this ADR. The inspected tree does not establish a suitable standalone neutral readiness-contract module, and Runtime Core currently contains Quarkus/SmallRye health integration. Keep the descriptor and aggregation implementation out of transport adapters; decide its exact module only after the module dependency/consumer graph is verified. Do not introduce a new module merely to hold a handful of DTOs.

## Consequences and required follow-up

1. Add host-owned capability metadata for feedback evidence, shadow evaluation, memory and lease heartbeat use; do not infer enablement from CDI resolution.
2. Make source response names stable, or maintain explicit aliases. In particular, correct the feedback evidence status-dependent name.
3. Decide whether memory dependency checks remain native readiness checks, move to a supported diagnostic/health group, or become evidence under a single memory readiness check. Preserve native endpoint behavior until migration tests are in place.
4. Define source timeout, freshness, tenant visibility, authorization, redaction and stale/unknown behavior.
5. Recover the legacy REST/gRPC/CLI aggregate response contract from retained fixtures and implement one application service over MicroProfile Health observations plus host policy.
6. Add tests for disabled vs missing, required vs optional, duplicate aliases, missing required evidence, source failures, diagnostic-only failures, composite evidence, and parity across REST/gRPC/CLI.

## Non-goals

- This ADR does not implement a registry, profile loader, new HealthCheck, new health endpoint, or Java DTO.
- It does not rename existing MicroProfile health response names.
- It does not change the native readiness outcome of any existing check.
- It does not map historical Wayang readiness IDs onto Andalus Runtime components.
- It does not claim the current host has complete capability metadata.

## Validation

Documentation decision based on source inspection of the current Runtime Core and Memory Runtime health checks and their Maven module descriptors. No code, dependency, configuration or transport contract changed. No build or tests run.
