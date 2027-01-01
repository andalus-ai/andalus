package tech.kayys.andalus.jakarta.agentic.context;

import jakarta.enterprise.context.spi.Contextual;
import jakarta.enterprise.context.spi.CreationalContext;
import io.quarkus.arc.InjectableBean;
import io.quarkus.arc.InjectableContext;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Storage owned by one workflow activation. Contextual identity is compared
 * by object identity, matching the CDI bean/contextual ownership contract.
 */
final class WorkflowScopeState implements InjectableContext.ContextState {

    private final Thread owner;
    private final Map<Contextual<?>, Instance<?>> instances = new IdentityHashMap<>();
    private final List<Instance<?>> creationOrder = new ArrayList<>();
    private boolean destroyed;
    private boolean destroying;

    WorkflowScopeState(Thread owner) {
        this.owner = Objects.requireNonNull(owner, "owner");
    }

    @SuppressWarnings("unchecked")
    <T> T get(Contextual<T> contextual, CreationalContext<T> creationalContext) {
        assertActive();
        Objects.requireNonNull(contextual, "contextual");

        Instance<T> existing = (Instance<T>) instances.get(contextual);
        if (existing != null) {
            return existing.instance();
        }
        if (creationalContext == null) {
            return null;
        }
        if (destroying) {
            throw new IllegalStateException("Cannot create a workflow-scoped bean while the workflow is being destroyed");
        }

        T instance = contextual.create(creationalContext);
        if (instance == null) {
            throw new IllegalStateException("CDI contextual returned null from create()");
        }

        Instance<T> created = new Instance<>(contextual, instance, creationalContext);
        instances.put(contextual, created);
        creationOrder.add(created);
        return instance;
    }

    void destroy() {
        assertOwner();
        if (destroyed) {
            return;
        }
        if (destroying) {
            throw new IllegalStateException("Workflow scope destruction is already in progress");
        }
        destroying = true;

        RuntimeException runtimeFailure = null;
        Error fatalFailure = null;
        try {
            for (int i = creationOrder.size() - 1; i >= 0; i--) {
                try {
                    creationOrder.get(i).destroy();
                } catch (RuntimeException exception) {
                    if (runtimeFailure == null) {
                        runtimeFailure = new IllegalStateException(
                                "One or more workflow-scoped beans failed to destroy");
                    }
                    runtimeFailure.addSuppressed(exception);
                } catch (Error error) {
                    // VM-fatal conditions must not be delayed while attempting cleanup.
                    if (error instanceof VirtualMachineError || error instanceof ThreadDeath) {
                        throw error;
                    }
                    if (fatalFailure == null) {
                        fatalFailure = error;
                    } else {
                        fatalFailure.addSuppressed(error);
                    }
                }
            }

            if (fatalFailure != null) {
                if (runtimeFailure != null) {
                    fatalFailure.addSuppressed(runtimeFailure);
                }
                throw fatalFailure;
            }
            if (runtimeFailure != null) {
                throw runtimeFailure;
            }
        } finally {
            // Keep the context valid for callbacks, but prevent new scoped
            // instances from being created after teardown begins.
            instances.clear();
            creationOrder.clear();
            destroying = false;
            destroyed = true;
        }
    }

    void destroy(Contextual<?> contextual) {
        assertActive();
        if (destroying) {
            throw new IllegalStateException("Cannot destroy an individual bean while the workflow is being destroyed");
        }
        Instance<?> instance = instances.remove(Objects.requireNonNull(contextual, "contextual"));
        if (instance != null) {
            creationOrder.remove(instance);
            instance.destroy();
        }
    }

    @Override
    public Map<InjectableBean<?>, Object> getContextualInstances() {
        Map<InjectableBean<?>, Object> snapshot = new IdentityHashMap<>();
        for (Map.Entry<Contextual<?>, Instance<?>> entry : instances.entrySet()) {
            if (entry.getKey() instanceof InjectableBean<?> bean) {
                snapshot.put(bean, entry.getValue().instance());
            }
        }
        return Collections.unmodifiableMap(snapshot);
    }

    @Override
    public boolean isValid() {
        return !destroyed;
    }

    private void assertActive() {
        assertOwner();
        if (destroyed) {
            throw new IllegalStateException("Workflow scope has already been destroyed");
        }
    }

    private void assertOwner() {
        if (Thread.currentThread() != owner) {
            throw new IllegalStateException("Workflow scope is confined to its activating thread");
        }
    }

    private record Instance<T>(
            Contextual<T> contextual,
            T instance,
            CreationalContext<T> creationalContext
    ) {
        private void destroy() {
            contextual.destroy(instance, creationalContext);
        }
    }
}
