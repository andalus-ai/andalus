package tech.kayys.andalus.model.catalog;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/** Calculates cost only from an exact, effective pricing declaration. */
public final class UsageCostCalculator {
    private static final BigDecimal TOKENS_PER_MILLION = BigDecimal.valueOf(1_000_000L);
    private static final int SCALE = 12;

    private final ModelPricingCatalog catalog;

    public UsageCostCalculator(ModelPricingCatalog catalog) {
        this.catalog = Objects.requireNonNull(catalog, "catalog is required");
    }

    public UsageCostEstimate estimate(ModelUsage usage) {
        Objects.requireNonNull(usage, "usage is required");
        Optional<ModelPricingRate> resolved = catalog.resolve(
                usage.providerId(), usage.modelId(), usage.modelRevision(), usage.observedAt());
        if (resolved.isEmpty()) {
            return UsageCostEstimate.unknown(UsageCostEstimate.Status.UNKNOWN_RATE,
                    "No effective exact-identity pricing rate is registered.");
        }
        ModelPricingRate rate = resolved.get();
        if (usage.cachedInputTokens() > 0 && rate.cachedInputPerMillion().isEmpty()) {
            return UsageCostEstimate.unknown(UsageCostEstimate.Status.INCOMPLETE_RATE,
                    "Usage contains cached input tokens but the rate has no cached-input price.");
        }

        long uncachedInput = usage.inputTokens() - usage.cachedInputTokens();
        BigDecimal inputCost = price(uncachedInput, rate.inputPerMillion());
        BigDecimal cachedCost = usage.cachedInputTokens() == 0
                ? BigDecimal.ZERO
                : price(usage.cachedInputTokens(), rate.cachedInputPerMillion().orElseThrow());
        // Reasoning output is a subset of output tokens, not an extra charge.
        BigDecimal outputCost = price(usage.outputTokens(), rate.outputPerMillion());
        BigDecimal total = inputCost.add(cachedCost).add(outputCost).setScale(SCALE, RoundingMode.HALF_UP);
        return new UsageCostEstimate(UsageCostEstimate.Status.KNOWN,
                Optional.of(rate.currency()), Optional.of(total), "");
    }

    private static BigDecimal price(long tokens, BigDecimal perMillion) {
        return BigDecimal.valueOf(tokens).multiply(perMillion)
                .divide(TOKENS_PER_MILLION, SCALE, RoundingMode.HALF_UP);
    }
}
