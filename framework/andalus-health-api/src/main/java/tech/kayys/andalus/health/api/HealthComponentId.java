package tech.kayys.andalus.health.api;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Stable, namespaced identity for one health component.
 *
 * <p>Identity is configuration/API data. It must not be derived from a Java
 * class name, CDI bean name, endpoint URL, tenant secret or display label.</p>
 *
 * @param value lowercase {@code namespace:component} identifier
 */
public record HealthComponentId(String value) {

    private static final Pattern FORMAT =
            Pattern.compile("[a-z][a-z0-9]*(?:[.-][a-z0-9]+)*:[a-z][a-z0-9]*(?:[.-][a-z0-9]+)*");

    public HealthComponentId {
        Objects.requireNonNull(value, "value");
        if (!FORMAT.matcher(value).matches()) {
            throw new IllegalArgumentException(
                    "Health component ID must use lowercase namespace:component format: " + value);
        }
    }

    @Override
    public String toString() {
        return value;
    }
}
