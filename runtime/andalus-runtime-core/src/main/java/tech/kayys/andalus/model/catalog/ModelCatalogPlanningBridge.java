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
    private final DefaultInferencePlanner planner;

    @Inject
    public ModelCatalogPlanningBridge(
            ModelCatalogManager catalogManager,
            DefaultInferencePlanner planner) {
        this(catalogManager, planner, true);
    }

    /** Non-CDI constructor retained for explicit library composition and tests. */
    public ModelCatalogPlanningBridge(ModelCatalogManager catalogManager) {
        this(catalogManager, null, true);
    }

    private ModelCatalogPlanningBridge(
            ModelCatalogManager catalogManager,
            DefaultInferencePlanner planner,
            boolean ignored) {
        this.catalogManager = Objects.requireNonNull(catalogManager, "catalogManager is required");
        this.planner = planner;
    }

    /** Refreshes sources and synchronizes the CDI-managed planner. */
    public CompletionStage<ModelCatalogManager.RefreshReport> refreshAndSynchronize() {
        return refreshAndSynchronize(requirePlanner());
    }

    /** Synchronizes the CDI-managed planner from the current snapshot without discovery. */
    public void synchronize() {
        synchronize(requirePlanner());
    }

    private DefaultInferencePlanner requirePlanner() {
        if (planner == null) {
            throw new IllegalStateException(
                    "No CDI-managed DefaultInferencePlanner is available; use explicit planner composition");
        }
        return planner;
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
