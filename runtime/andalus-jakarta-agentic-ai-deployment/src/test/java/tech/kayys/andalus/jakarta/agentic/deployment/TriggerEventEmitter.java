package tech.kayys.andalus.jakarta.agentic.deployment;

import io.quarkus.arc.Unremovable;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;

/** Fires CDI events used by the synthetic Jakarta trigger observer test. */
@ApplicationScoped
@Unremovable
public class TriggerEventEmitter {

    @Inject
    Event<String> events;

    public void fire(String event) {
        events.fire(event);
    }
}
