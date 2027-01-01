package tech.kayys.andalus.execution.event.observability;

import jakarta.decorator.Decorator;
import jakarta.decorator.Delegate;
import jakarta.enterprise.inject.Any;
import jakarta.annotation.Priority;
import jakarta.inject.Inject;
import jakarta.interceptor.Interceptor;
import tech.kayys.andalus.execution.event.EventLedger;
import tech.kayys.andalus.execution.event.ExecutionEvent;
import tech.kayys.andalus.execution.event.ExecutionEventType;
import tech.kayys.andalus.execution.event.ExecutionMetrics;
import tech.kayys.andalus.observability.ObservabilityPublisher;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.LongAdder;

/**
 * Mirrors legacy-namespace ledger events to observability.
 *
 * <p>Tenant-scoped writes are deliberately not mirrored because the current
 * observation model has no trusted tenant coordinate. Publishing them through
 * the legacy mapper would erase tenant context and could mix tenant traces.</p>
 */
@Decorator
@Priority(Interceptor.Priority.APPLICATION)
public class EventLedgerObservabilityDecorator implements EventLedger {

    private final EventLedger delegate;
    private final ObservabilityPublisher publisher;
    private final ExecutionEventObservationMapper mapper;
    private final LongAdder publicationFailures = new LongAdder();

    @Inject
    public EventLedgerObservabilityDecorator(
            @Delegate @Any EventLedger delegate,
            ObservabilityPublisher publisher,
            ExecutionTraceIdResolver traceIdResolver) {
        this.delegate = Objects.requireNonNull(delegate, "delegate must not be null");
        this.publisher = Objects.requireNonNull(publisher, "publisher must not be null");
        this.mapper = new ExecutionEventObservationMapper(
                Objects.requireNonNull(traceIdResolver, "traceIdResolver must not be null"));
    }

    @Override
    public void record(ExecutionEvent event) {
        delegate.record(event);
        publishLegacy(event);
    }

    @Override
    public void record(String tenantId, ExecutionEvent event) {
        delegate.record(tenantId, event);
        // Intentionally no publication until observations carry trusted tenant identity.
    }

    private void publishLegacy(ExecutionEvent event) {
        if (event == null) return;
        try {
            if (publisher.enabled()) publisher.publish(mapper.map(event));
        } catch (RuntimeException ignored) {
            publicationFailures.increment();
        }
    }

    public long publicationFailureCount() {
        return publicationFailures.sum();
    }

    @Override public List<ExecutionEvent> events(String executionId) { return delegate.events(executionId); }
    @Override public List<ExecutionEvent> events(String executionId, ExecutionEventType type) { return delegate.events(executionId, type); }
    @Override public Optional<ExecutionMetrics> metrics(String executionId) { return delegate.metrics(executionId); }
    @Override public void purge(String executionId) { delegate.purge(executionId); }
    @Override public long totalEventCount() { return delegate.totalEventCount(); }
    @Override public List<ExecutionEvent> events(String tenantId, String executionId) { return delegate.events(tenantId, executionId); }
    @Override public List<ExecutionEvent> events(String tenantId, String executionId, ExecutionEventType type) { return delegate.events(tenantId, executionId, type); }
    @Override public Optional<ExecutionMetrics> metrics(String tenantId, String executionId) { return delegate.metrics(tenantId, executionId); }
    @Override public void purge(String tenantId, String executionId) { delegate.purge(tenantId, executionId); }
}
