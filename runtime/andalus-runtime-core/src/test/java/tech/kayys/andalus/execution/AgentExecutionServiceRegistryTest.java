package tech.kayys.andalus.execution;

import org.junit.jupiter.api.Test;
import tech.kayys.andalus.agent.AgentContext;
import tech.kayys.andalus.agent.AgentResponse;

import java.lang.reflect.Proxy;
import java.util.concurrent.CompletionStage;

import static org.junit.jupiter.api.Assertions.*;

class AgentExecutionServiceRegistryTest {

    @Test
    void liveExecutionLookupIsScopedByTenantAndExecutionId() {
        AgentExecutionService service = new AgentExecutionService();
        tech.kayys.andalus.execution.AgentExecution execution = execution("exec-1");

        service.registerExecution("tenant-a", execution);

        assertSame(execution, service.findExecution("tenant-a", "exec-1").orElseThrow());
        assertTrue(service.findExecution("tenant-b", "exec-1").isEmpty());
        assertTrue(service.findExecution("tenant-a", "exec-2").isEmpty());
        assertTrue(service.findExecution(null, "exec-1").isEmpty());
        assertTrue(service.findExecution("tenant-a", " ").isEmpty());
    }

    @Test
    void tenantlessExecutionsAreNotPublishedToTenantScopedLookup() {
        AgentExecutionService service = new AgentExecutionService();
        service.registerExecution(null, execution("exec-anonymous"));

        assertTrue(service.findExecution("tenant-a", "exec-anonymous").isEmpty());
    }

    private static tech.kayys.andalus.execution.AgentExecution execution(String id) {
        return (tech.kayys.andalus.execution.AgentExecution) Proxy.newProxyInstance(
                AgentExecutionServiceRegistryTest.class.getClassLoader(),
                new Class<?>[]{tech.kayys.andalus.execution.AgentExecution.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "id" -> id;
                    case "toString" -> "AgentExecution[" + id + "]";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> null;
                });
    }
}
