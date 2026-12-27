package tech.kayys.andalus.harness.memory;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class InMemoryMemoryStoreTest {

    @Test
    void globalQueryReturnsOnlyGlobalEntries() {
        InMemoryMemoryStore store = new InMemoryMemoryStore();
        MemoryEntry global = MemoryEntry.fact("shared global fact", MemoryScope.GLOBAL);
        MemoryEntry agent = MemoryEntry.fact("private agent fact", MemoryScope.AGENT);
        MemoryEntry session = MemoryEntry.fact("session fact", MemoryScope.SESSION);

        store.store(global);
        store.store(agent);
        store.store(session);

        MemoryQueryResult result = store.query(MemoryQuery.of("", MemoryScope.GLOBAL));

        assertThat(result.entries())
                .extracting(MemoryEntry::id)
                .containsExactly(global.id());
    }

    @Test
    void queryDoesNotTreatRequestedScopeAsWildcard() {
        InMemoryMemoryStore store = new InMemoryMemoryStore();
        MemoryEntry agent = MemoryEntry.fact("agent knowledge", MemoryScope.AGENT);
        MemoryEntry project = MemoryEntry.fact("project knowledge", MemoryScope.PROJECT);

        store.store(agent);
        store.store(project);

        MemoryQueryResult result = store.query(MemoryQuery.of("knowledge", MemoryScope.AGENT));

        assertThat(result.entries())
                .extracting(MemoryEntry::id)
                .containsExactly(agent.id());
    }

    @Test
    void queryHonorsLimitAfterScopeAndTextFiltering() {
        InMemoryMemoryStore store = new InMemoryMemoryStore();
        store.store(MemoryEntry.fact("matching first", MemoryScope.PROJECT));
        store.store(MemoryEntry.fact("matching second", MemoryScope.PROJECT));
        store.store(MemoryEntry.fact("different scope", MemoryScope.AGENT));

        MemoryQueryResult result = store.query(MemoryQuery.of("matching", MemoryScope.PROJECT, 1));

        assertThat(result.entries()).hasSize(1);
        assertThat(result.entries())
                .allSatisfy(entry -> assertThat(entry.scope()).isEqualTo(MemoryScope.PROJECT));
    }
}
