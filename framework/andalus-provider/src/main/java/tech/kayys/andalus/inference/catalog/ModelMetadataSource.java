package tech.kayys.andalus.inference.catalog;

/**
 * Identifies who asserted a model metadata value.
 *
 * <p>This is provenance, not a trust ranking. Deployments decide which sources
 * are acceptable for a particular routing constraint.</p>
 */
public enum ModelMetadataSource {
    PROVIDER,
    OPERATOR,
    VERIFIED_REGISTRY
}
