package tech.kayys.andalus.model.catalog;

import jakarta.enterprise.context.ApplicationScoped;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import tech.kayys.andalus.observability.ObservationEvent;
import tech.kayys.andalus.observability.ObservabilitySink;

/** Test-only sink that captures model-catalog refresh observations. */
@ApplicationScoped
public class CatalogIntegrationObservationSink implements ObservabilitySink {
    private static final AtomicReference<ObservationEvent> LAST = new AtomicReference<>();
    private static final List<ObservationEvent> EVENTS = new CopyOnWriteArrayList<>();
    private static final AtomicReference<CountDownLatch> LATCH =
            new AtomicReference<>(new CountDownLatch(4));

    static void reset() {
        LAST.set(null);
        EVENTS.clear();
        LATCH.set(new CountDownLatch(4));
    }

    static ObservationEvent last() {
        return LAST.get();
    }

    static List<ObservationEvent> events() {
        return List.copyOf(EVENTS);
    }

    static boolean await(long timeout, TimeUnit unit) throws InterruptedException {
        return LATCH.get().await(timeout, unit);
    }

    @Override
    public boolean supports(ObservationEvent event) {
        return event != null && "MODEL_CATALOG_REFRESH".equals(event.type());
    }

    @Override
    public void publish(ObservationEvent event) {
        LAST.set(event);
        EVENTS.add(event);
        LATCH.get().countDown();
    }
}
