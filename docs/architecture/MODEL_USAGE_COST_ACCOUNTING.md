# Model Usage and Cost Accounting

## Pricing ownership and trust

Andalus runtime owns application-level usage accounting and pricing evaluation. Provider adapters report normalized usage; operator configuration supplies pricing. Pricing is never inferred from provider/model names, marketing pages, or catalog metadata.

ModelPricingRate is an immutable, effective-dated declaration for an exact provider/model/revision identity. Rates are expressed per one million tokens in an explicit ISO currency. The catalog rejects overlapping effective intervals for the same exact identity. Revision-specific rates do not silently apply to unversioned or different-revision requests.

## Usage semantics

ModelUsage distinguishes PROVIDER_REPORTED from RUNTIME_ESTIMATED usage. Cached input tokens are a subset of input tokens; reasoning output tokens are a subset of output tokens. These subsets are not added a second time.

The current calculator supports input, output, and separately priced cached-input token rates. A cached-input usage event is not assigned a guessed rate when cached pricing is missing. Modality-specific billing units and provider-specific usage categories require explicit future schema extensions rather than being coerced into text-token pricing.

## Unknown cost is not zero

UsageCostEstimate has three states: KNOWN, UNKNOWN_RATE, and INCOMPLETE_RATE. Unknown/incomplete estimates carry no numeric amount. They must not be used as zero-cost values or as evidence that a budget has sufficient remaining funds. A hard monetary budget must fail closed or apply an explicitly configured reservation policy when a cost cannot be bounded.

## Transactional usage ledger contract

UsageAccountingStore defines the persistence boundary for a future JDBC or other transactional implementation. It is a runtime persistence contract, not a second Framework inference API and not an in-memory ledger.

A reservation has a stable reservation ID and invocation ID, an explicit currency and positive amount, and the complete set of applicable budget scopes. The store contract requires:

1. Atomic multi-scope reservation. Every applicable scope is checked and reserved in one transaction. A rejection at any scope leaves every scope unchanged.
2. Cross-process idempotency. Repeating the same reservation ID and content returns the original outcome. Reusing the ID with different content is an idempotency conflict.
3. Deterministic lock ordering. Implementations lock scopes in stable hierarchy/order. They must use database transactions/locking or equivalent cross-instance serialization; JVM locks are insufficient.
4. Usage reconciliation. A priced event is recorded once, the original reservation is released, and actual cost is charged to every original scope atomically. Actual cost above the reservation is recorded as an overrun; it must not be dropped.
5. Unknown cost remains held. UNKNOWN_RATE or INCOMPLETE_RATE usage is durably recorded while its reservation remains HELD. It cannot be reconciled as zero or release the reservation.
6. Idempotent release. Failure/cancellation releases unused reservation once. A reconciled reservation cannot subsequently be released.
7. Currency isolation. A budget and its reservation use one currency. Different currencies cannot be aggregated without a separately governed FX conversion policy.

The hierarchy is organization → tenant → project → application → agent → session → task. A request may carry only scopes applicable to its execution context, but must not omit a scope required by policy. Trusted runtime context supplies scope membership; the store does not infer identity.

## Lifecycle

The intended lifecycle is: reserve every applicable scope atomically; invoke the exact selected provider/model; reconcile a priced usage event exactly once or persist an unpriced event while retaining the reservation; release the unused reservation on failure/cancellation when no billable usage remains.

## Explicitly not implemented by this contract

This change defines semantics and immutable request/result types only. It does not provide a JDBC implementation, schema migrations, budget configuration API, automatic scope derivation, provider dispatch integration, reservation sizing policy, FX conversion, or background expiry/recovery worker. Production rollout requires a transactional implementation and multi-instance integration tests against the supported database before hard budget enforcement is enabled. Do not wire a no-op or process-local implementation into production.
