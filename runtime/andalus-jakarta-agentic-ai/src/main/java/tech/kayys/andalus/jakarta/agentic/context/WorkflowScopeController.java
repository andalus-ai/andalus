package tech.kayys.andalus.jakarta.agentic.context;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Objects;

/**
 * Activates one synchronous Jakarta Agentic AI workflow scope on the current
 * thread. The 1.0 specification executes CDI-event-triggered workflows
 * synchronously; this controller deliberately does not pretend to propagate
 * CDI scope across arbitrary asynchronous boundaries.
 *
 * <p>Nested workflows are supported. Every activation must be closed in LIFO
 * order on the thread that created it.</p>
 */
public final class WorkflowScopeController {

    private static final ThreadLocal<Deque<WorkflowScopeState>> STATES = new ThreadLocal<>();

    private WorkflowScopeController() {
    }

    /**
     * Activates a fresh, isolated workflow context.
     *
     * @return an idempotent close handle for the activated context
     */
    public static Scope activate() {
        Deque<WorkflowScopeState> stack = STATES.get();
        if (stack == null) {
            stack = new ArrayDeque<>();
            STATES.set(stack);
        }
        WorkflowScopeState state = new WorkflowScopeState(Thread.currentThread());
        stack.push(state);
        return new Scope(state, Thread.currentThread());
    }

    static WorkflowScopeState currentState() {
        Deque<WorkflowScopeState> stack = STATES.get();
        return stack == null ? null : stack.peek();
    }

    /**
     * Deactivates and destroys all contextual instances created in this scope.
     */
    public static final class Scope implements AutoCloseable {

        private final WorkflowScopeState state;
        private final Thread owner;
        private boolean closed;

        private Scope(WorkflowScopeState state, Thread owner) {
            this.state = Objects.requireNonNull(state, "state");
            this.owner = Objects.requireNonNull(owner, "owner");
        }

        @Override
        public void close() {
            if (closed) {
                return;
            }
            if (Thread.currentThread() != owner) {
                throw new IllegalStateException("Workflow scope must be closed by its activating thread");
            }

            Deque<WorkflowScopeState> stack = STATES.get();
            if (stack.peek() != state) {
                throw new IllegalStateException("Workflow scopes must be closed in LIFO order");
            }

            closed = true;
            Throwable failure = null;
            try {
                // Keep this workflow at the top of the active stack while @PreDestroy
                // callbacks execute. They may resolve other beans from this context.
                state.destroy();
            } catch (RuntimeException | Error destructionFailure) {
                failure = destructionFailure;
            } finally {
                // Always detach this activation, even when bean destruction fails.
                boolean nestedActivationRemains = stack.peek() != state;
                stack.remove(state);
                if (stack.isEmpty()) {
                    STATES.remove();
                }
                if (nestedActivationRemains) {
                    IllegalStateException stackFailure = new IllegalStateException(
                            "A nested workflow scope remained active after destruction callbacks completed");
                    if (failure == null) {
                        failure = stackFailure;
                    } else {
                        failure.addSuppressed(stackFailure);
                    }
                }
            }
            if (failure instanceof RuntimeException runtimeFailure) {
                throw runtimeFailure;
            }
            if (failure instanceof Error error) {
                throw error;
            }
        }
    }
}
