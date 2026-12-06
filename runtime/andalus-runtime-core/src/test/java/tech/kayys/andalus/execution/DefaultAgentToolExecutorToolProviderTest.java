package tech.kayys.andalus.execution;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.Test;

import tech.kayys.andalus.tool.SimpleToolDescriptor;
import tech.kayys.andalus.tool.Tool;
import tech.kayys.andalus.tool.ToolContext;
import tech.kayys.andalus.tool.ToolDescriptor;
import tech.kayys.andalus.tool.ToolInvocation;
import tech.kayys.andalus.tool.ToolProvider;
import tech.kayys.andalus.tool.ToolResult;

/** Contract tests for Framework ToolProvider discovery in the default agent executor. */
class DefaultAgentToolExecutorToolProviderTest {

    @Test
    void combinesCdiToolsAndProviderToolsInStableOrder() {
        Tool direct = tool("direct.read");
        Tool supplied = tool("crm.lookup");

        List<Tool> result = DefaultAgentToolExecutor.collectAvailableTools(
                List.of(direct), List.of(provider(supplied)));

        assertEquals(List.of(direct, supplied), result);
    }

    @Test
    void excludesNamesThatResolveToDifferentImplementations() {
        Tool direct = tool("crm.lookup");
        Tool supplied = tool("crm.lookup");

        List<Tool> result = DefaultAgentToolExecutor.collectAvailableTools(
                List.of(direct), List.of(provider(supplied)));

        assertTrue(result.isEmpty(), "ambiguous model-facing names must fail closed");
    }

    @Test
    void excludesDuplicatesAcrossMultipleProviders() {
        Tool first = tool("shared.action");
        Tool second = tool("shared.action");

        List<Tool> result = DefaultAgentToolExecutor.collectAvailableTools(
                List.of(), List.of(provider(first), provider(second)));

        assertTrue(result.isEmpty());
    }

    @Test
    void sameToolInstanceRepeatedByAProviderIsNotAmbiguous() {
        Tool shared = tool("shared.action");

        List<Tool> result = DefaultAgentToolExecutor.collectAvailableTools(
                List.of(shared), List.of(provider(shared)));

        assertEquals(List.of(shared), result);
    }

    @Test
    void ignoresNullAndInvalidToolEntries() {
        Tool valid = tool("valid.read");
        Tool invalid = new Tool() {
            @Override
            public ToolDescriptor descriptor() {
                return null;
            }

            @Override
            public CompletableFuture<ToolResult> execute(ToolInvocation invocation, ToolContext context) {
                return CompletableFuture.failedFuture(new UnsupportedOperationException());
            }

            @Override
            public tech.kayys.andalus.identity.ResourceId id() {
                return null;
            }

            @Override
            public tech.kayys.andalus.resource.ResourceType type() {
                return null;
            }

            @Override
            public tech.kayys.andalus.extension.Metadata metadata() {
                return null;
            }
        };

        List<Tool> result = DefaultAgentToolExecutor.collectAvailableTools(
                java.util.Arrays.asList(null, invalid, valid),
                List.of(provider((Tool) null)));

        assertEquals(List.of(valid), result);
    }

    private static ToolProvider provider(Tool... tools) {
        return new ToolProvider() {
            @Override
            public List<Tool> getTools() {
                return java.util.Arrays.asList(tools);
            }

            @Override
            public tech.kayys.andalus.identity.ResourceId id() {
                return null;
            }

            @Override
            public tech.kayys.andalus.resource.ResourceType type() {
                return null;
            }

            @Override
            public tech.kayys.andalus.extension.Metadata metadata() {
                return null;
            }
        };
    }

    private static Tool tool(String name) {
        ToolDescriptor descriptor = SimpleToolDescriptor.of(name, name, Map.of());
        return new Tool() {
            @Override
            public ToolDescriptor descriptor() {
                return descriptor;
            }

            @Override
            public CompletableFuture<ToolResult> execute(ToolInvocation invocation, ToolContext context) {
                return CompletableFuture.completedFuture(
                        ToolResult.success(invocation.invocationIdentifier(), Map.of("tool", name),
                                java.time.Duration.ZERO, "test"));
            }

            @Override
            public tech.kayys.andalus.identity.ResourceId id() {
                return descriptor.id();
            }

            @Override
            public tech.kayys.andalus.resource.ResourceType type() {
                return descriptor.type();
            }

            @Override
            public tech.kayys.andalus.extension.Metadata metadata() {
                return descriptor.metadata();
            }
        };
    }
}
