package tech.kayys.andalus.runtime.plugin;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import tech.kayys.andalus.harness.inference.DefaultInferenceRuntime;
import tech.kayys.andalus.inference.bridge.DrainableInferenceProviderAdapter;
import tech.kayys.andalus.inference.bridge.PluginInferenceProviderResolver;
import tech.kayys.andalus.inference.bridge.PluginInferenceProviderResolver.OwnedProvider;
import tech.kayys.andalus.spi.plugin.Plugin;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Owns the inference adapters contributed by dynamically managed plugins.
 *
 * <p>Global CDI providers are composed separately. Plugin providers are
 * identified only through exact membership in Plugin.extensions().</p>
 */
@ApplicationScoped
public class RuntimePluginInferenceLifecycleObserver
        implements tech.kayys.andalus.plugin.PluginLifecycleObserver {

    private static final Duration DEFAULT_DRAIN_TIMEOUT = Duration.ofSeconds(30);

    private final DefaultInferenceRuntime inferenceRuntime;
    private final PluginInferenceProviderResolver resolver;
    private final Duration drainTimeout;
    private final long drainTimeoutNanos;
    private final ReentrantLock ownershipLock = new ReentrantLock();
    private final ConcurrentMap<String, List<RegisteredAdapter>> adaptersByPlugin =
            new ConcurrentHashMap<>();

    @Inject
    public RuntimePluginInferenceLifecycleObserver(DefaultInferenceRuntime inferenceRuntime) {
        this(inferenceRuntime, new PluginInferenceProviderResolver(), DEFAULT_DRAIN_TIMEOUT);
    }

    RuntimePluginInferenceLifecycleObserver(
            DefaultInferenceRuntime inferenceRuntime,
            PluginInferenceProviderResolver resolver,
            Duration drainTimeout) {
        this.inferenceRuntime = java.util.Objects.requireNonNull(inferenceRuntime);
        this.resolver = java.util.Objects.requireNonNull(resolver);
        this.drainTimeout = java.util.Objects.requireNonNull(drainTimeout);
        if (drainTimeout.isNegative() || drainTimeout.isZero()) {
            throw new IllegalArgumentException("drainTimeout must be positive");
        }
        this.drainTimeoutNanos = drainTimeout.toNanos();
    }

    @Override
    public void afterStarted(Plugin plugin) {
        ownershipLock.lock();
        try {
            List<OwnedProvider> owned = resolver.resolve(plugin);
            if (owned.isEmpty()) {
                return;
            }

            for (OwnedProvider provider : owned) {
                Optional<tech.kayys.andalus.harness.inference.InferenceProviderAdapter> existing =
                        inferenceRuntime.findProvider(provider.providerId());
                if (existing.isPresent()) {
                    throw new IllegalStateException(
                            "Inference provider ID '" + provider.providerId()
                                    + "' is already registered outside plugin '" + plugin.id() + "'");
                }
            }

            List<RegisteredAdapter> registered = new ArrayList<>();
            try {
                for (OwnedProvider provider : owned) {
                    DrainableInferenceProviderAdapter adapter =
                            new DrainableInferenceProviderAdapter(provider.adapter());
                    inferenceRuntime.registerProvider(adapter);
                    registered.add(new RegisteredAdapter(provider.providerId(), adapter));
                }
                adaptersByPlugin.put(plugin.id(), List.copyOf(registered));
            } catch (RuntimeException registrationFailure) {
                List<RegisteredAdapter> rollbackEntries = List.copyOf(registered);
                if (!rollbackEntries.isEmpty()) {
                    // Preserve ownership until rollback has actually drained every
                    // admitted call. The coordinator's shutdown callback retries
                    // this drain before it is allowed to stop plugin resources.
                    adaptersByPlugin.put(plugin.id(), rollbackEntries);
                }
                boolean drained = rollbackRegistration(rollbackEntries, registrationFailure);
                if (drained) {
                    adaptersByPlugin.remove(plugin.id(), rollbackEntries);
                }
                throw registrationFailure;
            }
        } finally {
            ownershipLock.unlock();
        }
    }

    @Override
    public void beforeStopping(List<Plugin> dependentFirst) throws Exception {
        ownershipLock.lockInterruptibly();
        try {
            List<RegisteredAdapter> affected = new ArrayList<>();
            for (Plugin plugin : dependentFirst) {
                affected.addAll(adaptersByPlugin.getOrDefault(plugin.id(), List.of()));
            }

            // Close admission for the entire dependency closure before unregistering
            // or waiting on any one provider.
            affected.forEach(entry -> entry.adapter().stopAccepting());
            for (RegisteredAdapter entry : affected) {
                inferenceRuntime.unregisterProvider(entry.providerId(), entry.adapter());
            }

            long drainStartedAt = System.nanoTime();
            for (RegisteredAdapter entry : affected) {
                long remainingNanos = Math.max(0L,
                        drainTimeoutNanos - (System.nanoTime() - drainStartedAt));
                final boolean drained;
                try {
                    drained = entry.adapter().awaitDrained(Duration.ofNanos(remainingNanos));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw interrupted;
                }
                if (!drained) {
                    throw new IllegalStateException(
                            "Timed out draining inference provider '" + entry.providerId()
                                    + "' within the plugin shutdown deadline; plugin shutdown is vetoed");
                }
            }
        } finally {
            ownershipLock.unlock();
        }
    }

    @Override
    public void afterStopped(List<Plugin> stopped) {
        ownershipLock.lock();
        try {
            stopped.forEach(plugin -> adaptersByPlugin.remove(plugin.id()));
        } finally {
            ownershipLock.unlock();
        }
    }

    private boolean rollbackRegistration(
            List<RegisteredAdapter> registered,
            RuntimeException registrationFailure) {
        registered.forEach(entry -> entry.adapter().stopAccepting());
        for (RegisteredAdapter entry : registered) {
            inferenceRuntime.unregisterProvider(entry.providerId(), entry.adapter());
        }

        long drainStartedAt = System.nanoTime();
        boolean allDrained = true;
        for (RegisteredAdapter entry : registered) {
            long remainingNanos = Math.max(0L,
                    drainTimeoutNanos - (System.nanoTime() - drainStartedAt));
            try {
                if (!entry.adapter().awaitDrained(Duration.ofNanos(remainingNanos))) {
                    allDrained = false;
                    registrationFailure.addSuppressed(new IllegalStateException(
                            "Timed out draining provider after registration rollback: " + entry.providerId()));
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                registrationFailure.addSuppressed(interrupted);
                return false;
            }
        }
        return allDrained;
    }

    private record RegisteredAdapter(
            String providerId,
            DrainableInferenceProviderAdapter adapter) {
    }
}
