package tech.kayys.andalus.execution.event;

import io.quarkus.arc.properties.UnlessBuildProperty;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Logger;
import java.util.stream.Collectors;

/**
 * Application-scoped, thread-safe in-memory event ledger.
 *
 * <p>Tenant-aware operations are isolated by the composite tenant/execution
 * key. Legacy operations use a reserved namespace and can never appear in a
 * tenant-scoped query. This implementation is process-local and non-durable;
 * it is intended for development and tests, not crash-safe audit history.</p>
 */
@ApplicationScoped
@UnlessBuildProperty(name = "andalus.execution.event-ledger", stringValue = "postgres")
public class InMemoryEventLedger implements EventLedger {

    private static final Logger LOGGER = Logger.getLogger(InMemoryEventLedger.class.getName());

    private record ExecutionKey(String tenantId, String executionId) { }

    private final Map<ExecutionKey, CopyOnWriteArrayList<ExecutionEvent>> store = new ConcurrentHashMap<>();
    private final Map<ExecutionKey, ExecutionMetrics> metricsStore = new ConcurrentHashMap<>();

    @Override
    public void record(ExecutionEvent event) {
        if (event == null) return;
        requireExecutionId(event.executionId());
        recordInternal(new ExecutionKey(LEGACY_TENANT_ID, event.executionId()), event);
    }

    @Override
    public void record(String tenantId, ExecutionEvent event) {
        requireTenantId(tenantId);
        if (event == null) return;
        requireExecutionId(event.executionId());
        recordInternal(new ExecutionKey(tenantId, event.executionId()), event);
    }

    private void recordInternal(ExecutionKey key, ExecutionEvent event) {
        store.computeIfAbsent(key, ignored -> new CopyOnWriteArrayList<>()).add(event);
        updateMetrics(key, event);
        LOGGER.fine(() -> String.format("[%s/%s] EVENT %-35s actor=%-20s seq=%d",
                key.tenantId(), key.executionId(), event.type(), event.actor(), event.sequence()));
    }

    @Override
    public List<ExecutionEvent> events(String executionId) {
        return eventsInternal(new ExecutionKey(LEGACY_TENANT_ID, requireExecutionId(executionId)), true);
    }

    @Override
    public List<ExecutionEvent> events(String tenantId, String executionId) {
        return eventsInternal(key(tenantId, executionId), false);
    }

    private List<ExecutionEvent> eventsInternal(ExecutionKey key, boolean legacySequenceOrdering) {
        List<ExecutionEvent> raw = store.get(key);
        if (raw == null) return List.of();
        var events = raw.stream();
        if (legacySequenceOrdering) {
            events = events.sorted((a, b) -> Long.compare(a.sequence(), b.sequence()));
        }
        return events.collect(Collectors.toUnmodifiableList());
    }

    @Override
    public ExecutionEventPage page(String tenantId, String executionId, String cursor, int limit) {
        requireTenantId(tenantId);
        requireExecutionId(executionId);
        EventLedger.requirePageSize(limit);
        return pageInternal(key(tenantId, executionId), cursor, limit);
    }

    private ExecutionEventPage pageInternal(ExecutionKey key, String cursor, int limit) {
        EventLedger.requirePageSize(limit);
        long offset = cursor == null ? 0L : ExecutionEventCursor.decode(cursor);
        List<ExecutionEvent> raw = store.get(key);
        List<ExecutionEvent> snapshot = raw == null ? List.of() : List.copyOf(raw);
        if (offset > snapshot.size()) {
            throw new IllegalArgumentException("Execution-history cursor is beyond the current append position");
        }
        int start = Math.toIntExact(offset);
        int end = (int) Math.min(snapshot.size(), (long) start + limit);
        List<ExecutionEvent> events = List.copyOf(snapshot.subList(start, end));
        boolean hasMore = end < snapshot.size();
        return new ExecutionEventPage(events, hasMore ? ExecutionEventCursor.encode(end) : null);
    }

    @Override
    public List<ExecutionEvent> events(String executionId, ExecutionEventType type) {
        return eventsInternal(new ExecutionKey(LEGACY_TENANT_ID, requireExecutionId(executionId)), true).stream()
                .filter(event -> event.type() == type).collect(Collectors.toUnmodifiableList());
    }

    @Override
    public List<ExecutionEvent> events(String tenantId, String executionId, ExecutionEventType type) {
        return eventsInternal(key(tenantId, executionId), false).stream()
                .filter(event -> event.type() == type).collect(Collectors.toUnmodifiableList());
    }

    @Override
    public Optional<ExecutionMetrics> metrics(String executionId) {
        return Optional.ofNullable(metricsStore.get(
                new ExecutionKey(LEGACY_TENANT_ID, requireExecutionId(executionId))));
    }

    @Override
    public Optional<ExecutionMetrics> metrics(String tenantId, String executionId) {
        return Optional.ofNullable(metricsStore.get(key(tenantId, executionId)));
    }

    @Override
    public void purge(String executionId) {
        purgeInternal(new ExecutionKey(LEGACY_TENANT_ID, requireExecutionId(executionId)));
    }

    @Override
    public void purge(String tenantId, String executionId) {
        purgeInternal(key(tenantId, executionId));
    }

    private void purgeInternal(ExecutionKey key) {
        store.remove(key);
        metricsStore.remove(key);
    }

    @Override
    public long totalEventCount() {
        return store.values().stream().mapToLong(List::size).sum();
    }

    private void updateMetrics(ExecutionKey key, ExecutionEvent event) {
        ExecutionMetrics metrics = metricsStore.computeIfAbsent(
                key, ignored -> new ExecutionMetrics(event.executionId()));
        switch (event.type()) {
            case EXECUTION_STARTED -> metrics.markStarted();
            case EXECUTION_COMPLETED, EXECUTION_CANCELLED -> metrics.markCompleted();
            case EXECUTION_FAILED -> { metrics.markCompleted(); metrics.recordError(); }
            case MODEL_REQUESTED -> metrics.recordModelCall();
            case MODEL_RESPONSE_RECEIVED -> metrics.recordTokens(
                    number(event.payload().get("inputTokens")), number(event.payload().get("outputTokens")));
            case TOOL_EXECUTED -> metrics.recordToolCall();
            case TOOL_CACHE_HIT, CACHE_HIT -> metrics.recordCacheHit();
            case CACHE_MISS -> metrics.recordCacheMiss();
            case TOOL_RETRY -> metrics.recordRetry();
            case TOOL_FAILED -> metrics.recordError();
            case MEMORY_RETRIEVED -> metrics.recordMemoryRetrieval();
            case CHECKPOINT_CREATED -> metrics.recordCheckpoint();
            case A2A_REQUESTED -> metrics.recordA2ARequest();
            default -> { }
        }
    }

    private static long number(Object value) {
        return value instanceof Number number ? number.longValue() : 0L;
    }

    private static ExecutionKey key(String tenantId, String executionId) {
        requireTenantId(tenantId);
        return new ExecutionKey(tenantId, requireExecutionId(executionId));
    }

    private static void requireTenantId(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("tenantId cannot be blank");
        }
        if (LEGACY_TENANT_ID.equals(tenantId)) {
            throw new IllegalArgumentException("tenantId is reserved for the legacy ledger namespace");
        }
    }

    private static String requireExecutionId(String executionId) {
        if (executionId == null || executionId.isBlank()) {
            throw new IllegalArgumentException("executionId cannot be blank");
        }
        return executionId;
    }
}
