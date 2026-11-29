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
 * <p>CDI composition injects the application-scoped default planner (which an
 * application may replace) and the catalog manager. The host controls when
 * discovery is refreshed. Explicit planner overloads remain available for
 * embedded and test composition. Catalog refresh and candidate replacement
 * are sequenced so planning never sees a partially updated population.</p>
 */
@ApplicationScoped
public class ModelCatalogPlanningBridge {

    private final ModelCatalogManager catalogManager;
    private final DefaultInferencePlanner planner;

    @Inject
    public ModelCatalogPlanningBridge(
            ModelCatalogManager catalogManager,
            DefaultInferencePlanner planner) {
        this.catalogManager = Objects.requireNonNull(catalogManager, "catalogManager is required");
        this.planner = Objects.requireNonNull(planner, "planner is required");
    }

    /** Non-CDI constructor retained for explicit library composition and tests. */
    public ModelCatalogPlanningBridge(ModelCatalogManager catalogManager) {
        this.catalogManager = Objects.requireNonNull(catalogManager, "catalogManager is required");
        this.planner = null;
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
