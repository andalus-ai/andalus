package tech.kayys.andalus.harness.memory;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-process memory store intended for tests and explicitly ephemeral deployments.
 *
 * <p>Queries are scope-exact: GLOBAL means GLOBAL entries only, not a wildcard
 * over every scope. Durable and multi-tenant deployments must use a provider
 * that enforces identity and authorization at the storage boundary.</p>
 */
public class InMemoryMemoryStore implements MemoryStore {

    private final Map<MemoryId, MemoryEntry> entries = new ConcurrentHashMap<>();

    @Override
    public MemoryId store(MemoryEntry entry) {
        Objects.requireNonNull(entry, "entry");
        entries.put(entry.id(), entry);
        return entry.id();
    }

    @Override
    public Optional<MemoryEntry> get(MemoryId id) {
        Objects.requireNonNull(id, "id");
        return Optional.ofNullable(entries.get(id));
    }

    @Override
    public void delete(MemoryId id) {
        Objects.requireNonNull(id, "id");
        entries.remove(id);
    }

    @Override
    public MemoryQueryResult query(MemoryQuery query) {
        Objects.requireNonNull(query, "query");
        String normalizedQuery = query.query().toLowerCase(Locale.ROOT);

        List<MemoryEntry> matched = entries.values().stream()
                .filter(entry -> entry.scope() == query.scope())
                .filter(entry -> normalizedQuery.isBlank()
                        || entry.content().toLowerCase(Locale.ROOT).contains(normalizedQuery))
                .sorted(Comparator
                        .comparing((MemoryEntry entry) -> entry.metadata().createdAt())
                        .reversed()
                        .thenComparing(entry -> entry.id().toString()))
                .limit(query.limit())
                .toList();

        return new MemoryQueryResult(matched, Map.of("totalMatched", matched.size()));
    }
}
