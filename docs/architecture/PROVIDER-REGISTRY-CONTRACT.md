# Provider Registry Contract

Status: proposed contract; implementation is gated on tracing the existing provider SPI and its consumers.

## 1. Purpose

Andalus needs a neutral runtime view of provider implementations and their lifecycle. This contract must not make any model vendor, local engine, cloud API, or business platform mandatory.

The registry complements—not replaces—the existing model metadata catalog, provider health observations, and inference invocation SPI.

## 2. Existing ownership boundaries

| Concern | Existing owner | What it means |
|---|---|---|
| Invocation | Inference provider SPI | Executes inference requests |
| Model declarations | `ModelDescriptorSource` / `ModelCatalogManager` | Publishes immutable model metadata snapshots |
| Operational health | `ProviderHealthManager` | Publishes expiring provider health observations |
| Provider lifecycle/discovery | **Gap to resolve** | Installed/configured implementation inventory and lifecycle |
| Planning | Inference planner | Selects candidates from declarations and policy |
| Dispatch validation | Invocation boundary | Confirms the exact provider/model can execute now |

A model catalog entry is not proof that a provider implementation is installed or invocable. A health observation is not proof that a provider is registered. The proposed registry must not duplicate either source of truth.

## 3. Contract concepts

### Provider descriptor

A provider descriptor is immutable, declarative metadata contributed by an optional implementation or deployment configuration.

Required:
- stable provider ID, normalized and unique within a runtime;
- implementation ID and implementation version;
- descriptor schema version;
- display name and concise description;
- supported capability identifiers;
- configuration schema reference or typed configuration contract;
- implementation origin (built-in, extension, or externally managed);
- compatibility declaration for the runtime SPI.

Optional:
- documentation URI;
- declared feature flags;
- vendor/maintainer metadata;
- supported deployment modes.

Do not put credentials, secret values, tenant-specific authorization decisions, live health, or inferred model availability in the descriptor.

### Provider registration

A registration represents one implementation instance known to a runtime. It references a descriptor and has a stable registration ID. It must distinguish the logical provider ID from an implementation instance so multiple configured endpoints or replicas can coexist where supported.

Registration lifecycle:
- DISCOVERED
- VALIDATING
- REGISTERED
- STARTING
- STARTED
- STOPPING
- STOPPED
- FAILED
- DISABLED

Lifecycle transitions are explicit and auditable. A failed optional provider must not prevent unrelated providers or the generic runtime from starting.

### Configuration state

Configuration is independent of lifecycle:
- NOT_REQUIRED
- MISSING
- INVALID
- VALID

Only a redacted configuration summary may be exposed by management APIs. Secret material is never returned.

### Operational health

Continue to use the existing provider health observation contract. Health is time-bound and may be:
- HEALTHY
- DEGRADED
- UNAVAILABLE
- UNKNOWN (including expired or absent observation)

Do not add another health enum or copy health into the descriptor. Read health through the existing health manager and evaluate expiry at query/dispatch time.

## 4. Derived availability

Do not persist one ambiguous `available` boolean.

A query response may expose derived readiness dimensions:
- discovered: descriptor and registration are known;
- enabled: registration is not administratively disabled;
- configured: configuration state is VALID or NOT_REQUIRED;
- started: lifecycle is STARTED;
- health: current observation, or UNKNOWN;
- model metadata: independently read from the model catalog.

A provider is eligible for dispatch only after the dispatch boundary validates the exact provider/model pair, current configuration, lifecycle, health policy, authorization, and request constraints. Registry status is informative, not an authorization grant.

## 5. API shape (logical, transport-neutral)

The first implementation should expose read-only queries:
- list provider descriptors and registrations;
- inspect one provider registration;
- list lifecycle and configuration states;
- inspect current health observation and observation expiry;
- correlate model IDs from the model catalog without merging ownership.

Lifecycle commands (enable, disable, start, stop, reload) are a separate privileged control-plane surface. They require authenticated operator identity, authorization, audit events, bounded execution, and explicit failure results. Do not add lifecycle mutation to the inference-facing SDK by default.

## 6. Extension and deployment model

- Reuse the existing supported Andalus extension/plugin mechanism after its lifecycle semantics are verified.
- Do not add a second classloader or plugin framework.
- Do not treat in-process extensions as a security sandbox.
- Discovery must not scan a developer's home directory, assume a workspace layout, execute vendor CLIs, or silently register a default provider.
- An absent optional provider is a normal deployment state.
- External provider adapters own connectivity, credentials integration, probes, and provider-specific model metadata sources.
- Embedded and remote provider implementations must expose the same logical descriptor/registration contract.

## 7. Failure isolation and concurrency

- Duplicate provider IDs or registration IDs are rejected deterministically.
- A failed provider startup is isolated and leaves a diagnosable FAILED state.
- Registration publication is atomic; readers see immutable snapshots.
- Lifecycle operations are idempotent where possible and guarded against concurrent conflicting transitions.
- Shutdown has bounded deadlines and reports failures; one provider must not block unrelated shutdown indefinitely.
- Health probes are adapter-owned and bounded; catalog refresh must not imply provider health.

## 8. Security

- Descriptor metadata and model names are untrusted display data, never executable instructions.
- Secrets are resolved through deployment-owned secret providers and never serialized into descriptors, logs, or management responses.
- Tenant and user authorization are evaluated at the operation boundary; provider registration is not a tenant permission.
- Remote provider calls require authenticated transport, TLS where applicable, bounded timeouts, and explicit egress policy.
- Operator lifecycle commands are privileged and audited.
- Never expose internal endpoints, credential references, or raw exception messages in public discovery APIs.

## 9. Compatibility and migration

Before implementation:
1. Trace the actual `InferenceProvider`, `Provider`, plugin SPI, service-loader and CDI registration paths in the current source and dependency artifacts.
2. Identify which mechanism is canonical for each deployment mode.
3. Trace all consumers of `AndalusProviderApi`, `AndalusModelApi`, gRPC provider/model APIs, and provider management.
4. Preserve existing public APIs or provide a documented deprecation window.
5. Confirm the actual Maven artifact and package ownership of `andalus-provider` and `andalus-plugin-spi`; do not infer source ownership from artifact names.

Do not implement a parallel registry until these checks prove the existing mechanisms cannot supply the required lifecycle contract.

## 10. Acceptance criteria

- [ ] Generic runtime starts with zero provider implementations.
- [ ] Multiple optional providers can be discovered without vendor-specific dependencies in runtime core.
- [ ] Descriptor discovery is deterministic and duplicate-safe.
- [ ] Registration, configuration, lifecycle, health, and model metadata remain distinct.
- [ ] Provider startup/stop failures are isolated and observable.
- [ ] No home-directory scan, workspace scan, CLI discovery, or implicit default provider exists in generic discovery.
- [ ] Public APIs redact secrets and do not expose internal exception details.
- [ ] Dispatch independently validates exact provider/model eligibility.
- [ ] Tests cover no-provider, multiple-provider, invalid-config, failed-start, disabled, stale-health, duplicate-registration, and concurrent lifecycle cases.
- [ ] Compatibility tests cover existing plugin and inference-provider integrations.
- [ ] Build and CI evidence is recorded before declaring implementation complete.
