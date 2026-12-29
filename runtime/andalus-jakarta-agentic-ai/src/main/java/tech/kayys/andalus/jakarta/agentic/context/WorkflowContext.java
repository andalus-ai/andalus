package tech.kayys.andalus.jakarta.agentic.context;

import jakarta.ai.agent.WorkflowScoped;
import jakarta.enterprise.context.ContextNotActiveException;
import jakarta.enterprise.context.spi.Context;
import jakarta.enterprise.context.spi.Contextual;
import jakarta.enterprise.context.spi.CreationalContext;

import java.lang.annotation.Annotation;

/**
 * CDI Context implementation for the Jakarta Agentic AI workflow scope.
 *
 * <p>The context is active only while a workflow activation is held by
 * {@link WorkflowScopeController}. It never creates an implicit scope.</p>
 */
public final class WorkflowContext implements Context {

    @Override
    public Class<? extends Annotation> getScope() {
        return WorkflowScoped.class;
    }

    @Override
    public <T> T get(Contextual<T> contextual) {
        return get(contextual, null);
    }

    @Override
    public <T> T get(Contextual<T> contextual, CreationalContext<T> creationalContext) {
        WorkflowScopeState state = WorkflowScopeController.currentState();
        if (state == null) {
            throw new ContextNotActiveException("No Jakarta Agentic AI workflow is active on this thread");
        }
        return state.get(contextual, creationalContext);
    }

    @Override
    public boolean isActive() {
        return WorkflowScopeController.currentState() != null;
    }
}
