package tech.kayys.andalus.inference.catalog;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * Provenance and freshness information for one immutable model metadata snapshot.
 */
public record ModelMetadataProvenance(
        ModelMetadataSource source,
        Instant observedAt,
        Optional<Instant> expiresAt,
        Optional<String> reference
) {
    public ModelMetadataProvenance {
        Objects.requireNonNull(source, "source is required");
        Objects.requireNonNull(observedAt, "observedAt is required");
        expiresAt = expiresAt == null ? Optional.empty() : expiresAt;
        reference = reference == null ? Optional.empty() : reference;
        expiresAt.ifPresent(expiry -> {
            if (expiry.isBefore(observedAt)) {
                throw new IllegalArgumentException("expiresAt must not precede observedAt");
            }
        });
        reference.ifPresent(value -> {
            if (value.isBlank()) {
                throw new IllegalArgumentException("reference must not be blank");
            }
        });
    }

    public static ModelMetadataProvenance observedFromProvider(Instant observedAt) {
        return new ModelMetadataProvenance(
                ModelMetadataSource.PROVIDER, observedAt, Optional.empty(), Optional.empty());
    }
}
