# Model Budget Dispatch Integration Audit

**Status:** Source audit complete; dispatch integration is not yet safe to enable  
**Scope:** Andalus Runtime agent execution path and durable model usage accounting  
**Related:** [MODEL_USAGE_COST_ACCOUNTING.md](MODEL_USAGE_COST_ACCOUNTING.md), [MODEL_ORCHESTRATION.md](MODEL_ORCHESTRATION.md)

## 1. Executive finding

The durable ledger and trusted budget-scope resolver are present, but the active agent execution path does not yet provide the per-invocation evidence needed for a safe monetary reservation and reconciliation lifecycle.

The active path is:

`AgentExecutionService.create(..., AgentCallerContext)`
→ `DefaultAgentExecution`
→ `ModelRouter.plan(...)`
→ selected runtime `tech.kayys.andalus.provider.Provider`
→ `AgentBuilder` / ReAct loop
→ `AndalusAgentListener.onUsage(inputTokens, outputTokens)`.

This is not the Framework `InferenceProvider` / `DefaultInferenceRuntime` dispatch path. Budget integration must decorate the actual runtime `Provider` boundary or move invocation through an already-supported gateway; it must not assume that Framework inference dispatch is currently authoritative for this path.

## 2. What is reusable today

| Existing component | Reusable responsibility | Integration limitation |
|---|---|---|
| `AgentCallerContext` | Trusted tenant/principal identity supplied by the transport boundary | Current model-budget scope context also needs authoritative organization/project/application and agent identity |
| `ExecutionIdentity` | Stable execution/correlation identity | Resume and replay must preserve the same accounting invocation identity rules |
| `InferencePlan` | Selected provider and model plan | The legacy provider interface exposes provider ID, while the plan exposes selected model; revision and immutable deployment identity are not guaranteed here |
| `Provider` | Actual streaming and cancellable provider dispatch | No explicit per-call accounting context or normalized usage result is passed into this interface |
| `AndalusAgentListener.onUsage` | Aggregate input/output token notification | Callback is at the agent/ReAct listener boundary; it does not carry exact provider/model/revision, invocation ID, cached-token breakdown, or usage provenance |
| `ModelPricingCatalog` / `UsageCostCalculator` | Exact, effective-dated pricing and decimal cost calculation | Safe only after a normalized per-invocation `ModelUsage` is available |
| `TrustedBudgetScopeResolver` | Deterministic hierarchy from trusted identity | Must be invoked from authenticated runtime identity, never from prompt/tool/request metadata |
| `UsageAccountingStore` / `JdbcUsageAccountingStore` | Atomic durable multi-scope reservation, reconciliation, unpriced hold, release | Requires complete invocation identity, conservative reservation amount and exact reconciliation payload |

## 3. Dispatch integration gaps

### 3.1 No authoritative per-invocation usage envelope

The current listener reports only two integer token totals. The ReAct loop may perform multiple provider calls and tool cycles within one agent execution. Aggregating those totals at the listener level cannot safely attribute usage to one provider/model/revision or one durable accounting event.

Do not manufacture `ModelUsage` by combining the final selected model with aggregate listener counts. That would be wrong when a ReAct loop performs multiple calls, retries, or future provider changes.

### 3.2 No safe pre-dispatch reservation estimator

The selected `InferencePlan.estimatedCost()` is a routing estimate, not currently proven to be a conservative monetary upper bound with exact currency, pricing revision, and coverage of the full requested output allowance.

It must not be passed directly to `UsageAccountingStore.reserve` as a hard-budget reservation without a documented contract establishing those properties.

A reservation estimator must explicitly declare:
- exact provider/model/revision identity and currency;
- a bounded input-token estimate and requested output-token ceiling (or another enforceable upper bound);
- applicable effective-dated pricing, including cached-input treatment where relevant;
- estimator provenance and validity;
- behavior when any input is unknown.

Unknown or incomplete estimates must fail closed for hard monetary budgets. A policy may separately support soft budgets or a configured fixed monetary ceiling, but that must be explicit and auditable.

### 3.3 Trusted identity is available but not fully assembled

The create path receives `AgentCallerContext`, generates an `ExecutionIdentity`, and resolves the agent ID from `AgentDefinition`. This is a suitable composition boundary for tenant, agent and execution identity.

Organization/project/application scopes are not currently demonstrated as verified fields on this path. They must be added only through authoritative host-owned ownership resolution. Do not read them from `AgentCallerContext.attributes()`, agent constraints, request metadata, or tool arguments without a separately verified ownership contract.

Anonymous/legacy execution overloads must not silently become budget-eligible by inventing a tenant or owner. A hard-budget-required deployment should reject an execution whose trusted tenant/agent/execution identity is incomplete.

### 3.4 One provider execution may not equal one agent execution

The agent execution can include repeated model calls. The durable store already distinguishes reservation ID, invocation ID and usage event ID; dispatch integration must preserve that granularity.

The accounting lifecycle should be per actual provider invocation:
- create one immutable invocation context before dispatch;
- reserve before invoking the provider;
- capture usage from that exact provider call;
- reconcile exactly once with an idempotent event ID;
- release only when it is proven that no billable provider work began;
- keep the reservation held when provider usage/cost is unknown.

A single reservation around the entire ReAct run is not acceptable unless the runtime can establish a conservative upper bound covering every possible provider call and retry in that run.

## 4. Required target design

Introduce a runtime-owned dispatch decorator around the actual `tech.kayys.andalus.provider.Provider` call path, but only after the per-call metadata contract is available.

The decorator must receive an immutable, trusted invocation context containing:
- tenant ID, agent ID and execution ID;
- a unique invocation ID and correlation ID;
- exact provider ID, model ID and optional revision;
- currency and the reservation decision;
- a trusted scope snapshot derived by `TrustedBudgetScopeResolver`.

The context must not contain raw credentials, prompts, or arbitrary user-supplied budget scopes.

### 4.1 Lifecycle

```mermaid
sequenceDiagram
  participant E as DefaultAgentExecution / ReAct
  participant I as Trusted Invocation Context
  participant S as Scope Resolver
  participant P as Reservation Estimator
  participant L as UsageAccountingStore
  participant D as Budgeted Provider Decorator
  participant V as Provider
  participant C as Usage Cost Calculator

  E->>I: Resolve exact provider/model + invocation identity
  I->>S: Trusted tenant/agent/execution snapshot
  S-->>I: Complete applicable budget scopes
  I->>P: Estimate conservative maximum cost
  P-->>I: Amount + currency + provenance
  I->>L: Reserve all scopes atomically
  alt Reservation rejected or unknown under hard policy
    L-->>E: Reject before provider invocation
  else Reservation accepted
    L-->>D: Reservation ID
    D->>V: Dispatch exact provider invocation
    V-->>D: Stream events + invocation-scoped usage
    D->>C: Normalize usage and calculate exact cost
    alt Usage and cost known
      C-->>D: Known amount and currency
      D->>L: Reconcile idempotently
    else Usage/cost unknown
      D->>L: Record unpriced usage; keep reservation held
    end
    D-->>E: Original stream/completion semantics
  end
```

### 4.2 Failure and cancellation rules

| Outcome | Required accounting action |
|---|---|
| Scope resolution or budget configuration missing | Reject before provider dispatch |
| Unknown reservation estimate under hard budget | Reject before provider dispatch |
| Budget exceeded | Reject before provider dispatch |
| Provider throws synchronously before invocation begins | Release reservation only if adapter contract proves no billable work started |
| Provider returns a valid stream handle | Keep reservation active until terminal usage is known |
| Successful completion with exact usage and known price | Reconcile actual cost; release unused reservation |
| Successful completion with missing usage or unknown price | Record unpriced usage; keep reservation held |
| Error event, timeout or cancellation after dispatch begins | Do not assume zero usage; reconcile known partial usage or record unpriced usage and retain reservation |
| Process crash after dispatch | Recovery process must inspect reservation/invocation state; never auto-release solely because a lease expired |
| Duplicate terminal callback or retry | Durable event/reservation idempotency must make replay safe |

Provider adapters should report whether dispatch definitely did not start only where they can prove that fact. Once a request may have reached a billable provider, failure is not evidence of zero cost.

## 5. Contract changes required before production enforcement

1. **Per-invocation provider context:** bind invocation ID, execution identity, exact model identity and provider selection to one provider call.
2. **Per-invocation usage envelope:** return provider-reported usage with source, timestamp, token categories, exact model identity and revision where available. Runtime-estimated usage must remain explicitly estimated.
3. **Reservation estimator SPI:** calculate a conservative pre-dispatch monetary ceiling from declared limits and exact effective pricing; return an explicit unknown result rather than a numeric zero.
4. **Dispatch result lifecycle:** expose stream completion, cancellation, timeout, synchronous rejection and usage exactly once without changing existing stream semantics.
5. **Trusted ownership resolution:** map authenticated principal and authoritative agent/execution ownership to optional organization/project/application scopes.
6. **Recovery contract:** discover unresolved reservations and unpriced events, support operator-reviewed resolution, and avoid unsafe time-based release.
7. **Configuration and rollout:** make hard-budget enforcement opt-in until the host has a durable store, configured scopes, trusted identity, estimator, per-call usage, and recovery operations.

Before introducing a new public contract, inspect the corresponding Framework SPIs. Keep provider-specific runtime decorators and CDI wiring in Andalus; place transport-neutral contracts in Framework only if the existing public contracts cannot express them.

## 6. Rollout gates

Hard monetary enforcement must remain disabled until all gates pass:

- [ ] Every dispatch has one immutable trusted invocation context.
- [ ] Every dispatch has exact provider/model identity; revision is explicit or explicitly unknown.
- [ ] All applicable budget scopes are derived from trusted ownership data and configured.
- [ ] Reservation estimates are conservative, currency-consistent and provenance-bearing.
- [ ] Unknown reservation cost fails closed under hard-budget policy.
- [ ] Provider-reported usage is attributable to one invocation.
- [ ] Partial usage is available on timeout/cancellation/error where the provider can report it.
- [ ] Unknown usage/cost retains its reservation.
- [ ] Reconcile/release are durable and idempotent across process restarts.
- [ ] PostgreSQL multi-instance concurrency, crash-recovery and provider lifecycle tests pass.
- [ ] Metrics and traces expose bounded outcomes without prompts, credentials or high-cardinality metric labels.

## 7. Recommended implementation sequence

- **B0 — Contract audit (this document):** establish the real dispatch path and blockers.
- **B1 — Invocation context and usage envelope:** add per-call identity/usage propagation without changing provider selection semantics.
- **B2 — Reservation estimator:** exact-price, conservative ceiling and fail-closed unknown handling.
- **B3 — Budgeted provider decorator:** reserve-before-dispatch and idempotent terminal accounting.
- **B4 — Recovery and operator operations:** unresolved reservation discovery and safe resolution.
- **B5 — End-to-end validation:** provider fakes, PostgreSQL concurrency, crash/replay, partial usage, timeout and cancellation.

Do not report hard monetary budget enforcement as implemented until B1–B5 are complete and validated.


## 8. B1 implementation: invocation identity propagation

The coordinated Framework change is proposed in
[andalus-framework PR #310](https://github.com/andalus-ai/andalus-framework/pull/310).
It adds `ProviderInvocationContext` and an additive context-aware provider
stream overload. `BaseReActAgent` creates a fresh invocation ID for each
actual provider stream, rather than reusing the outer execution ID.

The Runtime companion change passes `InferencePlan.selectedModel()` into
`AgentBuilder.withModelId(...)`, so the Framework invocation context receives
the exact selected model identifier when it is available. The context carries
the current execution ID from the checkpoint bridge. Model revision remains
explicitly unknown until the selected plan/provider supplies an authoritative
revision.

The existing `InstrumentedProvider` decorator forwards the invocation-aware
overload to the selected provider rather than falling back to the legacy
overload and accidentally dropping the context. Its existing metrics behavior
remains unchanged.

This establishes identity propagation only. It does not yet prove that a
provider adapter reports authoritative invocation-scoped usage or revision.
Legacy providers continue to work through the compatibility overload, but
hard-budget accounting must not treat their aggregate usage callbacks as
invocation-scoped actual usage.
