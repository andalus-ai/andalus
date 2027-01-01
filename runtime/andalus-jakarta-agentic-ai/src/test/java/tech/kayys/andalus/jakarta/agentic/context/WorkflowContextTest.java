package tech.kayys.andalus.jakarta.agentic.context;

import jakarta.enterprise.context.ContextNotActiveException;
import jakarta.enterprise.context.spi.Contextual;
import jakarta.enterprise.context.spi.CreationalContext;
import io.quarkus.arc.InjectableContext;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class WorkflowContextTest {

    private final WorkflowContext context = new WorkflowContext();

    @Test
    void contextIsInactiveOutsideWorkflow() {
        assertFalse(context.isActive());
        assertThrows(ContextNotActiveException.class, () -> context.get(contextual(new AtomicInteger())));
    }

    @Test
    void exposesInvalidatableArcContextStateOnlyWhileWorkflowIsActive() {
        assertThrows(ContextNotActiveException.class, context::getState);

        InjectableContext.ContextState state;
        try (WorkflowScopeController.Scope ignored = WorkflowScopeController.activate()) {
            state = context.getState();
            assertTrue(state.isValid());
        }

        assertFalse(state.isValid());
    }

    @Test
    void contextualInstancesAreCreatedOnceAndDestroyedAtWorkflowEnd() {
        AtomicInteger creates = new AtomicInteger();
        AtomicInteger destroys = new AtomicInteger();
        Contextual<Object> contextual = contextual(creates, destroys);

        try (WorkflowScopeController.Scope ignored = WorkflowScopeController.activate()) {
            assertTrue(context.isActive());
            Object first = context.get(contextual, creationalContext());
            Object second = context.get(contextual, creationalContext());

            assertSame(first, second);
            assertEquals(1, creates.get());
            assertEquals(0, destroys.get());
        }

        assertFalse(context.isActive());
        assertEquals(1, destroys.get());
    }

    @Test
    void nestedWorkflowsHaveIndependentInstancesAndRestoreParentContext() {
        AtomicInteger creates = new AtomicInteger();
        AtomicInteger destroys = new AtomicInteger();
        Contextual<Object> contextual = contextual(creates, destroys);

        try (WorkflowScopeController.Scope outer = WorkflowScopeController.activate()) {
            Object outerInstance = context.get(contextual, creationalContext());

            try (WorkflowScopeController.Scope inner = WorkflowScopeController.activate()) {
                Object innerInstance = context.get(contextual, creationalContext());
                assertNotSame(outerInstance, innerInstance);
                assertEquals(0, destroys.get());
            }

            assertEquals(1, destroys.get());
            assertSame(outerInstance, context.get(contextual, creationalContext()));
            assertEquals(1, destroys.get());
        }

        assertEquals(2, destroys.get());
    }

    @Test
    void destructionCallbacksRunWithTheirWorkflowContextStillActive() {
        AtomicInteger creates = new AtomicInteger();
        AtomicInteger destroys = new AtomicInteger();
        Contextual<Object> dependency = contextual(creates, destroys);
        Contextual<Object> notYetCreated = contextual(new AtomicInteger());
        Object[] dependencyInstance = new Object[1];
        AtomicInteger callbackCount = new AtomicInteger();
        Contextual<Object> callback = new Contextual<>() {
            @Override
            public Object create(CreationalContext<Object> creationalContext) {
                return new Object();
            }

            @Override
            public void destroy(Object instance, CreationalContext<Object> creationalContext) {
                callbackCount.incrementAndGet();
                assertTrue(context.isActive());
                assertSame(dependencyInstance[0], context.get(dependency));
                assertThrows(IllegalStateException.class,
                        () -> context.get(notYetCreated, WorkflowContextTest.creationalContext()));
            }
        };

        try (WorkflowScopeController.Scope ignored = WorkflowScopeController.activate()) {
            dependencyInstance[0] = context.get(dependency, creationalContext());
            context.get(callback, creationalContext());
        }

        assertEquals(1, callbackCount.get());
        assertEquals(1, destroys.get());
        assertFalse(context.isActive());
    }

    @Test
    void contextualInstancesAreDestroyedInReverseCreationOrder() {
        java.util.List<String> order = new java.util.ArrayList<>();
        Contextual<Object> first = recordingContextual("first", order);
        Contextual<Object> second = recordingContextual("second", order);

        try (WorkflowScopeController.Scope ignored = WorkflowScopeController.activate()) {
            context.get(first, creationalContext());
            context.get(second, creationalContext());
        }

        assertEquals(java.util.List.of("second", "first"), order);
    }

    @Test
    void scopesMustCloseInLifoOrder() {
        WorkflowScopeController.Scope outer = WorkflowScopeController.activate();
        WorkflowScopeController.Scope inner = WorkflowScopeController.activate();

        assertThrows(IllegalStateException.class, outer::close);

        inner.close();
        outer.close();
        assertFalse(context.isActive());
    }

    @Test
    void scopeCannotBeClosedFromAnotherThread() throws InterruptedException {
        WorkflowScopeController.Scope scope = WorkflowScopeController.activate();
        AtomicInteger rejected = new AtomicInteger();

        Thread other = new Thread(() -> {
            try {
                scope.close();
            } catch (IllegalStateException expected) {
                rejected.incrementAndGet();
            }
        });
        other.start();
        other.join();

        assertEquals(1, rejected.get());
        assertTrue(context.isActive());
        scope.close();
        assertFalse(context.isActive());
    }

    @Test
    void allInstancesAreDestroyedEvenWhenOneDestroyFails() {
        AtomicInteger destroyed = new AtomicInteger();
        Contextual<Object> failing = new Contextual<>() {
            @Override
            public Object create(CreationalContext<Object> creationalContext) {
                return new Object();
            }

            @Override
            public void destroy(Object instance, CreationalContext<Object> creationalContext) {
                destroyed.incrementAndGet();
                throw new IllegalStateException("expected test failure");
            }
        };
        Contextual<Object> succeeding = contextual(new AtomicInteger(), destroyed);

        WorkflowScopeController.Scope scope = WorkflowScopeController.activate();
        context.get(failing, creationalContext());
        context.get(succeeding, creationalContext());

        IllegalStateException failure = assertThrows(IllegalStateException.class, scope::close);
        assertEquals(1, failure.getSuppressed().length);
        assertEquals(2, destroyed.get());
        assertFalse(context.isActive());
    }

    @Test
    void allInstancesAreDestroyedAndFatalErrorsAreRethrown() {
        AtomicInteger destroyed = new AtomicInteger();
        Contextual<Object> succeeding = contextual(new AtomicInteger(), destroyed);
        Contextual<Object> failing = new Contextual<>() {
            @Override
            public Object create(CreationalContext<Object> creationalContext) {
                return new Object();
            }

            @Override
            public void destroy(Object instance, CreationalContext<Object> creationalContext) {
                destroyed.incrementAndGet();
                throw new AssertionError("expected fatal test failure");
            }
        };

        WorkflowScopeController.Scope scope = WorkflowScopeController.activate();
        context.get(succeeding, creationalContext());
        context.get(failing, creationalContext());

        AssertionError failure = assertThrows(AssertionError.class, scope::close);
        assertEquals("expected fatal test failure", failure.getMessage());
        assertEquals(2, destroyed.get());
        assertFalse(context.isActive());
    }

    private static Contextual<Object> recordingContextual(String name, java.util.List<String> order) {
        return new Contextual<>() {
            @Override
            public Object create(CreationalContext<Object> creationalContext) {
                return new Object();
            }

            @Override
            public void destroy(Object instance, CreationalContext<Object> creationalContext) {
                order.add(name);
            }
        };
    }

    private static Contextual<Object> contextual(AtomicInteger creates) {
        return contextual(creates, new AtomicInteger());
    }

    private static Contextual<Object> contextual(AtomicInteger creates, AtomicInteger destroys) {
        return new Contextual<>() {
            @Override
            public Object create(CreationalContext<Object> creationalContext) {
                creates.incrementAndGet();
                return new Object();
            }

            @Override
            public void destroy(Object instance, CreationalContext<Object> creationalContext) {
                destroys.incrementAndGet();
            }
        };
    }

    private static CreationalContext<Object> creationalContext() {
        return new CreationalContext<>() {
            @Override
            public void push(Object incompleteInstance) {
                // No dependent instances are created by these focused context tests.
            }

            @Override
            public void release() {
                // Destruction is driven through Contextual.destroy().
            }
        };
    }
}
