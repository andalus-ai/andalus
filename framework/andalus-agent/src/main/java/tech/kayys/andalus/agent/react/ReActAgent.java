package tech.kayys.andalus.agent.react;

import tech.kayys.andalus.agent.AndalusAgentListener;
import tech.kayys.andalus.provider.ChatMessage;
import tech.kayys.andalus.provider.StreamEvent;
import tech.kayys.andalus.provider.ToolSpec;
import tech.kayys.andalus.resource.ContentPart;
import tech.kayys.andalus.provider.ProviderStreamHandle;
import tech.kayys.andalus.tool.Tool;
import tech.kayys.andalus.tool.ToolInvocation;
import tech.kayys.andalus.tool.ToolResult;
import tech.kayys.andalus.context.api.model.CompiledContext;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * Standard ReAct loop implementation.
 *
 * <p>Execution flow per iteration:
 * <ol>
 *   <li>Optional: checkpoint (saves state before model call)</li>
 *   <li>provider.streamChat — model generates text or requests tool use</li>
 *   <li>On tool call: route through {@link ToolExecutorBridge} (policy pipeline)</li>
 *   <li>On tool result: append to memory + optional checkpoint</li>
 *   <li>Recurse — re-prompt the model with tool results in history</li>
 * </ol>
 */
public class ReActAgent extends BaseReActAgent {

    private final AtomicBoolean cancellationReported = new AtomicBoolean(false);

    private boolean stopIfCancelled(AndalusAgentListener listener) {
        if (cancellationToken == null || !cancellationToken.isCancellationRequested()) {
            return false;
        }
        if (cancellationReported.compareAndSet(false, true)) {
            listener.onError("Execution cancelled.");
        }
        return true;
    }

    @Override
    public void send(String userInput, AndalusAgentListener listener) {
        if (stopIfCancelled(listener)) {
            return;
        }
        if (memory != null) {
            memory.addMessage(ChatMessage.userText(userInput));
        }
        executeLoop(userInput, listener, 0);
    }

    // -------------------------------------------------------------------------
    // Core loop
    // -------------------------------------------------------------------------

    private void executeLoop(String userInput, AndalusAgentListener listener, int stepCount) {
        if (stopIfCancelled(listener)) {
            return;
        }

        // --- Budget guard ---
        int maxSteps = 25;
        if (stepCount >= maxSteps) {
            listener.onError("Execution budget exceeded (" + maxSteps + " steps).");
            return;
        }

        List<ChatMessage> history = memory != null
            ? memory.getHistory()
            : Collections.singletonList(ChatMessage.userText(userInput));

        String effectiveSystemPrompt = systemPromptWithCompiledContext(userInput);

        List<ToolSpec> toolSpecs = tools.stream()
            .map(t -> new ToolSpec(t.descriptor().name(),
                                   t.descriptor().description(),
                                   t.descriptor().inputSchema()))
            .collect(Collectors.toList());

        // --- Pre-model checkpoint ---
        saveCheckpoint();

        // Admission and pause request share the Runtime-owned gate. If a pause
        // wins before admission, no provider operation is started.
        if (pauseBridge != null && !pauseBridge.tryBeginProviderOperation()) {
            if (!pauseBridge.onSafePoint(stepCount)) {
                // The request timed out or its checkpoint commit failed. Continue
                // the same loop position; no provider operation was admitted.
                executeLoop(userInput, listener, stepCount);
            }
            return;
        }

        // Correlate interleaved provider tool events by their exact call IDs.
        AtomicReference<String> stopReason = new AtomicReference<>();
        AtomicBoolean toolExecuted = new AtomicBoolean(false);
        StringBuilder assistantText = new StringBuilder();
        // A provider response may contain several tool calls. Keep their transcript
        // parts together and publish the assistant/tool-result messages only after
        // the complete provider response has quiesced.
        List<String> toolCallOrder = Collections.synchronizedList(new ArrayList<>());
        Map<String, String> toolNamesById = new ConcurrentHashMap<>();
        Map<String, ContentPart> assistantToolUsesById = new ConcurrentHashMap<>();
        Map<String, ContentPart.ToolResult> toolResultsById = new ConcurrentHashMap<>();

        tech.kayys.andalus.provider.ProviderInvocationContext invocation =
                new tech.kayys.andalus.provider.ProviderInvocationContext(
                        provider.id(),
                        java.util.Optional.ofNullable(modelId).filter(value -> !value.isBlank()),
                        java.util.Optional.empty(),
                        java.util.Optional.ofNullable(executionId).filter(value -> !value.isBlank()),
                        java.util.UUID.randomUUID().toString(),
                        java.time.Instant.now());
        if (providerInvocationObserver != null) {
            providerInvocationObserver.accept(invocation);
        }
        notifyInvocationStarted(invocation);
        ProviderStreamHandle stream = null;
        try {
            stream = provider.streamChatCancellable(
                    invocation, history, effectiveSystemPrompt, toolSpecs, 0.7, 4096, event -> {
                if (stopIfCancelled(listener)) {
                    return;
                }
                if (event instanceof StreamEvent.TextDelta textEvent) {
                    listener.onTextDelta(textEvent.text());
                    if (textEvent.text() != null) {
                        assistantText.append(textEvent.text());
                    }

                } else if (event instanceof StreamEvent.ToolUseStart toolCall) {
                    listener.onToolCallStart(toolCall.id(), toolCall.name());
                    toolCallOrder.add(toolCall.id());
                    toolNamesById.put(toolCall.id(), toolCall.name());

                } else if (event instanceof StreamEvent.ToolUseEnd toolEnd) {
                    String toolName = toolNamesById.remove(toolEnd.id());
                    if (handleToolEnd(toolEnd, toolName, userInput, listener, stepCount,
                            assistantText, assistantToolUsesById, toolResultsById)) {
                        toolExecuted.set(true);
                    }

                } else if (event instanceof StreamEvent.MessageStop stopEvent) {
                    // Defer completion until the stream has fully quiesced. A
                    // pause request may arrive while the provider is still emitting.
                    stopReason.set(stopEvent.reason());
                }
            });

            // Polling keeps this synchronous agent API compatible while allowing
            // the execution thread to interrupt the provider worker on cancellation.
            while (true) {
                if (stopIfCancelled(listener)) {
                    stream.cancel();
                    notifyInvocationCancelled(invocation);
                    return;
                }
                try {
                    stream.completion().toCompletableFuture().get(50, TimeUnit.MILLISECONDS);
                    if (stopIfCancelled(listener)) {
                        stream.cancel();
                        notifyInvocationCancelled(invocation);
                        return;
                    }
                    notifyInvocationCompleted(invocation);
                    break;
                } catch (TimeoutException waiting) {
                    // Re-check the execution-scoped cancellation signal.
                } catch (InterruptedException interrupted) {
                    // Nested ReAct iterations run from provider callbacks. Propagate
                    // interruption down to the currently active nested provider stream.
                    stream.cancel();
                    throw interrupted;
                } catch (CancellationException cancelled) {
                    notifyInvocationCancelled(invocation);
                    stopIfCancelled(listener);
                    return;
                } catch (ExecutionException failed) {
                    Throwable cause = failed.getCause();
                    if (cause instanceof CancellationException) {
                        notifyInvocationCancelled(invocation);
                        if (!stopIfCancelled(listener)) {
                            listener.onError("Provider stream cancelled.");
                        }
                        return;
                    }
                    if (cause instanceof IOException io) {
                        throw io;
                    }
                    if (cause instanceof InterruptedException interrupted) {
                        throw interrupted;
                    }
                    throw new IOException("Provider stream failed.", cause);
                }
            }
            if (stopIfCancelled(listener)) {
                return;
            }
            List<ContentPart> assistantParts = new ArrayList<>();
            if (assistantText.length() > 0) {
                assistantParts.add(ContentPart.text(assistantText.toString()));
                assistantText.setLength(0);
            }
            List<ContentPart.ToolResult> orderedToolResults = new ArrayList<>();
            for (String toolCallId : List.copyOf(toolCallOrder)) {
                ContentPart toolUse = assistantToolUsesById.get(toolCallId);
                if (toolUse != null) {
                    assistantParts.add(toolUse);
                }
                ContentPart.ToolResult toolResult = toolResultsById.get(toolCallId);
                if (toolResult != null) {
                    orderedToolResults.add(toolResult);
                }
            }
            if (memory != null && !assistantParts.isEmpty()) {
                memory.addMessage(ChatMessage.assistant(assistantParts));
            }
            if (memory != null && !orderedToolResults.isEmpty()) {
                memory.addMessage(ChatMessage.toolResults(List.copyOf(orderedToolResults)));
            }
            if (toolExecuted.get()) {
                // Persist the complete provider turn after all tool results have
                // been paired with the assistant's grouped tool-use message.
                saveCheckpoint();
            }
            if (pauseBridge != null && pauseBridge.isPauseRequested()
                    && (toolExecuted.get() || stopReason.get() == null)) {
                boolean paused = pauseBridge.onSafePoint(stepCount + 1);
                if (!paused) {
                    // A failed/withdrawn pause must not strand a RUNNING execution.
                    if (toolExecuted.get()) {
                        executeLoop(userInput, listener, stepCount + 1);
                    } else if (stopReason.get() != null) {
                        pauseBridge.onExecutionCompleted();
                        listener.onDone(stopReason.get());
                    } else {
                        // The provider operation has quiesced but did not emit a
                        // terminal event. A failed/withdrawn pause must still
                        // advance the loop instead of stranding RUNNING execution.
                        executeLoop(userInput, listener, stepCount + 1);
                    }
                }
                return;
            }
            if (toolExecuted.get()) {
                executeLoop(userInput, listener, stepCount + 1);
                return;
            }
            String reason = stopReason.get();
            if (reason != null) {
                if (pauseBridge != null) {
                    // A completed final answer wins over a late pause request;
                    // never checkpoint PAUSED while dropping the final response.
                    pauseBridge.onExecutionCompleted();
                }
                listener.onDone(reason);
            }
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                notifyInvocationCancelled(invocation);
                Thread.currentThread().interrupt();
            } else {
                notifyInvocationFailed(invocation, e);
            }
            if (!stopIfCancelled(listener)) {
                listener.onError("Model communication error: " + e.getMessage());
            }
        } catch (CancellationException cancelled) {
            notifyInvocationCancelled(invocation);
            stopIfCancelled(listener);
        } catch (RuntimeException | Error failed) {
            notifyInvocationFailed(invocation, failed);
            throw failed;
        }
    }

    // -------------------------------------------------------------------------
    // Tool handling
    // -------------------------------------------------------------------------

    private boolean handleToolEnd(
            StreamEvent.ToolUseEnd toolEnd,
            String toolName,
            String userInput,
            AndalusAgentListener listener,
            int stepCount,
            StringBuilder assistantText,
            Map<String, ContentPart> assistantToolUsesById,
            Map<String, ContentPart.ToolResult> toolResultsById) {

        if (stopIfCancelled(listener)) {
            return false;
        }

        if (toolName == null) {
            listener.onError("Received ToolUseEnd without a preceding ToolUseStart.");
            return false;
        }

        Map<String, Object> arguments = toolEnd.input().asStringObjectMap();

        // Buffer the provider's tool request. The entire assistant response is
        // emitted as one message so parallel tool-use parts are not split across
        // multiple assistant turns.
        assistantToolUsesById.put(toolEnd.id(), ContentPart.toolUse(toolEnd.id(), toolName, arguments));

        Tool matchingTool = tools.stream()
            .filter(t -> t.descriptor().name().equals(toolName))
            .findFirst()
            .orElse(null);

        if (matchingTool == null) {
            listener.onError("Tool not found: " + toolName);
            return false;
        }
        ToolInvocation invocation = buildInvocation(toolName, arguments);

        try {
            ToolResult result = executeToolViaPolicy(matchingTool, invocation);

            if (stopIfCancelled(listener)) {
                return false;
            }

            listener.onToolResult(toolEnd.id(), toolName, result);

            String resultStr = result.getOutputs() != null ? result.getOutputs().toString() : "";
            toolResultsById.put(toolEnd.id(), (ContentPart.ToolResult) ContentPart.toolResult(
                    toolEnd.id(), resultStr, !result.isSuccess()));
            return true;

        } catch (Exception e) {
            if (!stopIfCancelled(listener)) {
                listener.onError("Tool execution failed [" + toolName + "]: " + e.getMessage());
            }
            return false;
        }
    }

    /**
     * Routes execution through the policy pipeline when a {@link ToolExecutorBridge} is available,
     * otherwise falls back to calling the tool directly.  This keeps the agent usable in tests
     * and headless scenarios where no CDI container is present.
     */
    private ToolResult executeToolViaPolicy(Tool tool, ToolInvocation invocation) throws Exception {
        if (cancellationToken != null && cancellationToken.isCancellationRequested()) {
            throw new java.util.concurrent.CancellationException("Execution cancelled before tool dispatch.");
        }
        if (toolExecutor != null) {
            return toolExecutor.executeViaPolicy(invocation, () -> {
                try {
                    return tool.execute(
                            invocation,
                            toolContext,
                            cancellationToken
                    ).get();
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            }, cancellationToken);
        }
        // Fallback: direct execution (no policy, no retry, no CB).
        return tool.execute(invocation, toolContext, cancellationToken).get();
    }

    // -------------------------------------------------------------------------
    // Checkpointing
    // -------------------------------------------------------------------------

    /**
     * Saves a checkpoint if both a {@link CheckpointBridge} and an execution ID are available.
     * The bridge is provided by {@code DefaultAgentExecution} during wiring.
     */
    private void saveCheckpoint() {
        if (checkpointBridge != null && executionId != null) {
            // We pass a minimal AgentContext snapshot.  Full context injection
            // happens via DefaultAgentExecution; here we just signal the step boundary.
            checkpointBridge.save(executionId, null);
        }
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private ToolInvocation buildInvocation(String toolName, Map<String, Object> arguments) {
        return new ToolInvocation() {
            @Override public String name() { return toolName; }
            @Override public Map<String, Object> arguments() { return arguments; }
            @Override public tech.kayys.andalus.identity.ResourceId id() { return null; }
            @Override public tech.kayys.andalus.extension.Metadata metadata() {
                return tech.kayys.andalus.extension.Metadata.builder().build();
            }
            @Override public tech.kayys.andalus.resource.ResourceType type() {
                return new tech.kayys.andalus.resource.ResourceType.Custom("invocation");
            }
        };
    }

    private String systemPromptWithCompiledContext(String userInput) {
        if (contextCompiler == null || workspace == null || tokenBudget == null) {
            return systemPrompt;
        }
        Optional<Path> targetFile = inferTargetFile(userInput);
        if (targetFile.isEmpty()) {
            return systemPrompt;
        }
        try {
            CompiledContext compiled = contextCompiler.compile(workspace, targetFile.get(), 2, tokenBudget);
            if (compiled.entries().isEmpty()) {
                return systemPrompt;
            }
            String basePrompt = systemPrompt == null ? "" : systemPrompt.stripTrailing();
            return basePrompt
                + "\n\nRelevant source context:\n"
                + compiled.toPromptString();
        } catch (RuntimeException e) {
            return systemPrompt;
        }
    }

    private Optional<Path> inferTargetFile(String userInput) {
        if (userInput == null || userInput.isBlank()) {
            return Optional.empty();
        }
        Path root = workspace.toAbsolutePath().normalize();
        for (String token : userInput.split("\\s+")) {
            String candidate = token.replaceAll("^[`'\"(<\\[]+|[`'\"),>\\].:;]+$", "");
            if (!candidate.endsWith(".java")) {
                continue;
            }
            Path path = root.resolve(candidate).normalize();
            if (path.startsWith(root) && Files.isRegularFile(path)) {
                return Optional.of(path);
            }
        }
        return Optional.empty();
    }
}
