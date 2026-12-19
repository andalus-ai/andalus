package tech.kayys.andalus.execution;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import io.quarkus.arc.properties.IfBuildProperty;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.health.HealthCheck;
import org.eclipse.microprofile.health.HealthCheckResponse;
import org.eclipse.microprofile.health.Readiness;

import tech.kayys.andalus.health.api.HealthActivation;
import tech.kayys.andalus.health.api.HealthAggregationPolicy;
import tech.kayys.andalus.health.api.HealthComponentDescriptor;
import tech.kayys.andalus.health.api.HealthComponentId;
import tech.kayys.andalus.health.api.HealthObservation;
import tech.kayys.andalus.health.api.HealthObservationStatus;
import tech.kayys.andalus.health.api.HealthProbe;

/**
 * Readiness for deployments that explicitly select PostgreSQL lifecycle checkpoints.
 *
 * <p>The probe verifies the required table/columns with a read-only query. It
 * never creates or repairs schema and does not expose SQL or connection details.</p>
 */
@Readiness
@ApplicationScoped
@IfBuildProperty(name = "andalus.execution.checkpoint-store", stringValue = "postgres")
public class PostgresExecutionCheckpointReadinessCheck implements HealthCheck, HealthProbe {

    private static final HealthComponentDescriptor DESCRIPTOR = new HealthComponentDescriptor(
            new HealthComponentId("andalus.runtime:execution-checkpoint-store"),
            HealthActivation.ENABLED,
            HealthAggregationPolicy.REQUIRED);
    private static final Duration OBSERVATION_TTL = Duration.ofSeconds(15);

    @Inject
    PostgresExecutionCheckpointValueStore store;

    @Override
    public HealthCheckResponse call() {
        return check(store);
    }

    @Override
    public HealthComponentDescriptor descriptor() {
        return DESCRIPTOR;
    }

    /**
     * Publishes the same schema check through the portable readiness contract.
     * The explicit build property makes this component required in this profile.
     */
    @Override
    public HealthObservation observe() {
        HealthCheckResponse response = check(store);
        Instant observedAt = Instant.now();
        boolean available = response.getStatus() == HealthCheckResponse.Status.UP;
        return new HealthObservation(
                DESCRIPTOR.id(),
                available ? HealthObservationStatus.UP : HealthObservationStatus.DOWN,
                observedAt,
                observedAt.plus(OBSERVATION_TTL),
                available
                        ? "PostgreSQL execution checkpoint schema is available"
                        : "PostgreSQL execution checkpoint schema is unavailable",
                Map.of(
                        "backend", "postgres",
                        "schema", available ? "available" : "unavailable"));
    }

    HealthCheckResponse check(PostgresExecutionCheckpointValueStore checkpointStore) {
        if (checkpointStore == null) {
            return unavailable("checkpoint-store-not-configured");
        }
        try {
            checkpointStore.verifySchema();
            return HealthCheckResponse.named("execution-checkpoint-store")
                    .up()
                    .withData("backend", "postgres")
                    .withData("schema", "available")
                    .build();
        } catch (RuntimeException exception) {
            return unavailable("schema-or-database-unavailable");
        }
    }

    private HealthCheckResponse unavailable(String reason) {
        return HealthCheckResponse.named("execution-checkpoint-store")
                .down()
                .withData("backend", "postgres")
                .withData("reason", reason)
                .build();
    }
}
