# Model Usage and Cost Accounting

## Pricing ownership and trust

Andalus runtime owns application-level usage accounting and pricing evaluation. Provider adapters report normalized usage; operator configuration supplies pricing. Pricing is never inferred from provider/model names, marketing pages, or catalog metadata.

ModelPricingRate is an immutable, effective-dated declaration for an exact provider/model/revision identity. Rates are expressed per one million tokens in an explicit ISO currency. The catalog rejects overlapping effective intervals for the same exact identity. Revision-specific rates do not silently apply to unversioned or different-revision requests.

## Usage semantics

ModelUsage distinguishes PROVIDER_REPORTED from RUNTIME_ESTIMATED usage. Cached input tokens are a subset of input tokens; reasoning output tokens are a subset of output tokens. These subsets are not added a second time when calculating cost.

The current calculator supports input, output, and separately priced cached-input token rates. A cached-input usage event is not assigned a guessed rate when cached pricing is missing. Modality-specific billing units and provider-specific usage categories require explicit future schema extensions rather than being coerced into text-token pricing.

## Unknown cost is not zero

UsageCostEstimate has three states:

- KNOWN: exact effective pricing is available and the amount/currency are computed.
- UNKNOWN_RATE: no effective rate exists for the exact provider/model/revision at usage observation time.
- INCOMPLETE_RATE: usage contains a separately billed category for which the rate is absent.

Unknown/incomplete estimates carry no numeric amount. They must not be used as zero-cost values or as evidence that a budget has sufficient remaining funds. A hard monetary budget must fail closed or apply an explicitly configured reservation policy when a cost cannot be bounded.

## Next accounting integration

The pricing calculator is a deterministic primitive, not yet a durable ledger or a complete budget gate. The next integration layer should add an idempotent usage-event store, pre-dispatch reservation/release/reconciliation, and hierarchical budget scopes (organization, tenant, project, application, agent, session, task). Reservation must be atomic across applicable scopes, actual usage must reconcile against reservations, and unknown cost must remain explicit. Persistent implementations should provide transactional semantics; an in-memory map is not sufficient for multi-instance production deployments.
