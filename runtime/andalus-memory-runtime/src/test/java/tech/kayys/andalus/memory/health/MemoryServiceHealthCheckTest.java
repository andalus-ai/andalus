package tech.kayys.andalus.memory.health;

import io.quarkus.hibernate.reactive.panache.Panache;
import io.smallrye.mutiny.Uni;
import io.vertx.mutiny.redis.client.RedisAPI;
import org.eclipse.microprofile.health.HealthCheckResponse;
import org.eclipse.microprofile.health.HealthCheckResponse.Status;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.util.List;
import java.util.function.Supplier;

import tech.kayys.andalus.health.api.HealthActivation;
import tech.kayys.andalus.health.api.HealthAggregationPolicy;
import tech.kayys.andalus.health.api.HealthObservationStatus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

class MemoryServiceHealthCheckTest {

    @Test
    void portableProbeIsOneRequiredAggregateForBothDependencies() {
        MemoryServiceHealthCheck healthCheck = healthCheck(mock(RedisAPI.class));

        assertThat(healthCheck.descriptor().id().value())
                .isEqualTo("andalus.memory:required-dependencies");
        assertThat(healthCheck.descriptor().activation()).isEqualTo(HealthActivation.ENABLED);
        assertThat(healthCheck.descriptor().aggregationPolicy())
                .isEqualTo(HealthAggregationPolicy.REQUIRED);
    }

    @Test
    void portableProbeReportsBothDependenciesOnlyAfterBothChecksSucceed() {
        RedisAPI redis = mock(RedisAPI.class);
        when(redis.ping(List.of("PONG")))
                .thenReturn(Uni.createFrom().item(mock(io.vertx.redis.client.Response.class)));
        MemoryServiceHealthCheck healthCheck = healthCheck(redis);

        try (MockedStatic<Panache> panache = mockStatic(Panache.class)) {
            panache.when(() -> Panache.withTransaction(anySupplier()))
                    .thenReturn(Uni.createFrom().item(Boolean.TRUE));

            var observation = healthCheck.observe();

            assertThat(observation.componentId().value())
                    .isEqualTo("andalus.memory:required-dependencies");
            assertThat(observation.status()).isEqualTo(HealthObservationStatus.UP);
            assertThat(observation.expiresAt()).isAfter(observation.observedAt());
            assertThat(observation.details())
                    .containsEntry("database", "UP")
                    .containsEntry("redis", "UP");
        }
    }

    @Test
    void livenessRemainsUpWithStableCheckName() {
        HealthCheckResponse response = healthCheck(mock(RedisAPI.class))
                .livenessCheck()
                .call();

        assertThat(response.getName()).isEqualTo("memory-service-liveness");
        assertThat(response.getStatus()).isEqualTo(Status.UP);
    }

    @Test
    void combinedReadinessUsesStableNameAndRedactedFailureReason() {
        MemoryServiceHealthCheck healthCheck = healthCheck(mock(RedisAPI.class));

        try (MockedStatic<Panache> panache = mockStatic(Panache.class)) {
            panache.when(() -> Panache.withTransaction(anySupplier()))
                    .thenReturn(Uni.createFrom().failure(
                            new IllegalStateException("jdbc://private-host/db credentials=secret")));

            HealthCheckResponse response = healthCheck.readinessCheck().call();

            assertThat(response.getName()).isEqualTo("memory-service-readiness");
            assertThat(response.getStatus()).isEqualTo(Status.DOWN);
            assertThat(response.getData().orElseThrow())
                    .containsEntry("reason", "dependency_probe_failed")
                    .doesNotContainKey("error");
        }
    }

    @Test
    void databaseFailureReturnsStableReasonWithoutExposingExceptionMessage() {
        MemoryServiceHealthCheck healthCheck = healthCheck(mock(RedisAPI.class));

        try (MockedStatic<Panache> panache = mockStatic(Panache.class)) {
            panache.when(() -> Panache.withTransaction(anySupplier()))
                    .thenReturn(Uni.createFrom().failure(
                            new IllegalStateException("jdbc://private-host/db credentials=secret")));

            HealthCheckResponse response = healthCheck.databaseHealthCheck().call();

            assertThat(response.getStatus()).isEqualTo(Status.DOWN);
            assertThat(response.getData().orElseThrow())
                    .containsEntry("reason", "database_probe_failed")
                    .doesNotContainKey("error");
        }
    }

    @Test
    void redisFailureReturnsStableReasonWithoutExposingExceptionMessage() {
        RedisAPI redis = mock(RedisAPI.class);
        when(redis.ping(List.of("PONG")))
                .thenReturn(Uni.createFrom().failure(
                        new IllegalStateException("redis://private-host:6379 password=secret")));

        HealthCheckResponse response = healthCheck(redis).redisHealthCheck().call();

        assertThat(response.getStatus()).isEqualTo(Status.DOWN);
        assertThat(response.getData().orElseThrow())
                .containsEntry("reason", "redis_probe_failed")
                .doesNotContainKey("error");
    }

    @Test
    void databaseTimeoutFailsReadinessWithStableReason() {
        MemoryServiceHealthCheck healthCheck = healthCheck(mock(RedisAPI.class));

        try (MockedStatic<Panache> panache = mockStatic(Panache.class)) {
            panache.when(() -> Panache.withTransaction(anySupplier()))
                    .thenReturn(Uni.createFrom().nothing());

            HealthCheckResponse response = healthCheck.databaseHealthCheck().call();

            assertThat(response.getStatus()).isEqualTo(Status.DOWN);
            assertThat(response.getData().orElseThrow())
                    .containsEntry("reason", "database_probe_failed");
        }
    }

    @Test
    void redisTimeoutFailsReadinessWithStableReason() {
        RedisAPI redis = mock(RedisAPI.class);
        when(redis.ping(List.of("PONG"))).thenReturn(Uni.createFrom().nothing());

        HealthCheckResponse response = healthCheck(redis).redisHealthCheck().call();

        assertThat(response.getStatus()).isEqualTo(Status.DOWN);
        assertThat(response.getData().orElseThrow())
                .containsEntry("reason", "redis_probe_failed");
    }

    @SuppressWarnings("unchecked")
    private static Supplier<Uni<Boolean>> anySupplier() {
        return any(Supplier.class);
    }

    private static MemoryServiceHealthCheck healthCheck(RedisAPI redis) {
        MemoryServiceHealthCheck healthCheck = new MemoryServiceHealthCheck();
        healthCheck.redisAPI = redis;
        return healthCheck;
    }
}
