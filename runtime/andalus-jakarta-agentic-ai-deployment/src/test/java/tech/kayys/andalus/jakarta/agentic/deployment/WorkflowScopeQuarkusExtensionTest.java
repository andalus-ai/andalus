package tech.kayys.andalus.jakarta.agentic.deployment;

import java.util.UUID;

import io.quarkus.test.QuarkusExtensionTest;

import jakarta.enterprise.context.ContextNotActiveException;
import jakarta.enterprise.inject.Instance;
import jakarta.enterprise.inject.spi.CDI;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import tech.kayys.andalus.jakarta.agentic.context.WorkflowScopeController;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class WorkflowScopeQuarkusExtensionTest {

    @RegisterExtension
    static final QuarkusExtensionTest quarkus = new QuarkusExtensionTest()
            .withApplicationRoot(jar -> jar.addClasses(
                    WorkflowScopedTestBean.class,
                    DiscoveredAgentTestBean.class,
                    TriggerEventEmitter.class));

    @Test
    void registersNormalScopeAndIsolatesEachWorkflowActivation() {
        Instance<WorkflowScopedTestBean> bean =
                CDI.current().select(WorkflowScopedTestBean.class);

        assertFalse(bean.isUnsatisfied());

        WorkflowScopedTestBean workflowBean;
        UUID outerInstanceId;
        try (WorkflowScopeController.Scope outer = WorkflowScopeController.activate()) {
            workflowBean = bean.get();
            outerInstanceId = workflowBean.instanceId();
            assertSame(workflowBean, bean.get());

            try (WorkflowScopeController.Scope nested = WorkflowScopeController.activate()) {
                assertSame(workflowBean, bean.get());
                assertNotEquals(outerInstanceId, bean.get().instanceId());
            }

            assertSame(workflowBean, bean.get());
            assertEquals(outerInstanceId, bean.get().instanceId());
        }

        assertThrows(ContextNotActiveException.class, () -> bean.get().instanceId());

        try (WorkflowScopeController.Scope next = WorkflowScopeController.activate()) {
            assertNotEquals(outerInstanceId, bean.get().instanceId());
        }
    }
    @Test
    void syntheticTriggerObserverActivatesAnIsolatedWorkflowScope() {
        DiscoveredAgentTestBean.reset();
        TriggerEventEmitter emitter = CDI.current().select(TriggerEventEmitter.class).get();

        emitter.fire("first-event");
        assertEquals("first-event", DiscoveredAgentTestBean.lastEvent());
        UUID firstWorkflowInstance = DiscoveredAgentTestBean.lastWorkflowInstance();

        emitter.fire("second-event");
        assertEquals("second-event", DiscoveredAgentTestBean.lastEvent());
        UUID secondWorkflowInstance = DiscoveredAgentTestBean.lastWorkflowInstance();

        assertNotEquals(firstWorkflowInstance, secondWorkflowInstance);
    }

}
