package tech.kayys.andalus.inference.catalog;

import java.util.concurrent.CompletionStage;

/**
 * Optional source of explicit model descriptions for a runtime model catalog.
 *
 * <p>This SPI is deliberately separate from the agent-execution
 * {@code Provider} and inference invocation contracts. Implementations may
 * obtain declarations from provider APIs, operator configuration, or a
 * verified registry. A deployment is not required to install a source, and
 * existing providers are not required to implement model discovery.</p>
 *
 * <p>Each invocation returns one complete batch. Return an empty batch when
 * the source successfully confirms that it has no models; complete the stage
 * exceptionally when discovery is incomplete or unavailable. Do not return a
 * partial batch on failure. The runtime owns timeout, retry, freshness,
 * trust-policy, atomic publication, and last-known-good behavior.</p>
 *
 * <p>The source ID is a stable diagnostic identifier for this source, not a
 * provider ID and not a model identity. A source may describe models belonging
 * to multiple providers. Descriptor provider/model identity and provenance
 * remain explicit in each {@link ModelDescriptor}.</p>
 */
public interface ModelDescriptorSource {

    /** Stable, non-blank identifier used for diagnostics and source management. */
    String sourceId();

    /**
     * Loads a complete immutable description batch.
     *
     * @return a stage that completes with a batch or exceptionally on failure;
     *         implementations must not return {@code null}
     */
    CompletionStage<ModelDescriptorBatch> describeModels();
}
