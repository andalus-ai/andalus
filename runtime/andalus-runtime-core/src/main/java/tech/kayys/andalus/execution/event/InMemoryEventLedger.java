package tech.kayys.andalus.execution.event;

import io.quarkus.arc.properties.UnlessBuildProperty;\nimport jakarta.enterprise.context.ApplicationScoped;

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
public class InMemoryEventLedger implements EventLedger {

    private static final Logger LOGGER = Logger.getLogger(InMemoryEventLedger.class.getName());

    private record ExecutionKey(String tenantId, String executionId) { }

    private final Map<ExecutionKey, CopyOnWriteArrayList<ExecutionEvent>> store = new ConcurrentHashMap<>();
    private final Map<ExecutionKey, ExecutionMetrics> metricsStore = new ConcurrentHashMap<>();

    @Override
    public void record(ExecutionEvent event) {
        record(LEGACY_TENANT_ID, event);
    }

    @Override
    public void record(String tenantId, ExecutionEvent event) {
        requireTenantId(tenantId);
        if (event == null) return;
        requireExecutionId(event.executionId());
        ExecutionKey key = new ExecutionKey(tenantId, event.executionId());
        store.computeIfAbsent(key, ignored -> new CopyOnWriteArrayList<>()).add(event);
        updateMetrics(key, event);
        LOGGER.fine(() -> String.format("[%s/%s] EVENT %-35s actor=%-20s seq=%d",
                tenantId, event.executionId(), event.type(), event.actor(), event.sequence()));
    }

    @Override
    public List<ExecutionEvent> events(String executionId) {
        return events(LEGACY_TENANT_ID, executionId).stream()
                .sorted((a, b) -> Long.compare(a.sequence(), b.sequence()))
                .collect(Collectors.toUnmodifiableList());
    }

    @Override
    public List<ExecutionEvent> events(String tenantId, String executionId) {
        ExecutionKey key = key(tenantId, executionId);
        List<ExecutionEvent> raw = store.get(key);
        return raw == null ? List.of() : List.copyOf(raw);
    }

    @Override
    public List<ExecutionEvent> events(String executionId, ExecutionEventType type) {
        return events(executionId).stream()
                .filter(event -> event.type() == type)
                .collect(Collectors.toUnmodifiableList());
    }

    @Override
    public List<ExecutionEvent> events(String tenantId, String executionId, ExecutionEventType type) {
        return events(tenantId, executionId).stream()
                .filter(event -> event.type() == type)
                .collect(Collectors.toUnmodifiableList());
    }

    @Override
    public Optional<ExecutionMetrics> metrics(String executionId) {
        return metrics(LEGACY_TENANT_ID, executionId);
    }

    @Override
    public Optional<ExecutionMetrics> metrics(String tenantId, String executionId) {
        return Optional.ofNullable(metricsStore.get(key(tenantId, executionId)));
    }

    @Override
    public void purge(String executionId) {
        purge(LEGACY_TENANT_ID, executionId);
    }

    @Override
    public void purge(String tenantId, String executionId) {
        ExecutionKey key = key(tenantId, executionId);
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
                    number(event.payload().get("inputTokens")),
                    number(event.payload().get("outputTokens")));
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
        requireExecutionId(executionId);
        return new ExecutionKey(tenantId, executionId);
    }

    private static void requireTenantId(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) throw new IllegalArgumentException("tenantId cannot be blank");
    }

    private static void requireExecutionId(String executionId) {
        if (executionId == null || executionId.isBlank()) throw new IllegalArgumentException("executionId cannot be blank");
    }
}
