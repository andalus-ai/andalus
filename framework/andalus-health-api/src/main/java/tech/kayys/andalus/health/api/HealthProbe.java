package tech.kayys.andalus.health.api;

/**
 * Synchronous, transport-neutral source of one health observation.
 *
 * <p>Implementations should perform bounded work and return safe diagnostic
 * metadata. Scheduling, timeouts, concurrency, activation and aggregation
 * are responsibilities of the hosting runtime.</p>
 */
public interface HealthProbe {

    HealthComponentDescriptor descriptor();

    HealthObservation observe() throws Exception;
}
