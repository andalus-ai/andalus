package tech.kayys.andalus.model.catalog;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/** Operator-supplied token pricing for one exact provider/model/revision and effective interval. */
public record ModelPricingRate(
        String providerId, String modelId, Optional<String> modelRevision, String currency,
        BigDecimal inputPerMillion, BigDecimal outputPerMillion,
        Optional<BigDecimal> cachedInputPerMillion, Instant effectiveFrom, Optional<Instant> effectiveUntil) {

    public ModelPricingRate {
        providerId = requireText(providerId, "providerId");
        modelId = requireText(modelId, "modelId");
        modelRevision = Objects.requireNonNull(modelRevision, "modelRevision is required")
                .map(value -> requireText(value, "modelRevision"));
        currency = requireText(currency, "currency").toUpperCase(java.util.Locale.ROOT);
        if (!currency.matches("[A-Z]{3}")) throw new IllegalArgumentException("currency must be a three-letter ISO code");
        inputPerMillion = requirePrice(inputPerMillion, "inputPerMillion");
        outputPerMillion = requirePrice(outputPerMillion, "outputPerMillion");
        cachedInputPerMillion = Objects.requireNonNull(cachedInputPerMillion, "cachedInputPerMillion is required")
                .map(value -> requirePrice(value, "cachedInputPerMillion"));
        effectiveFrom = Objects.requireNonNull(effectiveFrom, "effectiveFrom is required");
        effectiveUntil = Objects.requireNonNull(effectiveUntil, "effectiveUntil is required");
        if (effectiveUntil.isPresent() && !effectiveUntil.get().isAfter(effectiveFrom)) {
            throw new IllegalArgumentException("effectiveUntil must be after effectiveFrom");
        }
    }

    public boolean appliesAt(Instant instant) {
        return !instant.isBefore(effectiveFrom) && effectiveUntil.map(until -> instant.isBefore(until)).orElse(true);
    }

    private static BigDecimal requirePrice(BigDecimal value, String name) {
        Objects.requireNonNull(value, name + " is required");
        if (value.signum() < 0) throw new IllegalArgumentException(name + " must not be negative");
        return value;
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(name + " is required");
        return value.trim();
    }
}
