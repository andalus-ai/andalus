package tech.kayys.andalus.execution;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

class InMemoryCheckpointStoreCacheRefsTest {

    @Test
    void replacesPreviousCacheReferenceSnapshot() {
        InMemoryCheckpointStore store = new InMemoryCheckpointStore();

        store.updateCacheRefs("execution-1", List.of("cache-a", "cache-b"));
        store.updateCacheRefs("execution-1", List.of("cache-c"));

        assertThat(store.loadCacheRefs("execution-1")).containsExactly("cache-c");
    }

    @Test
    void emptySnapshotClearsPreviouslyRecordedReferences() {
        InMemoryCheckpointStore store = new InMemoryCheckpointStore();

        store.updateCacheRefs("execution-1", List.of("cache-a"));
        store.updateCacheRefs("execution-1", List.of());

        assertThat(store.loadCacheRefs("execution-1")).isEmpty();
    }

    @Test
    void storedSnapshotDoesNotRetainCallerOwnedMutableList() {
        InMemoryCheckpointStore store = new InMemoryCheckpointStore();
        java.util.ArrayList<String> ids = new java.util.ArrayList<>(List.of("cache-a"));

        store.updateCacheRefs("execution-1", ids);
        ids.add("cache-b");

        assertThat(store.loadCacheRefs("execution-1")).containsExactly("cache-a");
    }
}
