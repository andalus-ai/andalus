package tech.kayys.andalus.execution;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import tech.kayys.andalus.agent.AgentContext;
import tech.kayys.andalus.execution.cache.ExecutionCache;
import tech.kayys.andalus.execution.cache.ExecutionCacheEntry;

/**
 * Default in-memory implementation of {@link CheckpointStore}.
 *
 * <p>In addition to storing {@link AgentContext} snapshots, this implementation
 * records which {@link ExecutionCacheEntry} IDs were live at checkpoint time.
 * This allows a resumed execution to restore or warm the cache from a known-good
 * point rather than re-executing every tool call from scratch.</p>
 */
@ApplicationScoped
public class InMemoryCheckpointStore implements CheckpointStore {

    /** Primary checkpoint store: executionId → ordered list of contexts */
    private final Map<String, List<AgentContext>> store = new ConcurrentHashMap<>();

    /**
     * Cache references recorded alongside each checkpoint.
     * Key: executionId → list of cache entry IDs at that checkpoint.
     */
    private final Map<String, List<String>> cacheRefs = new ConcurrentHashMap<>();

    /** Optional cache — used to populate {@code cacheRefs} on save. */
    @Inject
    Instance<ExecutionCache> executionCacheInstances;

    @Override
    public void save(String executionId, AgentContext context) {
        store.computeIfAbsent(executionId, k -> new CopyOnWriteArrayList<>()).add(context);

        // Record the complete cache snapshot, including an empty snapshot. Leaving
        // an older non-empty value here would resurrect cache entries that were not
        // present at this checkpoint.
        ExecutionCache cache = resolveCache();
        if (cache != null) {
            List<String> entryIds = cache.listByExecution(executionId)
                    .stream()
                    .map(ExecutionCacheEntry::cacheId)
                    .toList();
            updateCacheRefs(executionId, entryIds);
        }
    }

    @Override
    public Optional<AgentContext> load(String executionId) {
        List<AgentContext> history = store.get(executionId);
        if (history != null && !history.isEmpty()) {
            return Optional.of(history.get(history.size() - 1));
        }
        return Optional.empty();
    }

    @Override
    public List<AgentContext> history(String executionId) {
        List<AgentContext> history = store.get(executionId);
        return history != null ? new ArrayList<>(history) : Collections.emptyList();
    }

    @Override
    public void delete(String executionId) {
        store.remove(executionId);
        cacheRefs.remove(executionId);
    }

    /**
     * Replaces the cache-reference snapshot for an execution.
     * Package-private to keep the compatibility store's public API unchanged.
     */
    void updateCacheRefs(String executionId, List<String> entryIds) {
        cacheRefs.put(executionId, List.copyOf(entryIds));
    }

    /**
     * Returns the cache entry IDs that were recorded at the last checkpoint for
     * the given execution. Used during resume to warm the cache.
     */
    public List<String> loadCacheRefs(String executionId) {
        return cacheRefs.getOrDefault(executionId, Collections.emptyList());
    }

    private ExecutionCache resolveCache() {
        if (executionCacheInstances == null || executionCacheInstances.isUnsatisfied()) {
            return null;
        }
        return executionCacheInstances.get();
    }
}
