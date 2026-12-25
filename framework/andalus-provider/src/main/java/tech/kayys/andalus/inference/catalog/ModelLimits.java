package tech.kayys.andalus.inference.catalog;

/**
 * Explicitly declared token limits for a model. Unknown limits are represented
 * by an absent {@link ModelDescriptor#limits()} value, never by zero or defaults.
 */
public record ModelLimits(int contextTokens, int outputTokens) {
    public ModelLimits {
        if (contextTokens <= 0) {
            throw new IllegalArgumentException("contextTokens must be positive");
        }
        if (outputTokens <= 0) {
            throw new IllegalArgumentException("outputTokens must be positive");
        }
        if (outputTokens > contextTokens) {
            throw new IllegalArgumentException("outputTokens must not exceed contextTokens");
        }
    }
}
