package tech.kayys.andalus.model.catalog;

import org.junit.jupiter.api.Test;
import tech.kayys.andalus.harness.inference.health.ProviderHealthObservation;
import tech.kayys.andalus.harness.inference.health.ProviderHealthState;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class ProviderHealthManagerTest {
    private static final Instant NOW = Instant.parse("2026-11-29T06:00:00Z");

    private ProviderHealthObservation observation(String id, ProviderHealthState state) {
        return new ProviderHealthObservation(id, state, NOW, NOW.plusSeconds(30), Optional.empty());
    }

    @Test
    void publishesImmutableSnapshotsAndAdvancesGeneration() {
        ProviderHealthManager manager = new ProviderHealthManager(Clock.fixed(NOW, ZoneOffset.UTC));

        var first = manager.publish(observation("provider-a", ProviderHealthState.HEALTHY));
        var second = manager.publish(observation("provider-b", ProviderHealthState.DEGRADED));

        assertEquals(1, manager.generation());
        assertEquals(2, manager.snapshot().observations().size());
        assertEquals(1, first.observations().size());
        assertEquals(2, second.observations().size());
        assertThrows(UnsupportedOperationException.class,
                () -> second.observations().clear());
    }

    @Test
    void replaceIsAtomicAndRejectsDuplicateProviders() {
        ProviderHealthManager manager = new ProviderHealthManager(Clock.fixed(NOW, ZoneOffset.UTC));
        manager.publish(observation("provider-a", ProviderHealthState.HEALTHY));
        var before = manager.snapshot();
        long generation = manager.generation();

        assertThrows(IllegalArgumentException.class, () -> manager.replace(List.of(
                observation("provider-b", ProviderHealthState.HEALTHY),
                observation("provider-b", ProviderHealthState.UNAVAILABLE))));

        assertSame(before, manager.snapshot());
        assertEquals(generation, manager.generation());
    }

    @Test
    void expiredObservationResolvesToUnknownWithoutTimer() {
        ProviderHealthManager manager = new ProviderHealthManager(Clock.fixed(NOW, ZoneOffset.UTC));
        manager.publish(new ProviderHealthObservation(
                "provider-a", ProviderHealthState.HEALTHY,
                NOW.minusSeconds(60), NOW.minusSeconds(1), Optional.empty()));

        assertEquals(ProviderHealthState.UNKNOWN,
                manager.snapshot().stateAt("provider-a", NOW));
    }

    @Test
    void removeOnlyPublishesWhenProviderExists() {
        ProviderHealthManager manager = new ProviderHealthManager(Clock.fixed(NOW, ZoneOffset.UTC));
        manager.publish(observation("provider-a", ProviderHealthState.HEALTHY));
        long generation = manager.generation();

        manager.remove("missing");
        assertEquals(generation, manager.generation());

        manager.remove("provider-a");
        assertEquals(generation + 1, manager.generation());
        assertTrue(manager.snapshot().observations().isEmpty());
    }
}
