package tech.kayys.andalus.execution.event;

import java.util.List;

/**
 * A bounded slice of an execution's append-only event history.
 *
 * @param events events in stable append order
 * @param nextCursor opaque cursor for the next page, or {@code null} at the end
 */
public record ExecutionEventPage(List<ExecutionEvent> events, String nextCursor) {

    public ExecutionEventPage {
        events = List.copyOf(events != null ? events : List.of());
    }

    public boolean hasMore() {
        return nextCursor != null;
    }
}
