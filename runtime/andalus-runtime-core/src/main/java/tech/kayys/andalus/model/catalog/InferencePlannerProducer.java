package tech.kayys.andalus.model.catalog;

import io.quarkus.arc.DefaultBean;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;
import tech.kayys.andalus.harness.inference.planning.DefaultInferencePlanner;

/**
 * Supplies the runtime's default inference planner while allowing an application
 * to replace it with a configured planner bean.
 */
@ApplicationScoped
public class InferencePlannerProducer {

    @Produces
    @ApplicationScoped
    @DefaultBean
    DefaultInferencePlanner defaultInferencePlanner() {
        return new DefaultInferencePlanner();
    }
}
