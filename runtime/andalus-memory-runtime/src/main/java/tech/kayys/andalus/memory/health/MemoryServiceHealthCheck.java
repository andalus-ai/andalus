package tech.kayys.andalus.memory.health;

import io.quarkus.hibernate.reactive.panache.Panache;
import io.vertx.mutiny.redis.client.RedisAPI;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.health.HealthCheck;
import org.eclipse.microprofile.health.HealthCheckResponse;
import org.eclipse.microprofile.health.Liveness;
import org.eclipse.microprofile.health.Readiness;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import tech.kayys.andalus.health.api.HealthActivation;
import tech.kayys.andalus.health.api.HealthAggregationPolicy;
import tech.kayys.andalus.health.api.HealthComponentDescriptor;
import tech.kayys.andalus.health.api.HealthComponentId;
import tech.kayys.andalus.health.api.HealthObservation;
import tech.kayys.andalus.health.api.HealthObservationStatus;
import tech.kayys.andalus.health.api.HealthProbe;

@ApplicationScoped
public class MemoryServiceHealthCheck implements HealthProbe {

    private static final Duration PROBE_TIMEOUT = Duration.ofSeconds(2);
    private static final Duration OBSERVATION_TTL = Duration.ofSeconds(15);
    private static final String DATABASE_PROBE_FAILURE = "database_probe_failed";
    private static final String REDIS_PROBE_FAILURE = "redis_probe_failed";
    private static final String DEPENDENCY_PROBE_FAILURE = "dependency_probe_failed";
    private static final HealthComponentDescriptor DESCRIPTOR = new HealthComponentDescriptor(
            new HealthComponentId("andalus.memory:required-dependencies"),
            HealthActivation.ENABLED,
            HealthAggregationPolicy.REQUIRED);

    @Inject
    RedisAPI redisAPI;

    @Override
    public HealthComponentDescriptor descriptor() {
        return DESCRIPTOR;
    }

    /**
     * The Memory runtime is usable only when both configured backing services
     * can be reached. Keep this as one aggregate probe: registering the legacy
     * database and Redis checks separately as REQUIRED would double-count the
     * same dependencies and could produce contradictory host policy.
     */
    @Override
    public HealthObservation observe() {
        checkDatabase();
        checkRedis();
        Instant observedAt = Instant.now();
        return new HealthObservation(
                DESCRIPTOR.id(),
                HealthObservationStatus.UP,
                observedAt,
                observedAt.plus(OBSERVATION_TTL),
                "Memory database and Redis dependencies are available",
                Map.of("database", "UP", "redis", "UP"));
    }

    @Liveness
    public HealthCheck livenessCheck() {
        return () -> HealthCheckResponse.named("memory-service-liveness")
            .up()
            .build();
    }

    @Readiness
    public HealthCheck readinessCheck() {
        return () -> {
            try {
                checkDatabase();
                checkRedis();

                return HealthCheckResponse.named("memory-service-readiness")
                    .up()
                    .build();
            } catch (Exception e) {
                return HealthCheckResponse.named("memory-service-readiness")
                    .down()
                    .withData("reason", DEPENDENCY_PROBE_FAILURE)
                    .build();
            }
        };
    }

    @Readiness
    public HealthCheck databaseHealthCheck() {
        return () -> {
            try {
                checkDatabase();

                return HealthCheckResponse.named("database")
                    .up()
                    .build();
            } catch (Exception e) {
                return HealthCheckResponse.named("database")
                    .down()
                    .withData("reason", DATABASE_PROBE_FAILURE)
                    .build();
            }
        };
    }

    @Readiness
    public HealthCheck redisHealthCheck() {
        return () -> {
            try {
                checkRedis();

                return HealthCheckResponse.named("redis")
                    .up()
                    .build();
            } catch (Exception e) {
                return HealthCheckResponse.named("redis")
                    .down()
                    .withData("reason", REDIS_PROBE_FAILURE)
                    .build();
            }
        };
    }

    private void checkDatabase() {
        Panache.withTransaction(() ->
                Panache.getSession()
                    .onItem().transform(session -> Boolean.TRUE))
            .await().atMost(PROBE_TIMEOUT);
    }

    private void checkRedis() {
        redisAPI.ping(List.of("PONG"))
            .await().atMost(PROBE_TIMEOUT);
    }
}
