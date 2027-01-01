package tech.kayys.andalus.execution.event;

import io.quarkus.arc.properties.IfBuildProperty;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.health.HealthCheck;
import org.eclipse.microprofile.health.HealthCheckResponse;
import org.eclipse.microprofile.health.Readiness;

/** Readiness gate for an explicitly selected PostgreSQL execution event ledger. */
@Readiness
@ApplicationScoped
@IfBuildProperty(name = "andalus.execution.event-ledger", stringValue = "postgres")
public class PostgresEventLedgerReadinessCheck implements HealthCheck {

    @Inject
    PostgresEventLedger eventLedger;

    @Override
    public HealthCheckResponse call() {
        try {
            eventLedger.verifySchema();
            return HealthCheckResponse.named("execution-event-ledger")
                    .up()
                    .withData("backend", "postgres")
                    .withData("schema", "available")
                    .build();
        } catch (RuntimeException exception) {
            return HealthCheckResponse.named("execution-event-ledger")
                    .down()
                    .withData("backend", "postgres")
                    .withData("reason", "schema-or-database-unavailable")
                    .build();
        }
    }
}
