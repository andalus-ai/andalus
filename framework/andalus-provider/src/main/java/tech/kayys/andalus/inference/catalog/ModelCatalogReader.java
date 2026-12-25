package tech.kayys.andalus.inference.catalog;

/**
 * Read-only application boundary for the currently published model metadata.
 *
 * <p>The Framework owns this portable contract and snapshot value. A Runtime
 * composition root implements it using its configured discovery sources,
 * refresh policy, trust policy and atomic publication lifecycle. Consumers
 * such as transport APIs depend on this interface rather than the runtime
 * catalog manager implementation.</p>
 *
 * <p>This view describes declared model metadata only. It is not a provider
 * inventory, readiness probe, authorization decision, or invocation handle.</p>
 */
@FunctionalInterface
public interface ModelCatalogReader {

    /** Returns the current immutable, atomically published metadata snapshot. */
    ModelCatalogSnapshot snapshot();
}
