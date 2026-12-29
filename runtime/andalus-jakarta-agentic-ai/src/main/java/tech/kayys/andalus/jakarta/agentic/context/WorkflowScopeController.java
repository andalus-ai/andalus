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

            stack.pop();
            closed = true;
            if (stack.isEmpty()) {
                STATES.remove();
            }
            state.destroy();
        }
    }
}
