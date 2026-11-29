package tech.kayys.andalus.model.catalog;

import io.quarkus.arc.DefaultBean;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import tech.kayys.andalus.harness.inference.health.ProviderHealthPolicy;
import tech.kayys.andalus.harness.inference.planning.DefaultInferencePlanner;
import tech.kayys.andalus.harness.inference.planning.DeploymentMode;
import tech.kayys.andalus.harness.inference.planning.PlanningStrategy;

import java.util.List;

/**
 * Supplies the runtime's default inference planner while allowing an application
 * to replace it with a configured planner bean.
 */
@ApplicationScoped
public class InferencePlannerProducer {

    @Produces
    @ApplicationScoped
    @DefaultBean
    DefaultInferencePlanner defaultInferencePlanner(
            ProviderHealthManager healthManager,
            @ConfigProperty(name = "andalus.inference.provider-health-policy", defaultValue = "DISABLED")
            ProviderHealthPolicy healthPolicy) {
        return new DefaultInferencePlanner(
                List.of(),
                PlanningStrategy.DIRECT,
                DeploymentMode.HYBRID,
                healthManager::snapshot,
                healthPolicy);
    }
}
