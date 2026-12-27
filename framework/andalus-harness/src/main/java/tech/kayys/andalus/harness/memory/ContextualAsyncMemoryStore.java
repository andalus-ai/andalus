package tech.kayys.andalus.harness.memory;

import java.util.Optional;
import java.util.concurrent.CompletionStage;

/**
 * Security-aware asynchronous persistence contract for memory providers.
 *
 * <p>Implementations must apply the supplied execution identity at the
 * persistence/query boundary. Filtering results after a provider has returned
 * them is not sufficient for tenant isolation.</p>
 *
 * <p>Durable providers (SQL, document, vector, remote, or hybrid) should
 * implement this contract rather than relying on the unscoped
 * {@link AsyncMemoryStore} API. The context is mandatory for every operation,
 * including reads and deletes, so a memory identifier alone never grants
 * access to a record.</p>
 *
 * <p>Implementations must enforce tenant isolation, authorize the requested
 * scope and operation, and fail closed when the context is incomplete or
 * authorization cannot be established. Provider implementations should
 * translate the context into native partition predicates / row-level security
 * / namespace filters so unauthorized records are never fetched into the
 * application process.</p>
 *
 * <p>Implementations are also responsible for durable commit semantics,
 * idempotent retry behavior, bounded queries, and consistent delete/retention
 * behavior appropriate to their backing store.</p>
 */
public interface ContextualAsyncMemoryStore extends AsyncMemoryStore {

    /** Persists a memory under the supplied trusted execution identity. */
    CompletionStage<MemoryId> store(MemoryEntry entry, MemoryContext context);

    /** Retrieves a memory only when the supplied identity is authorized to read it. */
    CompletionStage<Optional<MemoryEntry>> get(MemoryId id, MemoryContext context);

    /** Deletes a memory only when the supplied identity is authorized to delete it. */
    CompletionStage<Void> delete(MemoryId id, MemoryContext context);

    /** Executes a bounded query constrained by the supplied identity and scope. */
    CompletionStage<MemoryQueryResult> query(MemoryQuery query, MemoryContext context);

    /**
     * Unscoped methods are deliberately unsupported for contextual providers.
     * Callers must supply an execution identity.
     */
    @Override
    default CompletionStage<MemoryId> store(MemoryEntry entry) {
        return failedUnscopedOperation();
    }

    @Override
    default CompletionStage<Optional<MemoryEntry>> get(MemoryId id) {
        return failedUnscopedOperation();
    }

    @Override
    default CompletionStage<Void> delete(MemoryId id) {
        return failedUnscopedOperation();
    }

    @Override
    default CompletionStage<MemoryQueryResult> query(MemoryQuery query) {
        return failedUnscopedOperation();
    }

    private static <T> CompletionStage<T> failedUnscopedOperation() {
        return java.util.concurrent.CompletableFuture.failedFuture(
                new SecurityException("Memory operation requires an explicit MemoryContext"));
    }
}
