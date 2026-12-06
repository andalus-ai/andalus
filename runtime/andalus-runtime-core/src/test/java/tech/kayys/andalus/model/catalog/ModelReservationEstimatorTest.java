package tech.kayys.andalus.model.catalog;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.OptionalLong;

import static org.junit.jupiter.api.Assertions.*;

class ModelReservationEstimatorTest {
    private static final Instant NOW = Instant.parse("2026-12-01T00:00:00Z");

    @Test
    void reservesInputAndOutputCeilingsAtExactEffectiveRate() {
        ModelPricingCatalog catalog = new ModelPricingCatalog();
        catalog.register(rate(Optional.empty(), "2", "8", Optional.empty(), NOW, Optional.empty()));

        ModelReservationEstimator.Estimate result = estimator(catalog).estimate(request(
                Optional.empty(), OptionalLong.of(1_000_000), OptionalLong.empty(), OptionalLong.of(500_000)));

        assertEquals(ModelReservationEstimator.Status.KNOWN, result.status());
        assertEquals("USD", result.currency().orElseThrow());
        assertEquals(new BigDecimal("6.000000000000"), result.amount().orElseThrow());
        assertEquals(Optional.of(NOW), result.pricingEffectiveFrom());
        assertEquals("OPERATOR_CONFIGURED", result.pricingSource());
        assertEquals(Optional.of(new BigDecimal("2")), result.inputRatePerMillion());
        assertEquals(Optional.of(new BigDecimal("8")), result.outputRatePerMillion());
    }

    @Test
    void usesWorstCaseCachedEndpointWhenCachedTokenCeilingIsKnown() {
        ModelPricingCatalog catalog = new ModelPricingCatalog();
        catalog.register(rate(Optional.empty(), "2", "8", Optional.of(new BigDecimal("5")),
                NOW, Optional.empty()));

        ModelReservationEstimator.Estimate result = estimator(catalog).estimate(request(
                Optional.empty(), OptionalLong.of(1_000_000), OptionalLong.of(400_000), OptionalLong.of(0)));

        // Worst case is 600k uncached at 2 plus 400k cached at 5.
        assertEquals(new BigDecimal("3.200000000000"), result.amount().orElseThrow());
    }

    @Test
    void choosesUncachedEndpointWhenCachedRateIsCheaper() {
        ModelPricingCatalog catalog = new ModelPricingCatalog();
        catalog.register(rate(Optional.empty(), "2", "8", Optional.of(new BigDecimal("0.5")),
                NOW, Optional.empty()));

        ModelReservationEstimator.Estimate result = estimator(catalog).estimate(request(
                Optional.empty(), OptionalLong.of(1_000_000), OptionalLong.of(800_000), OptionalLong.of(0)));

        // Actual cached count can be zero; do not assume all allowed cache tokens occur.
        assertEquals(new BigDecimal("2.000000000000"), result.amount().orElseThrow());
    }

    @Test
    void usesMaximumInputRateWhenCachedTokenCountIsUnknown() {
        ModelPricingCatalog catalog = new ModelPricingCatalog();
        catalog.register(rate(Optional.empty(), "2", "8", Optional.of(new BigDecimal("5")),
                NOW, Optional.empty()));

        ModelReservationEstimator.Estimate result = estimator(catalog).estimate(request(
                Optional.empty(), OptionalLong.of(1_000_000), OptionalLong.empty(), OptionalLong.of(0)));

        assertEquals(new BigDecimal("5.000000000000"), result.amount().orElseThrow());
    }

    @Test
    void failsClosedWhenCachedTokensMayOccurButCachedRateIsMissing() {
        ModelPricingCatalog catalog = new ModelPricingCatalog();
        catalog.register(rate(Optional.empty(), "2", "8", Optional.empty(), NOW, Optional.empty()));

        ModelReservationEstimator.Estimate unknownCached = estimator(catalog).estimate(request(
                Optional.empty(), OptionalLong.of(1_000_000), OptionalLong.empty(), OptionalLong.of(0)));
        ModelReservationEstimator.Estimate positiveCached = estimator(catalog).estimate(request(
                Optional.empty(), OptionalLong.of(1_000_000), OptionalLong.of(1), OptionalLong.of(0)));

        assertEquals(ModelReservationEstimator.Status.INCOMPLETE_RATE, unknownCached.status());
        assertEquals(ModelReservationEstimator.Status.INCOMPLETE_RATE, positiveCached.status());
        assertTrue(unknownCached.amount().isEmpty());
        assertTrue(positiveCached.amount().isEmpty());
    }

    @Test
    void failsClosedWhenEitherTokenCeilingIsUnknown() {
        ModelPricingCatalog catalog = new ModelPricingCatalog();
        catalog.register(rate(Optional.empty(), "2", "8", Optional.empty(), NOW, Optional.empty()));

        ModelReservationEstimator.Estimate result = estimator(catalog).estimate(request(
                Optional.empty(), OptionalLong.empty(), OptionalLong.of(0), OptionalLong.of(10)));

        assertEquals(ModelReservationEstimator.Status.UNKNOWN_TOKEN_BOUND, result.status());
        assertTrue(result.amount().isEmpty());
    }

    @Test
    void requiresExactRevisionAndEffectivePricingWindow() {
        ModelPricingCatalog catalog = new ModelPricingCatalog();
        catalog.register(rate(Optional.of("rev-1"), "2", "8", Optional.empty(),
                NOW, Optional.of(NOW.plusSeconds(60))));

        ModelReservationEstimator.Estimate missingRevision = estimator(catalog).estimate(request(
                Optional.empty(), OptionalLong.of(10), OptionalLong.of(0), OptionalLong.of(10)));
        ModelReservationEstimator.Estimate wrongRevision = estimator(catalog).estimate(request(
                Optional.of("rev-2"), OptionalLong.of(10), OptionalLong.of(0), OptionalLong.of(10)));
        ModelReservationEstimator.Estimate expired = estimator(catalog).estimate(new ModelReservationEstimator.Request(
                "provider-a", "model-a", Optional.of("rev-1"),
                OptionalLong.of(10), OptionalLong.of(0), OptionalLong.of(10), NOW.plusSeconds(60)));

        assertEquals(ModelReservationEstimator.Status.UNKNOWN_RATE, missingRevision.status());
        assertEquals(ModelReservationEstimator.Status.UNKNOWN_RATE, wrongRevision.status());
        assertEquals(ModelReservationEstimator.Status.UNKNOWN_RATE, expired.status());
    }


    @Test
    void roundsPositiveFractionalReservationAmountsUpRatherThanUnderReserving() {
        ModelPricingCatalog catalog = new ModelPricingCatalog();
        catalog.register(rate(Optional.empty(), "0.000000000001", "0", Optional.empty(),
                NOW, Optional.empty()));

        ModelReservationEstimator.Estimate result = estimator(catalog).estimate(request(
                Optional.empty(), OptionalLong.of(1), OptionalLong.of(0), OptionalLong.of(0)));

        assertEquals(new BigDecimal("0.000000000001"), result.amount().orElseThrow());
    }

    @Test
    void rejectsNegativeAndInconsistentTokenCeilings() {
        assertThrows(IllegalArgumentException.class, () -> request(Optional.empty(),
                OptionalLong.of(-1), OptionalLong.of(0), OptionalLong.of(1)));
        assertThrows(IllegalArgumentException.class, () -> request(Optional.empty(),
                OptionalLong.of(10), OptionalLong.of(11), OptionalLong.of(1)));
    }

    private static ModelReservationEstimator estimator(ModelPricingCatalog catalog) {
        return new ModelReservationEstimator(catalog);
    }

    private static ModelReservationEstimator.Request request(Optional<String> revision,
            OptionalLong input, OptionalLong cached, OptionalLong output) {
        return new ModelReservationEstimator.Request(
                "provider-a", "model-a", revision, input, cached, output, NOW);
    }

    private static ModelPricingRate rate(Optional<String> revision, String input, String output,
            Optional<BigDecimal> cached, Instant from, Optional<Instant> until) {
        return new ModelPricingRate("provider-a", "model-a", revision, "USD",
                new BigDecimal(input), new BigDecimal(output), cached, from, until);
    }
}
