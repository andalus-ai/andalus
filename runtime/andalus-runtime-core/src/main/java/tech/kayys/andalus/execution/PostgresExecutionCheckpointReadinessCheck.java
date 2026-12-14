package tech.kayys.andalus.execution;

import io.quarkus.arc.properties.IfBuildProperty;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.health.HealthCheck;
import org.eclipse.microprofile.health.HealthCheckResponse;
import org.eclipse.microprofile.health.Readiness;

/**
 * Readiness for deployments that explicitly select PostgreSQL lifecycle checkpoints.
 *
 * <p>The probe verifies the required table/columns with a read-only query. It
 * never creates or repairs schema and does not expose SQL or connection details.</p>
 */
@Readiness
@ApplicationScoped
@IfBuildProperty(name = "andalus.execution.checkpoint-store", stringValue = "postgres")
public class PostgresExecutionCheckpointReadinessCheck implements HealthCheck {

    @Inject
    PostgresExecutionCheckpointValueStore store;

    @Override
    public HealthCheckResponse call() {
        return check(store);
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
