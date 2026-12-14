package tech.kayys.andalus.execution.governance;

import jakarta.enterprise.inject.Instance;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DefaultToolPolicyEvaluatorTest {

    @Test
    void deniesWhenNoPolicyBeansAreAvailable() {
        DefaultToolPolicyEvaluator evaluator = new DefaultToolPolicyEvaluator();

        PolicyEvaluationResult result =
                evaluator.evaluateDetailed((PolicyEvaluationContext) null);

        assertTrue(result.isDenied());
        assertEquals("runtime-policy-set-required", result.decision().policyId());
        assertTrue(result.evaluations().isEmpty());
    }

    @Test
    @SuppressWarnings("unchecked")
    void deniesWhenPolicyReturnsNullDecision() {
        ToolPolicy nullDecisionPolicy = (ToolPolicy) Proxy.newProxyInstance(
                ToolPolicy.class.getClassLoader(),
                new Class<?>[] { ToolPolicy.class },
                (proxy, method, args) -> switch (method.getName()) {
                    case "id" -> "null-decision-policy";
                    case "description" -> "Test policy returning no decision";
                    case "priority" -> 10;
                    case "evaluate" -> null;
                    case "toString" -> "null-decision-policy";
                    default -> null;
                });

        Instance<ToolPolicy> instances = (Instance<ToolPolicy>) Proxy.newProxyInstance(
                Instance.class.getClassLoader(),
                new Class<?>[] { Instance.class },
                (proxy, method, args) -> {
                    if ("forEach".equals(method.getName())) {
                        ((Consumer<ToolPolicy>) args[0]).accept(nullDecisionPolicy);
                        return null;
                    }
                    if ("iterator".equals(method.getName())) {
                        return List.of(nullDecisionPolicy).iterator();
                    }
                    return null;
                });

        DefaultToolPolicyEvaluator evaluator = new DefaultToolPolicyEvaluator();
        evaluator.policyInstances = instances;

        PolicyEvaluationResult result =
                evaluator.evaluateDetailed((PolicyEvaluationContext) null);

        assertTrue(result.isDenied());
        assertEquals("null-policy-decision", result.decision().policyId());
        assertEquals(1, result.evaluations().size());
    }
}
