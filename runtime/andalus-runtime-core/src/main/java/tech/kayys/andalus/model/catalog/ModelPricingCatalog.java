package tech.kayys.andalus.model.catalog;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Exact-identity, effective-dated pricing catalog.
 *
 * <p>Registration rejects overlapping intervals for the same provider,
 * model, and revision. An unversioned lookup never falls back to a revision-
 * specific rate, or vice versa.</p>
 */
public final class ModelPricingCatalog {
    private final ConcurrentMap<Key, List<ModelPricingRate>> rates = new ConcurrentHashMap<>();

    public void register(ModelPricingRate rate) {
        Objects.requireNonNull(rate, "rate is required");
        Key key = Key.of(rate);
        rates.compute(key, (ignored, current) -> {
            List<ModelPricingRate> next = new ArrayList<>(current == null ? List.of() : current);
            for (ModelPricingRate existing : next) {
                if (overlaps(existing, rate)) {
                    throw new IllegalArgumentException("pricing effective intervals overlap for exact model identity");
                }
            }
            next.add(rate);
            next.sort(Comparator.comparing(ModelPricingRate::effectiveFrom));
            return List.copyOf(next);
        });
    }

    public Optional<ModelPricingRate> resolve(
            String providerId, String modelId, Optional<String> modelRevision, Instant at) {
        Objects.requireNonNull(modelRevision, "modelRevision is required");
        Objects.requireNonNull(at, "at is required");
        Key key = new Key(requireText(providerId), requireText(modelId),
                modelRevision.map(ModelPricingCatalog::requireText));
        return rates.getOrDefault(key, List.of()).stream()
                .filter(rate -> rate.appliesAt(at))
                .findFirst();
    }

    public int rateCount() {
        return rates.values().stream().mapToInt(List::size).sum();
    }

    private static boolean overlaps(ModelPricingRate left, ModelPricingRate right) {
        Instant leftEnd = left.effectiveUntil().orElse(Instant.MAX);
        Instant rightEnd = right.effectiveUntil().orElse(Instant.MAX);
        return left.effectiveFrom().isBefore(rightEnd) && right.effectiveFrom().isBefore(leftEnd);
    }

    private static String requireText(String value) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException("identity fields are required");
        return value.trim();
    }

    private record Key(String providerId, String modelId, Optional<String> revision) {
        private static Key of(ModelPricingRate rate) {
            return new Key(rate.providerId(), rate.modelId(), rate.modelRevision());
        }
    }
}
