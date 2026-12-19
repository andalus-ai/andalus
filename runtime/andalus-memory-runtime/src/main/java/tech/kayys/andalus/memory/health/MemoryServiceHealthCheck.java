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
import java.util.List;

@ApplicationScoped
public class MemoryServiceHealthCheck {

    private static final Duration PROBE_TIMEOUT = Duration.ofSeconds(2);
    private static final String DATABASE_PROBE_FAILURE = "database_probe_failed";
    private static final String REDIS_PROBE_FAILURE = "redis_probe_failed";
    private static final String DEPENDENCY_PROBE_FAILURE = "dependency_probe_failed";

    @Inject
    RedisAPI redisAPI;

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
