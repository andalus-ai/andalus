package tech.kayys.andalus.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import tech.kayys.andalus.agent.AgentContext;
import tech.kayys.andalus.agent.AgentRequest;
import tech.kayys.andalus.core.AgentDefinition;
import tech.kayys.andalus.extension.Metadata;
import tech.kayys.andalus.spi.agent.AgentIdentity;
import tech.kayys.andalus.provider.ChatMessage;
import tech.kayys.andalus.provider.ConversationSnapshot;
import tech.kayys.andalus.provider.DefaultModelRouter;
import tech.kayys.andalus.provider.Provider;
import tech.kayys.andalus.provider.StreamEvent;
import tech.kayys.andalus.provider.ToolSpec;
import tech.kayys.andalus.provider.routing.RoutingStrategy;
import tech.kayys.andalus.resource.Modality;

class DefaultAgentExecutionConversationCheckpointTest {

    private static final String CONVERSATION_KEY = "andalus.runtime.conversation-snapshot";
    private static final String CURSOR_KEY = AgentContinuationSnapshot.REACT_CURSOR_METADATA_KEY;
    private static final String HOST_REVISION_KEY =
            AgentContinuationSnapshot.HOST_DEFINITION_REVISION_METADATA_KEY;
    private static final String PROVIDER_INVOCATIONS_KEY =
            DefaultAgentExecution.PROVIDER_INVOCATIONS_METADATA_KEY;

    @Test
    void pauseCheckpointContainsTheExactQuiescedConversationTranscript() throws Exception {
        CountDownLatch providerEntered = new CountDownLatch(1);
        CountDownLatch releaseProvider = new CountDownLatch(1);
        Provider provider = new Provider() {
            @Override public String id() { return "openai"; }
            @Override public Set<Modality> supportedModalities() { return Set.of(Modality.TEXT); }

            @Override
            public void streamChat(List<ChatMessage> messages, String systemPrompt, List<ToolSpec> tools,
                    double temperature, int maxTokens, Consumer<StreamEvent> onEvent)
                    throws IOException, InterruptedException {
                providerEntered.countDown();
                if (!releaseProvider.await(5, TimeUnit.SECONDS)) {
                    throw new IOException("test provider was not released");
                }
                onEvent.accept(new StreamEvent.TextDelta("partial answer at safe point"));
                // No MessageStop: the provider stream has quiesced, but the turn is not complete.
            }
        };

        AgentContext context = AgentContext.builder()
                .tenantId("tenant-a")
                .request(AgentRequest.builder().content("summarize the current state").build())
                .build();
        AgentDefinition definition = AgentDefinition.builder()
                .identity(AgentIdentity.of("logical.pause.snapshot"))
                .metadata(Metadata.builder().name("PauseSnapshotAgent").build())
                .build();
        AgentDefinitionRevision hostRevision = new AgentDefinitionRevision(
                "wayang", "tenant-a", "AGENT", "logical.pause.snapshot", 1,
                "a".repeat(64), 1);
        AgentToolExecutionContext toolContext = new AgentToolExecutionContext(
                "exec-conversation-snapshot", "corr-conversation-snapshot", null,
                "tenant-a", "user-a", definition.id().value().asString(),
                AgentToolExecutionContext.PrincipalType.USER, "user-a",
                Set.of(), Set.of(), ExecutionBudget.fast(), null, Map.of(), Map.of(),
                java.time.Instant.now());
        DefaultAgentExecution execution = new DefaultAgentExecution(
                "exec-conversation-snapshot",
                definition,
                context,
                ExecutionBudget.fast(),
                null,
                null,
                null,
                List.of(provider),
                new DefaultModelRouter(RoutingStrategy.ADAPTIVE),
                null,
                null,
                null,
                "tenant-a",
                "user-a",
                null,
                toolContext,
                null,
                hostRevision);

        CompletableFuture<?> active = execution.execute().toCompletableFuture();
        assertTrue(providerEntered.await(5, TimeUnit.SECONDS),
                () -> "provider did not start; status=" + execution.status()
                        + ", activeDone=" + active.isDone()
                        + (active.isDone() ? ", outcome=" + active.handle((r, e) -> e != null ? e.toString() : r).join() : ""));

        Thread releaser = Thread.ofVirtual().start(() -> {
            try {
                Thread.sleep(250);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } finally {
                releaseProvider.countDown();
            }
        });

        execution.pause();
        releaser.join();

        assertEquals(ExecutionStatus.PAUSED, execution.status());
        assertFalse(active.isDone(), "paused execution must not complete as if it had finished");
        ExecutionCheckpoint checkpoint = execution.executionCheckpointStore()
                .load("tenant-a", "exec-conversation-snapshot").orElseThrow();
        Object rawSnapshot = checkpoint.metadata().get(CONVERSATION_KEY);
        assertNotNull(rawSnapshot);

        ConversationSnapshot snapshot = ConversationSnapshot.fromValue(rawSnapshot);
        List<ChatMessage> restored = snapshot.restore(null);
        assertEquals(2, restored.size());
        assertEquals("summarize the current state", restored.get(0).textOnly());
        assertEquals("partial answer at safe point", restored.get(1).textOnly());
        Object rawCursor = checkpoint.metadata().get(CURSOR_KEY);
        assertNotNull(rawCursor);
        AgentContinuationSnapshot.ReactCursor cursor =
                AgentContinuationSnapshot.ReactCursor.fromMetadataValue(rawCursor);
        assertEquals(restored.size(), cursor.turnIndex());
        assertEquals(1L, cursor.stepIndex());
        assertEquals(AgentContinuationSnapshot.SafePoint.BETWEEN_PROVIDER_OPERATIONS, cursor.safePoint());
        assertEquals(null, cursor.pendingOperationId());
        assertEquals(ExecutionStatus.PAUSED, checkpoint.status());
        assertEquals(hostRevision.toMetadataValue(), checkpoint.metadata().get(HOST_REVISION_KEY),
                "pause checkpoint must retain the exact host-owned immutable revision");
        assertEquals("logical.pause.snapshot",
                checkpoint.metadata().get(AgentContinuationSnapshot.LOGICAL_AGENT_ID_METADATA_KEY));
        assertEquals(definition.id().value().asString(),
                checkpoint.metadata().get(AgentContinuationSnapshot.DEFINITION_RESOURCE_ID_METADATA_KEY));
        // Preserve the pre-existing workspace-facing identifier contract.
        assertEquals(definition.id().value().asString(), checkpoint.metadata().get("agentId"));

        Object rawProviderInvocations = checkpoint.metadata().get(PROVIDER_INVOCATIONS_KEY);
        assertNotNull(rawProviderInvocations);
        assertTrue(rawProviderInvocations instanceof Map<?, ?>);
        Map<?, ?> providerInvocationEnvelope = (Map<?, ?>) rawProviderInvocations;
        assertEquals(2, providerInvocationEnvelope.get("schemaVersion"));
        assertTrue(providerInvocationEnvelope.get("invocations") instanceof List<?>);
        List<?> providerInvocationRecords = (List<?>) providerInvocationEnvelope.get("invocations");
        assertEquals(1, providerInvocationRecords.size());
        assertTrue(providerInvocationRecords.get(0) instanceof Map<?, ?>);
        Map<?, ?> providerInvocation = (Map<?, ?>) providerInvocationRecords.get(0);
        assertEquals("pause-conversation-snapshot", providerInvocation.get("providerId"));
        assertEquals("exec-conversation-snapshot", providerInvocation.get("executionId"));
        assertFalse(((String) providerInvocation.get("invocationId")).isBlank());
        assertFalse(((String) providerInvocation.get("modelId")).isBlank());
        assertEquals("", providerInvocation.get("modelRevision"),
                "unknown model revision must remain explicit rather than inferred");
        assertTrue(providerInvocation.get("startedAt") instanceof String);
        assertEquals("COMPLETED", providerInvocation.get("outcome"));
        assertTrue(providerInvocation.get("finishedAt") instanceof String);
        assertEquals("", providerInvocation.get("failureType"));
        assertFalse(providerInvocation.containsKey("prompt"));
        assertFalse(providerInvocation.containsKey("credentials"));
        assertFalse(providerInvocation.containsKey("provider"));
    }
}
