package tech.kayys.andalus.model.catalog;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.Optional;

/** A cost result that explicitly represents unavailable or incomplete pricing. */
public record UsageCostEstimate(
        Status status,
        Optional<String> currency,
        Optional<BigDecimal> amount,
        String reason) {

    public UsageCostEstimate {
        status = Objects.requireNonNull(status, "status is required");
        currency = Objects.requireNonNull(currency, "currency is required");
        amount = Objects.requireNonNull(amount, "amount is required");
        reason = reason == null ? "" : reason;
        if (status == Status.KNOWN && (currency.isEmpty() || amount.isEmpty())) {
            throw new IllegalArgumentException("known cost requires currency and amount");
        }
        if (status != Status.KNOWN && amount.isPresent()) {
            throw new IllegalArgumentException("unknown cost must not carry a numeric amount");
        }
    }

    public enum Status {
        KNOWN,
        UNKNOWN_RATE,
        INCOMPLETE_RATE
    }

    public static UsageCostEstimate unknown(Status status, String reason) {
        if (status == Status.KNOWN) throw new IllegalArgumentException("status must be unknown");
        return new UsageCostEstimate(status, Optional.empty(), Optional.empty(), reason);
    }
}
