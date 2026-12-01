# Conservative Model Reservation Estimation

**Status:** B2 foundation implemented; dispatch integration is not enabled  
**Owner:** Andalus Runtime model-governance layer  
**Related:** `MODEL_USAGE_COST_ACCOUNTING.md`, `MODEL_BUDGET_DISPATCH_INTEGRATION_AUDIT.md`

## Purpose

`ModelReservationEstimator` calculates a conservative monetary ceiling before a provider invocation. It reuses the existing exact-identity `ModelPricingCatalog` and `ModelPricingRate`; it does not create another catalog, infer token counts, or choose a model.

The caller supplies explicit input and output token ceilings. These must be defensible upper bounds for the actual provider request. This component cannot make an arbitrary estimate enforceable: the dispatch adapter must ensure the request cannot exceed the supplied limits.

## Request contract

Each request declares:
- exact provider ID and model ID;
- optional exact model revision (no revision fallback);
- input token ceiling;
- optional cached-input token ceiling (when absent, any input token may be cached);
- output token ceiling;
- evaluation timestamp used for effective-dated price lookup.

Unknown input or output ceilings return `UNKNOWN_TOKEN_BOUND` with no numeric amount. The estimator does not substitute defaults or use `InferencePlan.estimatedCost()`.

## Conservative cached-input calculation

Cached tokens are a subset of total input tokens. When a cached-token ceiling is known, the actual cached count may be anywhere from zero through that ceiling. The estimator therefore compares both valid cost endpoints and reserves the larger:

```text
uncachedOnly = inputCeiling * inputRate
cachedEndpoint = (inputCeiling - cachedCeiling) * inputRate
               + cachedCeiling * cachedInputRate
inputReservation = max(uncachedOnly, cachedEndpoint)
```

If the cached count is unknown, all input tokens may be charged at either input or cached-input rates. The estimator reserves at the higher of those rates. If cached usage is possible but no cached-input rate exists, it returns `INCOMPLETE_RATE` rather than assuming cached input is free or priced like ordinary input.

Output reservation is the output ceiling multiplied by the exact output rate. Reasoning tokens are not added separately because they are a subset of output tokens.

All arithmetic uses `BigDecimal`. Positive per-million divisions and final totals round upward to 12 decimal places (`CEILING`) so rounding cannot understate the reservation.

## Result and provenance

A known estimate carries:
- amount and ISO currency;
- exact provider/model/revision identity;
- supplied token ceilings;
- evaluation timestamp;
- effective pricing interval;
- input, cached-input (when declared), and output rates used;
- source label `OPERATOR_CONFIGURED`.

Unknown results carry no numeric amount or currency. Statuses are:
- `KNOWN`
- `UNKNOWN_RATE`
- `INCOMPLETE_RATE`
- `UNKNOWN_TOKEN_BOUND`

A known zero amount is possible when configured rates and token ceilings produce zero cost. The estimator does not invent a minimum charge. The later dispatch/reservation coordinator must explicitly handle zero-cost accounting without violating the store's positive-reservation contract.

## Safety boundary

- The estimator does not reserve budget; it is a pure calculation.
- It does not infer or tokenize prompts.
- It does not prove the token ceilings are enforceable. The provider adapter must apply matching request/output limits and reject mismatches.
- It does not convert currencies.
- It does not estimate multimodal/audio/image/video billing. Such requests must remain unknown until modality-specific bounds and exact prices exist.
- It does not make legacy aggregate usage callbacks authoritative.
- Unknown estimate results must fail closed under hard-budget policy.
- Do not reserve against an estimate if provider/model identity or required pricing metadata is ambiguous.

## Validation scenarios

The test suite covers exact rate calculation, cached-input worst-case endpoints (including lower cached rates), unknown cached count, missing cached pricing, unknown token ceilings, exact revision/effective windows, invalid token bounds, pricing provenance, and upward rounding.

## Next

B3 can introduce a reservation coordinator/decorator only after the runtime has enforceable request token ceilings and invocation-scoped provider usage. It must reserve atomically across all trusted scopes before dispatch, reconcile known actual usage, and retain the reservation when post-dispatch usage or cost is unknown.
