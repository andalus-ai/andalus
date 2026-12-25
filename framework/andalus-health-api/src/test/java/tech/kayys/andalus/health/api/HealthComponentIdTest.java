package tech.kayys.andalus.health.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class HealthComponentIdTest {

    @Test
    void acceptsStableNamespacedIdentifiers() {
        assertEquals("andalus.runtime:agent-registration",
                new HealthComponentId("andalus.runtime:agent-registration").value());
    }

    @Test
    void rejectsUnqualifiedAndNonCanonicalIdentifiers() {
        assertThrows(IllegalArgumentException.class, () -> new HealthComponentId("agent-registration"));
        assertThrows(IllegalArgumentException.class, () -> new HealthComponentId("Andalus:Agent"));
        assertThrows(IllegalArgumentException.class, () -> new HealthComponentId("andalus:"));
    }
}
