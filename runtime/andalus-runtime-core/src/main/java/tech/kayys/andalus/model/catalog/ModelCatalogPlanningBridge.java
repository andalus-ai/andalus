package tech.kayys.andalus.model.catalog;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import tech.kayys.andalus.harness.inference.planning.DefaultInferencePlanner;

import java.util.Objects;
import java.util.concurrent.CompletionStage;

/**
 * Explicit lifecycle bridge from the runtime model catalog to the existing
 * Framework inference planner.
 *
 * <p>The host controls when discovery is refreshed and supplies the planner
 * instance it owns. Catalog refresh and planner population replacement are
 * sequenced so planning never sees a partially updated candidate population.</p>
 */
@ApplicationScoped
public class ModelCatalogPlanningBridge {

    private final ModelCatalogManager catalogManager;

    @Inject
    public ModelCatalogPlanningBridge(ModelCatalogManager catalogManager) {
        this.catalogManager = Objects.requireNonNull(catalogManager, "catalogManager is required");
    }

    /**
     * Refreshes descriptor sources, then atomically replaces planner candidates
     * from the manager's published snapshot. If a source fails, the manager's
     * last-known-good snapshot is still projected.
     */
    public CompletionStage<ModelCatalogManager.RefreshReport> refreshAndSynchronize(
            DefaultInferencePlanner planner) {
        Objects.requireNonNull(planner, "planner is required");
        return catalogManager.refresh().thenApply(report -> {
            synchronize(planner);
            return report;
        });
    }

    /**
     * Replaces planner candidates from the current snapshot without triggering
     * discovery. Useful during host startup or after restoring a planner.
     */
    public void synchronize(DefaultInferencePlanner planner) {
        Objects.requireNonNull(planner, "planner is required");
        planner.replaceCandidates(ModelCatalogCandidateFactory.fromSnapshot(catalogManager.snapshot()));
    }
}
