package tech.kayys.andalus.jakarta.agentic.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.List;

import jakarta.ai.agent.Action;
import jakarta.ai.agent.Agent;
import jakarta.ai.agent.Decision;
import jakarta.ai.agent.OnException;
import jakarta.ai.agent.Outcome;
import jakarta.ai.agent.Trigger;
import jakarta.enterprise.event.Observes;
import jakarta.annotation.Priority;

import org.jboss.jandex.Index;
import org.jboss.jandex.MethodInfo;
import org.jboss.jandex.Type;
import org.junit.jupiter.api.Test;

class AgentDefinitionValidatorTest {

    @Test
    void discoversAgentAndCapturesTriggerMetadata() throws IOException {
        Index index = Index.of(ValidAgent.class);

        List<AgentDefinitionValidator.AgentDescriptor> agents =
                AgentDefinitionValidator.discover(index);

        assertEquals(1, agents.size());
        assertEquals(ValidAgent.class.getName(), agents.get(0).className());
        assertEquals("onEvent", agents.get(0).triggerMethodName());
        assertEquals(String.class.getName(), agents.get(0).triggerEventTypeName());
        assertEquals(Type.Kind.CLASS, agents.get(0).triggerEventType().kind());
    }

    @Test
    void preservesParameterizedTriggerEventType() throws IOException {
        Index index = Index.of(ParameterizedEventAgent.class);

        List<AgentDefinitionValidator.AgentDescriptor> agents =
                AgentDefinitionValidator.discover(index);

        assertEquals(1, agents.size());
        Type eventType = agents.get(0).triggerEventType();
        assertEquals(Type.Kind.PARAMETERIZED_TYPE, eventType.kind());
        assertEquals("java.util.List", eventType.name().toString());
        assertEquals(String.class.getName(),
                eventType.asParameterizedType().arguments().get(0).name().toString());
    }

    @Test
    void ordersIntermixedDecisionAndActionMethodsByPriorityAndOrder() throws IOException {
        Index index = Index.of(OrderedExecutionAgent.class);
        List<AgentDefinitionValidator.AgentDescriptor> agents = AgentDefinitionValidator.discover(index);
        assertEquals(List.of("priorityFirst", "orderSecond", "priorityThird"),
                agents.get(0).orderedExecutionMethods().stream().map(MethodInfo::name).toList());
    }

    @Test
    void rejectsMixedExplicitAndImplicitDecisionActionOrdering() throws IOException {
        Index index = Index.of(MixedOrderingAgent.class);

        IllegalStateException failure = assertThrows(
                IllegalStateException.class,
                () -> AgentDefinitionValidator.discover(index));

        assertTrue(failure.getMessage().contains("every @Decision/@Action method"));
        assertTrue(failure.getMessage().contains("implicitAction"));
    }

    @Test
    void acceptsExplicitZeroOrderAndPriorityAsOrderingDeclarations() throws IOException {
        Index index = Index.of(ExplicitOrderingAgent.class);

        List<AgentDefinitionValidator.AgentDescriptor> agents =
                AgentDefinitionValidator.discover(index);

        assertEquals(1, agents.size());
    }

    @Test
    void enforcesOrderingConsistencyAcrossInheritedAndDeclaredMethods() throws IOException {
        Index index = Index.of(OrderedActionBase.class, InheritedMixedOrderingAgent.class);

        IllegalStateException failure = assertThrows(
                IllegalStateException.class,
                () -> AgentDefinitionValidator.discover(index));

        assertTrue(failure.getMessage().contains("every @Decision/@Action method"));
        assertTrue(failure.getMessage().contains("inheritedDecision"));
    }

    @Test
    void rejectsPriorityMixedWithUnorderedAction() throws IOException {
        Index index = Index.of(PriorityMixedOrderingAgent.class);

        IllegalStateException failure = assertThrows(
                IllegalStateException.class,
                () -> AgentDefinitionValidator.discover(index));

        assertTrue(failure.getMessage().contains("every @Decision/@Action method"));
        assertTrue(failure.getMessage().contains("implicitAction"));
    }


    @Test
    void rejectsExplicitObservesUntilNativeObserverCanBeSuppressed() throws IOException {
        Index index = Index.of(ExplicitObservesTriggerAgent.class);

        IllegalStateException failure = assertThrows(
                IllegalStateException.class,
                () -> AgentDefinitionValidator.discover(index));

        assertTrue(failure.getMessage().contains("explicit @Observes on @Trigger is not supported"));
    }

    @Test
    void rejectsAgentWithoutTrigger() throws IOException {
        Index index = Index.of(MissingTriggerAgent.class);

        IllegalStateException failure = assertThrows(
                IllegalStateException.class,
                () -> AgentDefinitionValidator.discover(index));

        assertTrue(failure.getMessage().contains("expected exactly one effective @Trigger"));
    }

    @Test
    void rejectsMultipleTriggers() throws IOException {
        Index index = Index.of(MultipleTriggerAgent.class);

        IllegalStateException failure = assertThrows(
                IllegalStateException.class,
                () -> AgentDefinitionValidator.discover(index));

        assertTrue(failure.getMessage().contains("found 2"));
    }

    @Test
    void rejectsMultiplePhaseAnnotationsOnOneMethod() throws IOException {
        Index index = Index.of(MultiplePhaseAgent.class);

        IllegalStateException failure = assertThrows(
                IllegalStateException.class,
                () -> AgentDefinitionValidator.discover(index));

        assertTrue(failure.getMessage().contains("only one phase annotation"));
    }

    @Test
    void rejectsNonVoidOutcomeAndExceptionHandler() throws IOException {
        Index index = Index.of(InvalidTerminalMethodsAgent.class);

        IllegalStateException failure = assertThrows(
                IllegalStateException.class,
                () -> AgentDefinitionValidator.discover(index));

        assertTrue(failure.getMessage().contains("@Outcome methods must return void"));
        assertTrue(failure.getMessage().contains("@OnException methods must return void"));
    }

    @Test
    void rejectsPrivateLifecycleMethodsThatCannotBeInvokedThroughCdiInvokers() throws IOException {
        Index index = Index.of(PrivateLifecycleMethodAgent.class);

        IllegalStateException failure = assertThrows(
                IllegalStateException.class,
                () -> AgentDefinitionValidator.discover(index));

        assertTrue(failure.getMessage().contains("lifecycle methods must not be private"));
        assertTrue(failure.getMessage().contains("perform"));
    }

    @Test
    void acceptsJdkThrowableSubtypeForExceptionHandler() throws IOException {
        Index index = Index.of(JdkExceptionHandlerAgent.class);

        List<AgentDefinitionValidator.AgentDescriptor> agents =
                AgentDefinitionValidator.discover(index);

        assertEquals(1, agents.size());
    }

    @Test
    void acceptsIndexedApplicationExceptionSubtype() throws IOException {
        Index index = Index.of(ApplicationAgentException.class, ApplicationExceptionHandlerAgent.class);

        List<AgentDefinitionValidator.AgentDescriptor> agents =
                AgentDefinitionValidator.discover(index);

        assertEquals(1, agents.size());
    }

    @Test
    void rejectsDefinitelyNonThrowableExceptionHandlerParameter() throws IOException {
        Index index = Index.of(InvalidExceptionHandlerAgent.class);

        IllegalStateException failure = assertThrows(
                IllegalStateException.class,
                () -> AgentDefinitionValidator.discover(index));

        assertTrue(failure.getMessage().contains("must be Throwable or a subtype"));
        assertTrue(failure.getMessage().contains("java.lang.String"));
    }

    @Test
    void inheritsAnnotatedMethodsWhenNotOverridden() throws IOException {
        Index index = Index.of(InheritedTriggerBase.class, InheritedAgent.class);

        List<AgentDefinitionValidator.AgentDescriptor> agents =
                AgentDefinitionValidator.discover(index);

        assertEquals(1, agents.size());
        assertEquals("onInheritedEvent", agents.get(0).triggerMethodName());
    }

    @Test
    void unannotatedOverrideSuppressesInheritedPhaseMethod() throws IOException {
        Index index = Index.of(InheritedTriggerBase.class, OverrideWithoutAnnotationAgent.class);

        IllegalStateException failure = assertThrows(
                IllegalStateException.class,
                () -> AgentDefinitionValidator.discover(index));

        assertTrue(failure.getMessage().contains("expected exactly one effective @Trigger"));
    }

    @Test
    void annotatedOverrideReplacesInheritedPhaseMethod() throws IOException {
        Index index = Index.of(InheritedTriggerBase.class, OverrideWithAnnotationAgent.class);

        List<AgentDefinitionValidator.AgentDescriptor> agents =
                AgentDefinitionValidator.discover(index);

        assertEquals(1, agents.size());
        assertEquals("onInheritedEvent", agents.get(0).triggerMethodName());
    }

    @Test
    void unannotatedGenericOverrideSuppressesInheritedPhaseMethod() throws IOException {
        Index index = Index.of(GenericTriggerBase.class, GenericOverrideAgent.class);

        IllegalStateException failure = assertThrows(
                IllegalStateException.class,
                () -> AgentDefinitionValidator.discover(index));

        assertTrue(failure.getMessage().contains("expected exactly one effective @Trigger"));
    }

    @Agent
    static class ValidAgent {
        @Trigger
        void onEvent(String event) {
        }

        @Decision
        boolean shouldContinue() {
            return true;
        }

        @Action
        void perform() {
        }

        @Outcome
        void finish() {
        }
    }

    @Agent
    static class OrderedExecutionAgent {
        @Trigger
        void onEvent(String event) {}

        @Action(order = 20)
        void orderSecond() {}

        @Decision
        @Priority(1)
        boolean priorityFirst() { return true; }

        @Action
        @Priority(30)
        void priorityThird() {}
    }

    @Agent
    static class MixedOrderingAgent {
        @Trigger
        void onEvent(String event) {
        }

        @Decision(order = 10)
        boolean firstDecision() {
            return true;
        }

        @Action
        void implicitAction() {
        }
    }

    @Agent
    static class ExplicitOrderingAgent {
        @Trigger
        void onEvent(String event) {
        }

        @Decision(order = 0)
        boolean firstDecision() {
            return true;
        }

        @Action(order = 0)
        void secondAction() {
        }

        @Decision
        @Priority(20)
        boolean thirdDecision() {
            return true;
        }
    }

    static class OrderedActionBase {
        @Action(order = 15)
        public void inheritedAction() {
        }
    }

    @Agent
    static class InheritedMixedOrderingAgent extends OrderedActionBase {
        @Trigger
        void onEvent(String event) {
        }

        @Decision
        public boolean inheritedDecision() {
            return true;
        }
    }

    @Agent
    static class PriorityMixedOrderingAgent {
        @Trigger
        void onEvent(String event) {
        }

        @Decision
        @Priority(5)
        boolean firstDecision() {
            return true;
        }

        @Action
        void implicitAction() {
        }
    }

    @Agent
    static class ParameterizedEventAgent {
        @Trigger
        void onEvent(List<String> event) {
        }
    }


    @Agent
    static class ExplicitObservesTriggerAgent {
        @Trigger
        void onEvent(@Observes String event) {
        }
    }

    @Agent
    static class MissingTriggerAgent {
        @Action
        void perform() {
        }
    }

    @Agent
    static class MultipleTriggerAgent {
        @Trigger
        void first(String event) {
        }

        @Trigger
        void second(String event) {
        }
    }

    @Agent
    static class MultiplePhaseAgent {
        @Trigger
        @Action
        void onEvent(String event) {
        }
    }

    @Agent
    static class InvalidTerminalMethodsAgent {
        @Trigger
        void onEvent(String event) {
        }

        @Outcome
        String finish() {
            return "done";
        }

        @OnException
        String recover(RuntimeException failure) {
            return "recovered";
        }
    }

    @Agent
    static class PrivateLifecycleMethodAgent {
        @Trigger
        void onEvent(String event) {
        }

        @Action
        private void perform() {
        }
    }

    @Agent
    static class JdkExceptionHandlerAgent {
        @Trigger
        void onEvent(String event) {
        }

        @OnException
        void recover(IllegalStateException failure) {
        }
    }

    static class ApplicationAgentException extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }

    @Agent
    static class ApplicationExceptionHandlerAgent {
        @Trigger
        void onEvent(String event) {
        }

        @OnException
        void recover(ApplicationAgentException failure) {
        }
    }

    @Agent
    static class InvalidExceptionHandlerAgent {
        @Trigger
        void onEvent(String event) {
        }

        @OnException
        void recover(String failure) {
        }
    }

    static class InheritedTriggerBase {
        @Trigger
        public void onInheritedEvent(String event) {
        }
    }

    @Agent
    static class InheritedAgent extends InheritedTriggerBase {
    }

    @Agent
    static class OverrideWithoutAnnotationAgent extends InheritedTriggerBase {
        @Override
        public void onInheritedEvent(String event) {
        }
    }

    @Agent
    static class OverrideWithAnnotationAgent extends InheritedTriggerBase {
        @Override
        @Trigger
        public void onInheritedEvent(String event) {
        }
    }

    static class GenericTriggerBase<T> {
        @Trigger
        public void onGenericEvent(T event) {
        }
    }

    @Agent
    static class GenericOverrideAgent extends GenericTriggerBase<String> {
        @Override
        public void onGenericEvent(String event) {
        }
    }
}
