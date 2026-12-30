package tech.kayys.andalus.jakarta.agentic.deployment;

import io.quarkus.test.QuarkusExtensionTest;

import jakarta.enterprise.context.ContextNotActiveException;
import jakarta.enterprise.inject.Instance;
import jakarta.enterprise.inject.spi.CDI;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import tech.kayys.andalus.jakarta.agentic.context.WorkflowScopeController;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class WorkflowScopeQuarkusExtensionTest {

    @RegisterExtension
    static final QuarkusExtensionTest quarkus = new QuarkusExtensionTest()
            .withApplicationRoot(jar -> jar.addClasses(WorkflowScopedTestBean.class, DiscoveredAgentTestBean.class));

    @Test
    void registersNormalScopeAndIsolatesEachWorkflowActivation() {
        Instance<WorkflowScopedTestBean> bean =
                CDI.current().select(WorkflowScopedTestBean.class);

        assertFalse(bean.isUnsatisfied());

        WorkflowScopedTestBean outerInstance;
        try (WorkflowScopeController.Scope outer = WorkflowScopeController.activate()) {
            outerInstance = bean.get();
            assertSame(outerInstance, bean.get());

            try (WorkflowScopeController.Scope nested = WorkflowScopeController.activate()) {
                WorkflowScopedTestBean nestedInstance = bean.get();
                assertNotSame(outerInstance, nestedInstance);
                assertSame(nestedInstance, bean.get());
            }

            assertSame(outerInstance, bean.get());
        }

        assertThrows(ContextNotActiveException.class, bean::get);

        try (WorkflowScopeController.Scope next = WorkflowScopeController.activate()) {
            assertNotSame(outerInstance, bean.get());
        }
    }
}
