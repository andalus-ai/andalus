# Model Orchestration Health and Metrics

## Ownership

- The Framework defines immutable, time-bounded provider health observations and snapshots, plus planner/dispatch enforcement policies.
- Andalus runtime owns provider health observation intake, atomic snapshot publication, operational refresh/probe lifecycle, and runtime metrics.
- Provider adapters, operator probes, and deployment integrations report health. Catalog discovery is not a health probe and must never imply availability.
- AQLI remains responsible for backend-local hardware/runtime metrics; Andalus records application-level routing and dispatch outcomes.

## Provider health lifecycle

`ProviderHealthManager` is a runtime-owned snapshot publisher. It accepts individual observations or complete replacement sets, rejects duplicate provider identities before publication, and exposes an immutable Framework snapshot. The manager does not probe providers, schedule refreshes, or infer status from model catalog state.

Observations have explicit validity windows. Framework resolves missing, future-dated, and expired observations to `UNKNOWN`; no timer is required to mutate a snapshot when an observation expires. Health is provider-level operational state, not per-model readiness.

The planner and runtime must receive the same snapshot supplier and configured `ProviderHealthPolicy` when health enforcement is enabled. The compatibility default remains `DISABLED` until an operator explicitly opts in. The default CDI planner reads `andalus.inference.provider-health-policy` (enum values: `DISABLED`, `REQUIRE_KNOWN`, `REQUIRE_HEALTHY`) and uses the runtime manager's snapshot supplier. Applications supplying their own planner must wire the same supplier and policy explicitly. Exact provider pins remain hard constraints; health rejection must not trigger implicit substitution.

## Metrics

The runtime metrics facade uses the existing `Metrics` abstraction and does not introduce a second metrics backend.

| Metric | Type | Labels | Meaning |
|---|---|---|---|
| `andalus.inference.routing.decisions` | counter | mode, outcome | Routing decision outcomes |
| `andalus.inference.dispatches` | counter | outcome | Provider dispatch outcomes |
| `andalus.inference.dispatch.duration` | histogram | outcome | Provider invocation-to-terminal latency in milliseconds |
| `andalus.inference.time_to_first_token` | histogram | none | Time from provider invocation to first non-empty visible text delta |
| `andalus.inference.agent.executions` | counter | outcome | End-to-end agent inference lifecycle outcomes |
| `andalus.inference.agent.execution.duration` | histogram | outcome | End-to-end agent inference lifecycle duration in milliseconds |
| `andalus.inference.tokens.input` | counter | none | Input tokens reported by the backend |
| `andalus.inference.tokens.output` | counter | none | Output tokens reported by the backend |
| `andalus.inference.budget.decisions` | counter | outcome | Budget reserve/reject/reconcile outcomes |
| `andalus.inference.provider.health.providers` | gauge | state | Provider count by current effective health state |
| `andalus.inference.provider.health.snapshot.published` | counter | none | Published health snapshot count |

Only normalized enum labels are accepted. Provider/model/tenant/request IDs, prompts, credentials, and arbitrary error text must not be metric labels. Use traces or access-controlled structured observations for detailed diagnostics. Metrics failures are isolated and must never affect inference execution.

## Operational dashboards and alerts

Recommended dashboard panels:

1. Routing outcomes by routing mode.
2. Dispatch success, failure, timeout, cancellation, and rejection rates.
3. Dispatch latency p50/p95/p99 by outcome.
4. Input/output token throughput.
5. Budget reservation rejection and reconciliation rates.
6. Provider counts by HEALTHY/DEGRADED/UNAVAILABLE/UNKNOWN.
7. Provider health observation age and expired/unknown population (derive from observation timestamps).

Recommended alerts:

- Sustained dispatch failure/timeout rate above service SLO.
- Rising provider UNKNOWN/UNAVAILABLE count.
- p95/p99 dispatch latency regression.
- Budget rejections above expected workload baseline.
- Health observation refresh failures or observation age approaching validity expiry.

Do not alert on one transient failure alone. Use rolling windows, minimum sample counts, and deployment-specific thresholds. Never use high-cardinality provider/model identifiers as metric dimensions; detailed drill-down belongs in traces or logs with access controls.

## Next integration steps

- Wire the same `ProviderHealthManager::snapshot` supplier into planner and runtime constructors when an explicit health policy is configured.
- Instrumented the active `DefaultAgentExecution` path for runtime routing outcomes, backend-reported token usage, and end-to-end agent inference lifecycle outcomes/duration. Provider-dispatch-level timing and time-to-first-token are now measured by the runtime's `InstrumentedProvider` decorator at the `Provider.streamChat` / `streamChatCancellable` boundary. These measurements are per provider stream invocation; agent-loop duration remains a separate end-to-end metric.
- Add deployment-specific probes and refresh scheduling outside Framework contracts.
- Export the existing `Metrics` abstraction through the deployment's configured backend (for example, OpenTelemetry/Micrometer); this module does not mandate a vendor.

## Usage and cost accounting

See MODEL_USAGE_COST_ACCOUNTING.md for exact-identity operator pricing, normalized usage semantics, and explicit unknown-cost handling. Provider-reported and runtime-estimated usage remain distinct. Cost estimation is separate from durable usage storage and hierarchical budget reservation/reconciliation.
