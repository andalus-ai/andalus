package tech.kayys.andalus.model.catalog;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * Produces conservative monetary reservation bounds from explicit token
 * ceilings and exact effective-dated pricing.
 *
 * <p>This class does not estimate token counts. Callers must provide
 * enforceable ceilings; an unknown ceiling produces an unknown result.</p>
 */
public final class ModelReservationEstimator {
    private static final BigDecimal TOKENS_PER_MILLION = BigDecimal.valueOf(1_000_000L);
    private static final int SCALE = 12;

    private final ModelPricingCatalog catalog;

    public ModelReservationEstimator(ModelPricingCatalog catalog) {
        this.catalog = Objects.requireNonNull(catalog, "catalog is required");
    }

    public Estimate estimate(Request request) {
        Objects.requireNonNull(request, "request is required");
        if (request.inputTokenCeiling().isEmpty() || request.outputTokenCeiling().isEmpty()) {
            return Estimate.unknown(Status.UNKNOWN_TOKEN_BOUND, request,
                    "Input and output token ceilings are both required.");
        }
        long input = request.inputTokenCeiling().getAsLong();
        long output = request.outputTokenCeiling().getAsLong();
        if (request.cachedInputTokenCeiling().isPresent()
                && request.cachedInputTokenCeiling().getAsLong() > input) {
            throw new IllegalArgumentException("cached input ceiling cannot exceed total input ceiling");
        }

        Optional<ModelPricingRate> resolved = catalog.resolve(
                request.providerId(), request.modelId(), request.modelRevision(), request.evaluatedAt());
        if (resolved.isEmpty()) {
            return Estimate.unknown(Status.UNKNOWN_RATE, request,
                    "No effective exact-identity pricing rate is registered.");
        }
        ModelPricingRate rate = resolved.orElseThrow();

        BigDecimal inputCost;
        if (request.cachedInputTokenCeiling().isPresent()) {
            long cachedCeiling = request.cachedInputTokenCeiling().getAsLong();
            if (cachedCeiling > 0 && rate.cachedInputPerMillion().isEmpty()) {
                return Estimate.unknown(Status.INCOMPLETE_RATE, request,
                        "Cached input is possible but no cached-input price is registered.");
            }
            // Cached usage may be anywhere from zero through its declared ceiling.
            // Reserve the worst endpoint, not an assumed cached-token count.
            BigDecimal uncachedOnly = price(input, rate.inputPerMillion());
            BigDecimal cachedEndpoint = cachedCeiling == 0
                    ? uncachedOnly
                    : price(input - cachedCeiling, rate.inputPerMillion())
                            .add(price(cachedCeiling, rate.cachedInputPerMillion().orElseThrow()));
            inputCost = uncachedOnly.max(cachedEndpoint);
        } else {
            if (rate.cachedInputPerMillion().isEmpty()) {
                return Estimate.unknown(Status.INCOMPLETE_RATE, request,
                        "Cached input count is unknown and no cached-input price is registered.");
            }
            inputCost = price(input, rate.inputPerMillion().max(rate.cachedInputPerMillion().orElseThrow()));
        }

        BigDecimal outputCost = price(output, rate.outputPerMillion());
        BigDecimal amount = inputCost.add(outputCost).setScale(SCALE, RoundingMode.CEILING);
        return Estimate.known(request, rate, amount);
    }

    private static BigDecimal price(long tokens, BigDecimal perMillion) {
        return BigDecimal.valueOf(tokens).multiply(perMillion)
                .divide(TOKENS_PER_MILLION, SCALE, RoundingMode.CEILING);
    }

    public record Request(
            String providerId,
            String modelId,
            Optional<String> modelRevision,
            OptionalLong inputTokenCeiling,
            OptionalLong cachedInputTokenCeiling,
            OptionalLong outputTokenCeiling,
            Instant evaluatedAt) {
        public Request {
            providerId = requireText(providerId, "providerId");
            modelId = requireText(modelId, "modelId");
            modelRevision = Objects.requireNonNull(modelRevision, "modelRevision is required")
                    .map(value -> requireText(value, "modelRevision"));
            inputTokenCeiling = Objects.requireNonNull(inputTokenCeiling, "inputTokenCeiling is required");
            cachedInputTokenCeiling = Objects.requireNonNull(cachedInputTokenCeiling, "cachedInputTokenCeiling is required");
            outputTokenCeiling = Objects.requireNonNull(outputTokenCeiling, "outputTokenCeiling is required");
            if (inputTokenCeiling.isPresent() && inputTokenCeiling.getAsLong() < 0
                    || cachedInputTokenCeiling.isPresent() && cachedInputTokenCeiling.getAsLong() < 0
                    || outputTokenCeiling.isPresent() && outputTokenCeiling.getAsLong() < 0) {
                throw new IllegalArgumentException("token ceilings must not be negative");
            }
            if (inputTokenCeiling.isPresent() && cachedInputTokenCeiling.isPresent()
                    && cachedInputTokenCeiling.getAsLong() > inputTokenCeiling.getAsLong()) {
                throw new IllegalArgumentException("cached input ceiling cannot exceed total input ceiling");
            }
            evaluatedAt = Objects.requireNonNull(evaluatedAt, "evaluatedAt is required");
        }
    }

    public record Estimate(
            Status status,
            Optional<String> currency,
            Optional<BigDecimal> amount,
            String providerId,
            String modelId,
            Optional<String> modelRevision,
            OptionalLong inputTokenCeiling,
            OptionalLong cachedInputTokenCeiling,
            OptionalLong outputTokenCeiling,
            Instant evaluatedAt,
            Optional<Instant> pricingEffectiveFrom,
            Optional<Instant> pricingEffectiveUntil,
            Optional<BigDecimal> inputRatePerMillion,
            Optional<BigDecimal> cachedInputRatePerMillion,
            Optional<BigDecimal> outputRatePerMillion,
            String pricingSource,
            String reason) {
        public Estimate {
            status = Objects.requireNonNull(status, "status is required");
            currency = Objects.requireNonNull(currency, "currency is required");
            amount = Objects.requireNonNull(amount, "amount is required");
            providerId = requireText(providerId, "providerId");
            modelId = requireText(modelId, "modelId");
            modelRevision = Objects.requireNonNull(modelRevision, "modelRevision is required");
            inputTokenCeiling = Objects.requireNonNull(inputTokenCeiling, "inputTokenCeiling is required");
            cachedInputTokenCeiling = Objects.requireNonNull(cachedInputTokenCeiling, "cachedInputTokenCeiling is required");
            outputTokenCeiling = Objects.requireNonNull(outputTokenCeiling, "outputTokenCeiling is required");
            evaluatedAt = Objects.requireNonNull(evaluatedAt, "evaluatedAt is required");
            pricingEffectiveFrom = Objects.requireNonNull(pricingEffectiveFrom, "pricingEffectiveFrom is required");
            pricingEffectiveUntil = Objects.requireNonNull(pricingEffectiveUntil, "pricingEffectiveUntil is required");
            inputRatePerMillion = Objects.requireNonNull(inputRatePerMillion, "inputRatePerMillion is required");
            cachedInputRatePerMillion = Objects.requireNonNull(cachedInputRatePerMillion, "cachedInputRatePerMillion is required");
            outputRatePerMillion = Objects.requireNonNull(outputRatePerMillion, "outputRatePerMillion is required");
            pricingSource = pricingSource == null ? "" : pricingSource;
            reason = reason == null ? "" : reason;
            if (status == Status.KNOWN && (currency.isEmpty() || amount.isEmpty()
                    || pricingEffectiveFrom.isEmpty() || inputRatePerMillion.isEmpty()
                    || outputRatePerMillion.isEmpty() || pricingSource.isBlank())) {
                throw new IllegalArgumentException("known estimate requires currency, amount and pricing provenance");
            }
            if (status == Status.KNOWN) {
                String code = currency.orElseThrow();
                if (!code.matches("[A-Z]{3}") || amount.orElseThrow().signum() < 0
                        || inputRatePerMillion.orElseThrow().signum() < 0
                        || outputRatePerMillion.orElseThrow().signum() < 0
                        || cachedInputRatePerMillion.filter(value -> value.signum() < 0).isPresent()) {
                    throw new IllegalArgumentException("known estimate contains invalid currency or negative monetary values");
                }
            }
            if (status != Status.KNOWN && (amount.isPresent() || currency.isPresent()
                    || pricingEffectiveFrom.isPresent() || inputRatePerMillion.isPresent()
                    || cachedInputRatePerMillion.isPresent() || outputRatePerMillion.isPresent()
                    || !pricingSource.isBlank())) {
                throw new IllegalArgumentException("unknown estimate must not carry numeric or pricing provenance");
            }
        }

        private static Estimate unknown(Status status, Request request, String reason) {
            return new Estimate(status, Optional.empty(), Optional.empty(),
                    request.providerId(), request.modelId(), request.modelRevision(),
                    request.inputTokenCeiling(), request.cachedInputTokenCeiling(),
                    request.outputTokenCeiling(), request.evaluatedAt(),
                    Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
                    Optional.empty(), "", reason);
        }

        private static Estimate known(Request request, ModelPricingRate rate, BigDecimal amount) {
            return new Estimate(Status.KNOWN, Optional.of(rate.currency()), Optional.of(amount),
                    request.providerId(), request.modelId(), request.modelRevision(),
                    request.inputTokenCeiling(), request.cachedInputTokenCeiling(),
                    request.outputTokenCeiling(), request.evaluatedAt(),
                    Optional.of(rate.effectiveFrom()), rate.effectiveUntil(),
                    Optional.of(rate.inputPerMillion()), rate.cachedInputPerMillion(),
                    Optional.of(rate.outputPerMillion()), "OPERATOR_CONFIGURED", "");
        }
    }

    public enum Status {
        KNOWN,
        UNKNOWN_RATE,
        INCOMPLETE_RATE,
        UNKNOWN_TOKEN_BOUND
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(name + " is required");
        return value.trim();
    }
}
