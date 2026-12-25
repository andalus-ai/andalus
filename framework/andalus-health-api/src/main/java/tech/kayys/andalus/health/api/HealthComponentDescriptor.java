package tech.kayys.andalus.health.api;

import java.util.Objects;

/**
 * Stable metadata and host policy for a health component.
 *
 * @param id stable namespaced component identity
 * @param activation whether the component is active in the selected host profile
 * @param aggregationPolicy how an active component contributes to readiness
 */
public record HealthComponentDescriptor(
        HealthComponentId id,
        HealthActivation activation,
        HealthAggregationPolicy aggregationPolicy) {

    public HealthComponentDescriptor {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(activation, "activation");
        Objects.requireNonNull(aggregationPolicy, "aggregationPolicy");
    }
}
