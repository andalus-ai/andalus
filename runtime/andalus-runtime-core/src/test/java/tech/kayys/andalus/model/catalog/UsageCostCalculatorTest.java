package tech.kayys.andalus.model.catalog;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class UsageCostCalculatorTest {
    private static final Instant NOW = Instant.parse("2026-11-29T00:00:00Z");

    @Test
    void calculatesInputOutputAndCachedInputWithoutDoubleCountingReasoning() {
        ModelPricingCatalog catalog = new ModelPricingCatalog();
        catalog.register(rate(Optional.empty(), "USD", "2", "8", Optional.of(new BigDecimal("0.5")),
                NOW, Optional.empty()));
        UsageCostCalculator calculator = new UsageCostCalculator(catalog);
        ModelUsage usage = new ModelUsage("provider-a", "model-a", Optional.empty(),
                1_000_000, 500_000, 200_000, 100_000,
                ModelUsage.Source.PROVIDER_REPORTED, NOW);

        UsageCostEstimate result = calculator.estimate(usage);

        assertEquals(UsageCostEstimate.Status.KNOWN, result.status());
        assertEquals("USD", result.currency().orElseThrow());
        // 800k * $2 + 200k * $0.5 + 500k * $8 = $5.7
        assertEquals(new BigDecimal("5.700000000000"), result.amount().orElseThrow());
    }

    @Test
    void doesNotInventPriceWhenExactRateIsMissing() {
        UsageCostCalculator calculator = new UsageCostCalculator(new ModelPricingCatalog());
        ModelUsage usage = usage(Optional.empty());

        UsageCostEstimate result = calculator.estimate(usage);

        assertEquals(UsageCostEstimate.Status.UNKNOWN_RATE, result.status());
        assertTrue(result.amount().isEmpty());
    }

    @Test
    void incompleteCachedInputPricingIsUnknownRatherThanAssumed() {
        ModelPricingCatalog catalog = new ModelPricingCatalog();
        catalog.register(rate(Optional.empty(), "USD", "2", "8", Optional.empty(), NOW, Optional.empty()));

        UsageCostEstimate result = new UsageCostCalculator(catalog).estimate(usage(Optional.empty()));

        assertEquals(UsageCostEstimate.Status.INCOMPLETE_RATE, result.status());
        assertTrue(result.amount().isEmpty());
    }

    @Test
    void pricingMustMatchExactRevisionAndEffectiveWindow() {
        ModelPricingCatalog catalog = new ModelPricingCatalog();
        catalog.register(rate(Optional.of("rev-1"), "USD", "1", "2", Optional.empty(),
                NOW, Optional.of(NOW.plusSeconds(60))));

        assertTrue(catalog.resolve("provider-a", "model-a", Optional.empty(), NOW).isEmpty());
        assertTrue(catalog.resolve("provider-a", "model-a", Optional.of("rev-2"), NOW).isEmpty());
        assertTrue(catalog.resolve("provider-a", "model-a", Optional.of("rev-1"), NOW.plusSeconds(60)).isEmpty());
        assertTrue(catalog.resolve("provider-a", "model-a", Optional.of("rev-1"), NOW).isPresent());
    }

    @Test
    void rejectsOverlappingEffectiveRatesButAllowsAdjacentRates() {
        ModelPricingCatalog catalog = new ModelPricingCatalog();
        catalog.register(rate(Optional.empty(), "USD", "1", "2", Optional.empty(),
                NOW, Optional.of(NOW.plusSeconds(60))));
        assertThrows(IllegalArgumentException.class, () -> catalog.register(
                rate(Optional.empty(), "USD", "3", "4", Optional.empty(),
                        NOW.plusSeconds(30), Optional.empty())));
        assertDoesNotThrow(() -> catalog.register(rate(Optional.empty(), "USD", "3", "4", Optional.empty(),
                NOW.plusSeconds(60), Optional.empty())));
    }

    @Test
    void validatesUsageSubsetsAndNonNegativeCounts() {
        assertThrows(IllegalArgumentException.class, () -> new ModelUsage(
                "provider-a", "model-a", Optional.empty(), 3, 2, 4, 0,
                ModelUsage.Source.PROVIDER_REPORTED, NOW));
        assertThrows(IllegalArgumentException.class, () -> new ModelUsage(
                "provider-a", "model-a", Optional.empty(), -1, 2, 0, 0,
                ModelUsage.Source.PROVIDER_REPORTED, NOW));
    }

    private static ModelUsage usage(Optional<String> revision) {
        return new ModelUsage("provider-a", "model-a", revision,
                1_000_000, 500_000, 200_000, 100_000,
                ModelUsage.Source.PROVIDER_REPORTED, NOW);
    }

    private static ModelPricingRate rate(Optional<String> revision, String currency,
            String input, String output, Optional<BigDecimal> cached,
            Instant from, Optional<Instant> until) {
        return new ModelPricingRate("provider-a", "model-a", revision, currency,
                new BigDecimal(input), new BigDecimal(output), cached, from, until);
    }
}
