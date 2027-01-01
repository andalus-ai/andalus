package tech.kayys.andalus.execution;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.logging.Level;
import java.util.logging.Logger;

import tech.kayys.andalus.agent.Agent;
import tech.kayys.andalus.agent.memory.InMemoryChatMessageMemory;
import tech.kayys.andalus.agent.AgentContext;
import tech.kayys.andalus.agent.AgentRequest;
import tech.kayys.andalus.agent.AgentResponse;
import tech.kayys.andalus.agent.PermissionDecision;
import tech.kayys.andalus.agent.AndalusAgentListener;
import tech.kayys.andalus.agent.builder.AgentBuilder;
import tech.kayys.andalus.context.ContextProvider;
import tech.kayys.andalus.core.AgentDefinition;
import tech.kayys.andalus.execution.cache.ExecutionCache;
import tech.kayys.andalus.execution.cache.ExecutionCacheEntry;
import tech.kayys.andalus.execution.AgentToolExecutionContext;
import tech.kayys.andalus.execution.AgentToolExecutionContext.PrincipalType;
import tech.kayys.andalus.execution.governance.ToolBudget;
import tech.kayys.andalus.execution.context.RuntimeContextPlan;
import tech.kayys.andalus.execution.context.RuntimeContextPlanner;
import tech.kayys.andalus.execution.context.DefaultRuntimeContextPlanner;
import tech.kayys.andalus.execution.event.EventLedger;
import tech.kayys.andalus.execution.event.ExecutionEvent;
import tech.kayys.andalus.execution.event.ExecutionEventType;
import tech.kayys.andalus.provider.Provider;
import tech.kayys.andalus.provider.ProviderInvocationContext;
import tech.kayys.andalus.provider.ConversationSnapshot;
import tech.kayys.andalus.provider.routing.InferencePlan;
import tech.kayys.andalus.provider.routing.InferencePolicy;
import tech.kayys.andalus.provider.routing.InferenceRequirements;
import tech.kayys.andalus.provider.routing.ModelRoutingTelemetry;
import tech.kayys.andalus.tool.Tool;
import tech.kayys.andalus.tool.ToolResult;
import tech.kayys.andalus.model.catalog.ModelOrchestrationMetrics;

/**
 * Default implementation of {@link AgentExecution}.
 *
 * <p>Phase 4 enhancement: instead of the Phase 1 stub response, this class now
 * builds a real {@code ReActAgent} from the {@link AgentDefinition}, resolves a
 * {@link Provider}, and drives the full ReAct loop asynchronously.  The streaming
 * callbacks are bridged into a {@link CompletableFuture} that is returned to the
 * caller.</p>
 */
public class DefaultAgentExecution implements AgentExecution {

    private static final Logger LOGGER = Logger.getLogger(DefaultAgentExecution.class.getName());
    static final String PROVIDER_INVOCATIONS_METADATA_KEY = "andalus.runtime.provider-invocations";
    private static final Executor AGENT_POOL =
        Executors.newVirtualThreadPerTaskExecutor();

    private final String id;
    private final AgentDefinition agent;
    /** Immutable host-owned definition coordinate captured at execution creation; null for non-hosted agents. */
    private final AgentDefinitionRevision hostDefinitionRevision;
    private final AgentContext agentContext;
    private final ExecutionBudget budget;
    private final CheckpointStore checkpointStore;
    private final ExecutionCheckpointStore executionCheckpointStore;
    private final AgentToolExecutor toolExecutor;
    /** Providers resolved from CDI — may be empty when running without a provider. */
    private final List<Provider> providers;
    /** Ordered provider-call lifecycle records captured at pause safe points. */
    private final java.util.concurrent.ConcurrentMap<String, ProviderInvocationRecord> providerInvocations =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.concurrent.atomic.AtomicLong providerInvocationSequence = new java.util.concurrent.atomic.AtomicLong();
    
    // Phase 4 components (fully CDI-injected via AgentExecutionService)
    private final tech.kayys.andalus.provider.ModelRouter modelRouter;
    private final RuntimeContextPlanner contextPlanner;
    private final tech.kayys.andalus.memory.manager.MemoryManager memoryManager;

    /** Execution-scoped cache — null when caching is not configured. */
    private final ExecutionCache executionCache;

    /** Tenant / user context for cache key isolation. */
    private final String tenantId;
    private final String userId;
    private final AgentToolExecutionContext toolExecutionContext;

    // Phase 5: Event Ledger — null if not configured (graceful degradation)
    private final EventLedger eventLedger;
    private final ModelOrchestrationMetrics orchestrationMetrics;
    private final ExecutionStateStore stateStore;

    /** Coordinates pause admission and safe-point completion for the active ReAct loop. */
    private final ExecutionPauseCoordinator pauseCoordinator = new ExecutionPauseCoordinator();
    private final Object lifecycleLock = new Object();

    /** Monotonic event sequence counter for this execution. */
    private final java.util.concurrent.atomic.AtomicLong eventSeq = new java.util.concurrent.atomic.AtomicLong();

    private volatile ExecutionStatus status;

    /** One cooperative cancellation signal shared with the ReAct loop and tool executor. */
    private final tech.kayys.andalus.tool.CancellationToken cancellationToken =
            tech.kayys.andalus.tool.CancellationToken.create();

    /** Caller-facing future, completed exceptionally as soon as cancellation wins. */
    private volatile CompletableFuture<AgentResponse> activeFuture;
    private volatile long executionStartedAtMillis;

    public DefaultAgentExecution(
        String id,
        AgentDefinition agent,
        AgentContext agentContext,
        ExecutionBudget budget,
        CheckpointStore checkpointStore,
        AgentToolExecutor toolExecutor,
        List<Provider> providers,
        tech.kayys.andalus.provider.ModelRouter modelRouter,
        RuntimeContextPlanner contextPlanner,
        tech.kayys.andalus.memory.manager.MemoryManager memoryManager,
        ExecutionCache executionCache,
        String tenantId,
        String userId
    ) {
        this(id, agent, agentContext, budget, checkpointStore, null, toolExecutor,
                providers, modelRouter, contextPlanner, memoryManager,
                executionCache, tenantId, userId, null);
    }

    /** Full constructor including Event Ledger. */
    public DefaultAgentExecution(
        String id,
        AgentDefinition agent,
        AgentContext agentContext,
        ExecutionBudget budget,
        CheckpointStore checkpointStore,
        AgentToolExecutor toolExecutor,
        List<Provider> providers,
        tech.kayys.andalus.provider.ModelRouter modelRouter,
        RuntimeContextPlanner contextPlanner,
        tech.kayys.andalus.memory.manager.MemoryManager memoryManager,
        ExecutionCache executionCache,
        String tenantId,
        String userId,
        EventLedger eventLedger
    ) {
        this(id, agent, agentContext, budget, checkpointStore, null, toolExecutor,
                providers, modelRouter, contextPlanner, memoryManager,
                executionCache, tenantId, userId, eventLedger);
    }

    /** Full constructor including ExecutionCheckpointStore and Event Ledger. */
    public DefaultAgentExecution(
        String id,
        AgentDefinition agent,
        AgentContext agentContext,
        ExecutionBudget budget,
        CheckpointStore checkpointStore,
        ExecutionCheckpointStore executionCheckpointStore,
        AgentToolExecutor toolExecutor,
        List<Provider> providers,
        tech.kayys.andalus.provider.ModelRouter modelRouter,
        RuntimeContextPlanner contextPlanner,
        tech.kayys.andalus.memory.manager.MemoryManager memoryManager,
        ExecutionCache executionCache,
        String tenantId,
        String userId,
        EventLedger eventLedger
    ) {
        this(id, agent, agentContext, budget, checkpointStore, executionCheckpointStore,
                toolExecutor, providers, modelRouter, contextPlanner, memoryManager,
                executionCache, tenantId, userId, eventLedger,
                defaultToolExecutionContext(id, agent, tenantId, userId, budget));
    }

    /** Full constructor with immutable tool execution identity and budget. */
    public DefaultAgentExecution(
        String id,
        AgentDefinition agent,
        AgentContext agentContext,
        ExecutionBudget budget,
        CheckpointStore checkpointStore,
        ExecutionCheckpointStore executionCheckpointStore,
        AgentToolExecutor toolExecutor,
        List<Provider> providers,
        tech.kayys.andalus.provider.ModelRouter modelRouter,
        RuntimeContextPlanner contextPlanner,
        tech.kayys.andalus.memory.manager.MemoryManager memoryManager,
        ExecutionCache executionCache,
        String tenantId,
        String userId,
        EventLedger eventLedger,
        AgentToolExecutionContext toolExecutionContext
    ) {
        this(id, agent, agentContext, budget, checkpointStore, executionCheckpointStore,
                toolExecutor, providers, modelRouter, contextPlanner, memoryManager,
                executionCache, tenantId, userId, eventLedger, toolExecutionContext, null, null);
    }

    /** Full constructor with optional model-orchestration instrumentation. */
    public DefaultAgentExecution(
        String id,
        AgentDefinition agent,
        AgentContext agentContext,
        ExecutionBudget budget,
        CheckpointStore checkpointStore,
        ExecutionCheckpointStore executionCheckpointStore,
        AgentToolExecutor toolExecutor,
        List<Provider> providers,
        tech.kayys.andalus.provider.ModelRouter modelRouter,
        RuntimeContextPlanner contextPlanner,
        tech.kayys.andalus.memory.manager.MemoryManager memoryManager,
        ExecutionCache executionCache,
        String tenantId,
        String userId,
        EventLedger eventLedger,
        AgentToolExecutionContext toolExecutionContext,
        ModelOrchestrationMetrics orchestrationMetrics
    ) {
        this(id, agent, agentContext, budget, checkpointStore, executionCheckpointStore,
                toolExecutor, providers, modelRouter, contextPlanner, memoryManager,
                executionCache, tenantId, userId, eventLedger, toolExecutionContext,
                orchestrationMetrics, null);
    }

    /** Full constructor with optional model instrumentation and host-owned definition revision. */
    public DefaultAgentExecution(
        String id,
        AgentDefinition agent,
        AgentContext agentContext,
        ExecutionBudget budget,
        CheckpointStore checkpointStore,
        ExecutionCheckpointStore executionCheckpointStore,
        AgentToolExecutor toolExecutor,
        List<Provider> providers,
        tech.kayys.andalus.provider.ModelRouter modelRouter,
        RuntimeContextPlanner contextPlanner,
        tech.kayys.andalus.memory.manager.MemoryManager memoryManager,
        ExecutionCache executionCache,
        String tenantId,
        String userId,
        EventLedger eventLedger,
        AgentToolExecutionContext toolExecutionContext,
        ModelOrchestrationMetrics orchestrationMetrics,
        AgentDefinitionRevision hostDefinitionRevision
    ) {
        this(id, agent, agentContext, budget, checkpointStore, executionCheckpointStore,
                toolExecutor, providers, modelRouter, contextPlanner, memoryManager,
                executionCache, tenantId, userId, eventLedger, toolExecutionContext,
                orchestrationMetrics, hostDefinitionRevision, null);
    }

    /** Full constructor with optional atomic lifecycle persistence. */
    public DefaultAgentExecution(
        String id,
        AgentDefinition agent,
        AgentContext agentContext,
        ExecutionBudget budget,
        CheckpointStore checkpointStore,
        ExecutionCheckpointStore executionCheckpointStore,
        AgentToolExecutor toolExecutor,
        List<Provider> providers,
        tech.kayys.andalus.provider.ModelRouter modelRouter,
        RuntimeContextPlanner contextPlanner,
        tech.kayys.andalus.memory.manager.MemoryManager memoryManager,
        ExecutionCache executionCache,
        String tenantId,
        String userId,
        EventLedger eventLedger,
        AgentToolExecutionContext toolExecutionContext,
        ModelOrchestrationMetrics orchestrationMetrics,
        AgentDefinitionRevision hostDefinitionRevision,
        ExecutionLifecycleTransaction lifecycleTransaction
    ) {
        this.id = id;
        this.agent = agent;
        this.agentContext = agentContext;
        this.budget = budget;
        this.checkpointStore = checkpointStore;
        this.executionCheckpointStore = executionCheckpointStore != null
                ? executionCheckpointStore
                : new InMemoryExecutionCheckpointStore();
        this.toolExecutor = toolExecutor;
        this.providers = providers != null ? new ArrayList<>(providers) : new ArrayList<>();

        // Phase 4: All components are now CDI-injected; fall back to defaults only here.
        this.modelRouter = modelRouter != null ? modelRouter : new tech.kayys.andalus.provider.DefaultModelRouter();
        this.contextPlanner = contextPlanner != null ? contextPlanner : new DefaultRuntimeContextPlanner();
        this.memoryManager = memoryManager;
        this.executionCache = executionCache;
        this.tenantId = tenantId;
        this.userId = userId;
        this.toolExecutionContext = java.util.Objects.requireNonNull(toolExecutionContext, "toolExecutionContext");
        if (hostDefinitionRevision != null
                && (agent == null || agent.identity() == null
                || !hostDefinitionRevision.definitionId().equals(agent.identity().id())
                || tenantId == null || !tenantId.equals(hostDefinitionRevision.tenantId()))) {
            throw new IllegalArgumentException(
                    "Host definition revision must match the execution tenant and logical agent identity");
        }
        this.hostDefinitionRevision = hostDefinitionRevision;
        this.eventLedger = eventLedger;
        this.orchestrationMetrics = orchestrationMetrics;
        DefaultExecutionStateStore lifecycleStateStore =
                new DefaultExecutionStateStore(checkpointStore, eventLedger, this.executionCheckpointStore,
                        tenantId != null && !tenantId.isBlank()
                                ? tenantId : ExecutionCheckpointStore.LEGACY_TENANT_ID,
                        lifecycleTransaction);
        this.stateStore = lifecycleStateStore;
        var cp = this.executionCheckpointStore.load(
                tenantId != null && !tenantId.isBlank()
                        ? tenantId : ExecutionCheckpointStore.LEGACY_TENANT_ID, id);
        if (cp.isPresent()) {
            AgentExecutionState restored = lifecycleStateStore.restore(cp.get());
            this.status = restored.status();
        } else {
            AgentExecutionState existingState = this.stateStore.get(id);
            this.status = existingState != null ? existingState.status() : ExecutionStatus.PENDING;
        }
    }

    /** Backwards-compatible constructor without providers (integration tests, resume). */
    public DefaultAgentExecution(
        String id,
        AgentDefinition agent,
        AgentContext agentContext,
        ExecutionBudget budget,
        CheckpointStore checkpointStore,
        AgentToolExecutor toolExecutor
    ) {
        this(id, agent, agentContext, budget,
             checkpointStore, null, toolExecutor, List.of(), null, null, null, null, null, null, null);
    }

    @Override
    public String id() { return id; }

    @Override
    public AgentContext agentContext() { return agentContext; }

    @Override
    public ExecutionStatus status() { return status; }

    public ExecutionStateStore stateStore() { return stateStore; }

    public ExecutionCheckpointStore executionCheckpointStore() { return executionCheckpointStore; }

    // -------------------------------------------------------------------------
    // Core execution — drives the ReAct loop
    // -------------------------------------------------------------------------

    @Override
    public CompletionStage<AgentResponse> execute() {
        this.executionStartedAtMillis = System.currentTimeMillis();
        stateStore.transitionStatus(id, ExecutionStatus.PENDING, ExecutionStatus.RUNNING);
        this.status = ExecutionStatus.RUNNING;

        // Phase 5: Record execution start
        stateStore.transition(id, ExecutionPhase.INPUT,
            java.util.Map.of("agentId", id, "tenantId", tenantId != null ? tenantId : "*"));

        CompletableFuture<AgentResponse> future = new CompletableFuture<>();
        this.activeFuture = future;
        if (cancellationToken.isCancellationRequested()) {
            completeCancelled(future);
            return future;
        }

        AGENT_POOL.execute(() -> {
            try {
                runAgentLoop(future);
            } catch (Throwable t) {
                stateStore.fail(id, t);
                AgentExecutionState outcome = stateStore.get(id);
                this.status = outcome.status();
                if (outcome.status() == ExecutionStatus.CANCELLED) {
                    completeCancelled(future);
                } else if (outcome.status() == ExecutionStatus.FAILED
                        || outcome.status() == ExecutionStatus.ERROR
                        || outcome.status() == ExecutionStatus.TIMEOUT) {
                    future.completeExceptionally(t);
                }
            }
        });

        return future;
    }

    private void runAgentLoop(CompletableFuture<AgentResponse> future) {
        throwIfCancellationRequested();

        // Derive the prompt from AgentRequest or fall back to empty string.
        AgentRequest request = agentContext.request();
        String prompt = (request != null && request.content() != null)
            ? request.content()
            : "";

        if (prompt.isBlank()) {
            stubComplete(future, "Empty prompt; returning stub response.");
            return;
        }

        // --- Phase 3: Memory Manager ---
        throwIfCancellationRequested();
        stateStore.transition(id, ExecutionPhase.MEMORY, java.util.Map.of());
        if (memoryManager != null) {
            try {
                String recalledMemory = memoryManager.recallContext(prompt).toCompletableFuture().join();
                if (recalledMemory != null && !recalledMemory.isBlank()) {
                    prompt = recalledMemory + "\n\n" + prompt;
                    stateStore.transition(id, ExecutionPhase.MEMORY,
                        java.util.Map.of("chars", recalledMemory.length()));
                }
            } catch (Exception e) {
                LOGGER.log(Level.WARNING, "Memory recall failed", e);
            }
        }

        throwIfCancellationRequested();

        // --- Phase 3: Model Router & Inference Planning ---
        stateStore.transition(id, ExecutionPhase.INFERENCE, java.util.Map.of());
        Provider provider = null;
        InferencePlan inferencePlan = null;
        final long inferenceStartTime = System.currentTimeMillis();
        try {
            long contextTokens = budget != null ? budget.contextTokens() : 8192;
            boolean requiresToolCalling = (toolExecutor instanceof AgentToolExecutor.ToolAware ta
                    && !AgentToolAllowList.filter(ta.availableTools(), AgentToolAllowList.of(agent)).isEmpty());
            boolean requiresReasoning = (agent != null && agent.reasoner() != null);
            InferenceRequirements requirements = InferenceRequirements.of(
                    java.util.Set.of(tech.kayys.andalus.resource.Modality.TEXT),
                    requiresToolCalling,
                    requiresReasoning,
                    contextTokens
            );
            InferencePolicy policy = mapBudgetToPolicy(budget);

            inferencePlan = modelRouter.plan(request, agent, requirements, policy, providers);
            if (orchestrationMetrics != null) {
                orchestrationMetrics.routingDecision(
                        ModelOrchestrationMetrics.RoutingMode.RUNTIME,
                        ModelOrchestrationMetrics.RoutingOutcome.SELECTED);
            }
            provider = inferencePlan.selectedProvider();
            final String providerName = provider.getClass().getSimpleName();
            final String modelName = inferencePlan.selectedModel();

            stateStore.transition(id, ExecutionPhase.INFERENCE,
                java.util.Map.of(
                    "provider", providerName,
                    "model", modelName,
                    "reason", inferencePlan.decisionReason() != null ? inferencePlan.decisionReason() : "",
                    "estimatedCost", String.format("$%.4f", inferencePlan.estimatedCost()),
                    "fallbacks", String.valueOf(inferencePlan.fallbackTargets().size())
                ));
        } catch (Exception e) {
            if (orchestrationMetrics != null) {
                orchestrationMetrics.routingDecision(
                        ModelOrchestrationMetrics.RoutingMode.RUNTIME,
                        ModelOrchestrationMetrics.RoutingOutcome.ROUTING_ERROR);
            }
            RuntimeException routingFailure = new RuntimeException("Routing failed: " + e.getMessage(), e);
            stateStore.fail(id, routingFailure);
            AgentExecutionState outcome = stateStore.get(id);
            this.status = outcome.status();
            if (outcome.status() == ExecutionStatus.CANCELLED) {
                completeCancelled(future);
            } else {
                future.completeExceptionally(routingFailure);
            }
            return;
        }
        final InferencePlan activePlan = inferencePlan;

        throwIfCancellationRequested();

        // --- Phase 4: Runtime Context Planner ---
        stateStore.transition(id, ExecutionPhase.CONTEXT, java.util.Map.of());
        if (contextPlanner != null) {
            try {
                RuntimeContextPlan ctxPlan = contextPlanner.planContext(
                    agentContext, budget, List.of(), prompt
                );
                tech.kayys.andalus.context.ContextData cd = ctxPlan.getContextData();
                if (cd != null && !cd.isEmpty()) {
                    StringBuilder ctx = new StringBuilder();
                    if (!cd.documents().isEmpty()) {
                        cd.documents().forEach(doc -> {
                            if (doc != null && doc.content() != null) ctx.append(doc.content()).append("\n");
                        });
                    }
                    if (cd.knowledge() != null && !cd.knowledge().isEmpty()) {
                        ctx.append("### Relevant Knowledge Evidence:\n");
                        cd.knowledge().forEach(k -> {
                            if (k != null) ctx.append("- ").append(k.toString()).append("\n");
                        });
                    }
                    if (!ctx.isEmpty()) prompt = ctx + "\n" + prompt;
                }
                stateStore.transition(id, ExecutionPhase.CONTEXT,
                    java.util.Map.of(
                        "tokenUsage",  ctxPlan.getTokenUsage(),
                        "providers",   ctxPlan.getContributingProviders().toString()
                    ));
            } catch (Exception e) {
                LOGGER.log(Level.WARNING, "Context planning failed, continuing with raw prompt", e);
            }
        }

        throwIfCancellationRequested();

        // Resolve tools from the tool executor if available.
        // The agent definition's own tool list, when it has one, narrows the deployment's global tool set (offered and callable).
        java.util.Set<String> allowedTools = AgentToolAllowList.of(agent);
        List<Tool> tools = new ArrayList<>();
        if (toolExecutor instanceof AgentToolExecutor.ToolAware ta) {
            tools.addAll(AgentToolAllowList.filter(ta.availableTools(), allowedTools));
        }

        // Extract optional system prompt from agent metadata.
        String systemPrompt = (agent != null && agent.goal() != null)
            ? agent.goal()
            : "You are a helpful AI assistant.";

        // All tool calls must pass through the governed executor. The bridge
        // only permits direct fallback when the executor explicitly returns
        // ExecuteTool; approval and unknown decisions are refusals.
        tech.kayys.andalus.agent.react.BaseReActAgent.ToolExecutorBridge policyBridge =
            ToolPolicyBridge.of(toolExecutor, toolExecutionContext, cancellationToken, allowedTools);

        // Checkpoint bridge: persists agent context before/after each model step.
        tech.kayys.andalus.agent.react.BaseReActAgent.CheckpointBridge cpBridge =
            (execId, ctx) -> {
                AgentContext snapshot = ctx != null ? ctx : agentContext;
                if (snapshot == null) {
                    return;
                }
                // Persist lifecycle metadata (tenant, user, agent and principal)
                // with the authoritative checkpoint before updating the legacy
                // AgentContext-only compatibility store.
                checkpoint(execId, snapshot);
                if (checkpointStore != null) {
                    checkpointStore.save(execId, snapshot);
                }
            };

        // Build the ReActAgent.
        Provider executionProvider = orchestrationMetrics == null
                ? provider
                : new tech.kayys.andalus.model.catalog.InstrumentedProvider(provider, orchestrationMetrics);
        Agent reactAgent = AgentBuilder.create("react")
            .withProvider(executionProvider)
            .withMemory(new InMemoryChatMessageMemory())
            // The Framework creates a distinct invocation ID for each actual
            // provider stream. Supply the exact model selected by this plan.
            .withModelId(activePlan.selectedModel())
            .withSystemPrompt(systemPrompt)
            .withTools(tools)
            .withAutoApproveTools(true)
            .withToolExecutor(policyBridge)
            .withCancellationToken(cancellationToken)
            .withCheckpointBridge(cpBridge, id)
            .build();

        if (reactAgent instanceof tech.kayys.andalus.agent.react.BaseReActAgent baseReActAgent) {
            baseReActAgent.setProviderInvocationLifecycleObserver(new tech.kayys.andalus.agent.react.BaseReActAgent.ProviderInvocationLifecycleObserver() {
                @Override public void onStarted(ProviderInvocationContext invocation) {
                    providerInvocations.putIfAbsent(invocation.invocationId(), ProviderInvocationRecord.started(
                            providerInvocationSequence.incrementAndGet(), invocation));
                }
                @Override public void onCompleted(ProviderInvocationContext invocation, java.time.Instant at) {
                    finishProviderInvocation(invocation, ProviderInvocationOutcome.COMPLETED, at, "");
                }
                @Override public void onFailed(ProviderInvocationContext invocation, java.time.Instant at, String type) {
                    finishProviderInvocation(invocation, ProviderInvocationOutcome.FAILED, at, type);
                }
                @Override public void onCancelled(ProviderInvocationContext invocation, java.time.Instant at) {
                    finishProviderInvocation(invocation, ProviderInvocationOutcome.CANCELLED, at, "");
                }
            });
            baseReActAgent.setPauseBridge(new tech.kayys.andalus.agent.react.BaseReActAgent.PauseBridge() {
                @Override
                public boolean tryBeginProviderOperation() {
                    return pauseCoordinator.tryBeginProviderOperation();
                }

                @Override
                public boolean isPauseRequested() {
                    return pauseCoordinator.isPauseRequested();
                }

                @Override
                public boolean onSafePoint(int completedModelSteps) {
                    return pauseCoordinator.reachSafePoint(
                            completedModelSteps,
                            step -> DefaultAgentExecution.this.commitPauseAtSafePoint(step, reactAgent));
                }

                @Override
                public void onExecutionCompleted() {
                    pauseCoordinator.completeExecution();
                }
            });
        }

        // Buffer accumulated text for the final response content.
        StringBuilder contentBuffer = new StringBuilder();

        // Drive the loop via AndalusAgentListener callbacks.
        reactAgent.send(prompt, new AndalusAgentListener() {

            @Override
            public void onTextDelta(String text) {
                contentBuffer.append(text);
            }

            @Override
            public void onToolCallStart(String callId, String name) {
                // No buffering needed — tool execution handled inside ReActAgent.
            }

            @Override
            public void onToolCallReady(String callId, String name, java.util.Map<String, Object> input) {
                // Visibility hook — no action required here.
            }

            @Override
            public void onToolPermissionNeeded(String callId, String name,
                    java.util.Map<String, Object> input, Consumer<PermissionDecision> responder) {
                // Auto-approve all tools in headless/CI mode.
                responder.accept(PermissionDecision.APPROVE_ONCE);
            }

            @Override
            public void onToolResult(String callId, String name, ToolResult result) {
                // Visibility hook — the ReActAgent has already appended the result to history.
            }

            @Override
            public void onUsage(int inputTokens, int outputTokens) {
                if (orchestrationMetrics != null && inputTokens >= 0 && outputTokens >= 0) {
                    orchestrationMetrics.tokenUsage(inputTokens, outputTokens);
                }
                if (activePlan != null) {
                    long latency = System.currentTimeMillis() - inferenceStartTime;
                    ModelRoutingTelemetry.getInstance().recordSuccess(
                            activePlan.selectedModel(),
                            latency,
                            (long) inputTokens + outputTokens
                    );
                }
            }

            @Override
            public void onDone(String stopReason) {
                AgentResponse response = AgentResponse.builder()
                    .id(id)
                    .success(true)
                    .content(contentBuffer.toString())
                    .metadata("stopReason", stopReason)
                    .build();

                stateStore.complete(id, response);
                AgentExecutionState outcome = stateStore.get(id);
                DefaultAgentExecution.this.status = outcome.status();
                if (outcome.status() == ExecutionStatus.CANCELLED) {
                    completeCancelled(future);
                    return;
                }
                if (outcome.status() != ExecutionStatus.COMPLETED) {
                    return;
                }
                recordAgentExecution(ModelOrchestrationMetrics.ExecutionOutcome.SUCCESS, executionStartedAtMillis);

                checkpoint(id, agentContext);
                if (checkpointStore != null) {
                    checkpointStore.save(id, agentContext);
                }

                // Collect cache entry IDs for this execution (traceability).
                java.util.List<String> cacheEntryIds = java.util.List.of();
                if (executionCache != null) {
                    cacheEntryIds = executionCache.listByExecution(id)
                            .stream()
                            .map(ExecutionCacheEntry::cacheId)
                            .collect(java.util.stream.Collectors.toList());
                }
                response = AgentResponse.builder()
                    .id(id)
                    .success(true)
                    .content(contentBuffer.toString())
                    .metadata("stopReason", stopReason)
                    .metadata("cacheEntryCount", String.valueOf(cacheEntryIds.size()))
                    .build();

                if (memoryManager != null && request != null && request.content() != null) {
                    memoryManager.storeInteraction(request.content(), response.content());
                }
                future.complete(response);
            }

            @Override
            public void onError(String message) {
                stateStore.fail(id, new RuntimeException(message));
                AgentExecutionState outcome = stateStore.get(id);
                DefaultAgentExecution.this.status = outcome.status();
                if (outcome.status() == ExecutionStatus.CANCELLED) {
                    completeCancelled(future);
                    return;
                }
                if (outcome.status() == ExecutionStatus.TIMEOUT) {
                    recordAgentExecution(ModelOrchestrationMetrics.ExecutionOutcome.TIMEOUT, executionStartedAtMillis);
                } else if (outcome.status() == ExecutionStatus.FAILED || outcome.status() == ExecutionStatus.ERROR) {
                    recordAgentExecution(ModelOrchestrationMetrics.ExecutionOutcome.FAILURE, executionStartedAtMillis);
                }
                if (outcome.status() != ExecutionStatus.FAILED
                        && outcome.status() != ExecutionStatus.ERROR
                        && outcome.status() != ExecutionStatus.TIMEOUT) {
                    return;
                }

                AgentResponse response = AgentResponse.builder()
                    .id(id)
                    .success(false)
                    .error(message)
                    .build();
                future.complete(response);
            }
        });
    }

    private void recordAgentExecution(ModelOrchestrationMetrics.ExecutionOutcome outcome, long startedAtMillis) {
        if (orchestrationMetrics != null) {
            orchestrationMetrics.agentExecution(
                    outcome,
                    java.time.Duration.ofMillis(Math.max(0L, System.currentTimeMillis() - startedAtMillis)));
        }
    }

    /** Returns a completed stub response — used when a real execution cannot be performed. */
    private void stubComplete(CompletableFuture<AgentResponse> future, String reason) {
        AgentResponse response = AgentResponse.builder()
            .id(id)
            .success(true)
            .content(reason)
            .build();
        stateStore.complete(id, response);
        AgentExecutionState outcome = stateStore.get(id);
        this.status = outcome.status();
        if (outcome.status() == ExecutionStatus.CANCELLED) {
            completeCancelled(future);
            return;
        }
        if (outcome.status() != ExecutionStatus.COMPLETED) {
            return;
        }
        checkpoint(id, agentContext);
        if (checkpointStore != null) {
            checkpointStore.save(id, agentContext);
        }
        future.complete(response);
    }

    private void checkpoint(String executionId, AgentContext snapshot) {
        if (stateStore == null || snapshot == null) {
            return;
        }
        java.util.Map<String, Object> metadata = new java.util.HashMap<>();
        putIfPresent(metadata, "tenantId", toolExecutionContext.tenantId());
        putIfPresent(metadata, "userId", toolExecutionContext.userId());
        putIfPresent(metadata, "agentId", toolExecutionContext.agentId());
        putAgentIdentityMetadata(metadata);
        putHostDefinitionRevisionMetadata(metadata);
        putIfPresent(metadata, "principalType", toolExecutionContext.principalType().name());
        putIfPresent(metadata, "principalId", toolExecutionContext.principalId());
        stateStore.checkpoint(executionId, snapshot, metadata);
    }

    private void putHostDefinitionRevisionMetadata(java.util.Map<String, Object> metadata) {
        if (hostDefinitionRevision != null) {
            metadata.put(AgentContinuationSnapshot.HOST_DEFINITION_REVISION_METADATA_KEY,
                    hostDefinitionRevision.toMetadataValue());
        }
    }

    private void putAgentIdentityMetadata(java.util.Map<String, Object> metadata) {
        // Keep the legacy agentId/workspace key untouched. These fields make
        // the logical agent key and generated resource instance ID explicit.
        metadata.put(AgentContinuationSnapshot.LOGICAL_AGENT_ID_METADATA_KEY, agent.identity().id());
        metadata.put(AgentContinuationSnapshot.DEFINITION_RESOURCE_ID_METADATA_KEY,
                agent.id().value().asString());
    }

    private static void putIfPresent(java.util.Map<String, Object> metadata, String key, Object value) {
        if (value != null) {
            metadata.put(key, value);
        }
    }

    private void throwIfCancellationRequested() {
        if (cancellationToken.isCancellationRequested()) {
            throw new CancellationException("Execution cancelled: " + id);
        }
    }

    private void signalCancellation() {
        cancellationToken.cancel();
        CompletableFuture<AgentResponse> future = activeFuture;
        if (future != null) {
            completeCancelled(future);
        }
    }

    private void completeCancelled(CompletableFuture<AgentResponse> future) {
        if (future.completeExceptionally(new CancellationException("Execution cancelled: " + id))) {
            recordAgentExecution(ModelOrchestrationMetrics.ExecutionOutcome.CANCELLED, executionStartedAtMillis);
        }
    }

    // -------------------------------------------------------------------------
    // Synchronous convenience
    // -------------------------------------------------------------------------

    @Override
    public AgentResponse executeSync() {
        try {
            return execute().toCompletableFuture().join();
        } catch (Exception e) {
            this.status = ExecutionStatus.FAILED;
            return AgentResponse.builder()
                .id(id)
                .success(false)
                .error(e.getMessage())
                .build();
        }
    }

    @Override
    public AgentResponse join() {
        if (status == ExecutionStatus.COMPLETED
                || status == ExecutionStatus.FAILED
                || status == ExecutionStatus.CANCELLED) {
            return AgentResponse.builder()
                .id(id)
                .success(status == ExecutionStatus.COMPLETED)
                .build();
        }
        return executeSync();
    }

    // -------------------------------------------------------------------------
    // Lifecycle controls
    // -------------------------------------------------------------------------

    @Override
    public void pause() {
        if (this.status != ExecutionStatus.RUNNING) {
            return;
        }

        CompletableFuture<Integer> safePoint = pauseCoordinator.requestPause();
        try {
            safePoint.get(30, java.util.concurrent.TimeUnit.SECONDS);
        } catch (java.util.concurrent.TimeoutException timeout) {
            if (pauseCoordinator.cancelPendingRequest()) {
                throw new IllegalStateException(
                        "Timed out waiting for the ReAct loop to reach a safe pause point; pause request was withdrawn.",
                        timeout);
            }
            // The safe-point commit has already started. Let its authoritative
            // checkpoint/status decision finish rather than racing it with timeout.
            awaitPauseCommit(safePoint);
        } catch (InterruptedException interrupted) {
            if (pauseCoordinator.cancelPendingRequest()) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted while waiting for a safe pause point.", interrupted);
            }
            awaitPauseCommit(safePoint);
            Thread.currentThread().interrupt();
        } catch (java.util.concurrent.ExecutionException failed) {
            throw new IllegalStateException("Could not commit a safe pause checkpoint.", failed.getCause());
        }
    }

    private void awaitPauseCommit(CompletableFuture<Integer> safePoint) {
        try {
            safePoint.get();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while committing a safe pause point.", interrupted);
        } catch (java.util.concurrent.ExecutionException failed) {
            throw new IllegalStateException("Could not commit a safe pause checkpoint.", failed.getCause());
        }
    }

    /**
     * Commits a PAUSED checkpoint only after ReAct has completed the provider
     * stream and any tool callback for the current model step.
     */
    private void commitPauseAtSafePoint(int completedModelSteps, Agent activeAgent) {
        synchronized (lifecycleLock) {
            AgentExecutionState current = stateStore.get(id);
            if (current.status() != ExecutionStatus.RUNNING) {
                throw new InvalidExecutionTransitionException(id, current.status(), ExecutionStatus.PAUSED);
            }

            java.util.Map<String, Object> metadata = new java.util.LinkedHashMap<>();
            putIfPresent(metadata, "tenantId", toolExecutionContext.tenantId());
            putIfPresent(metadata, "userId", toolExecutionContext.userId());
            putIfPresent(metadata, "agentId", toolExecutionContext.agentId());
            putAgentIdentityMetadata(metadata);
            putIfPresent(metadata, "principalType", toolExecutionContext.principalType().name());
            putIfPresent(metadata, "principalId", toolExecutionContext.principalId());
            metadata.put("andalus.runtime.react-safe-point", java.util.Map.of(
                    "schemaVersion", 1,
                    "completedModelSteps", completedModelSteps,
                    "boundary", "BETWEEN_PROVIDER_OPERATIONS",
                    "continuationRestorationAvailable", false));

            // Persist the intended PAUSED snapshot before publishing PAUSED in
            // the live lifecycle projection. Preserve the current attempt ID.
            ExecutionAttemptId attemptId = executionCheckpointStore.load(
                    tenantId != null && !tenantId.isBlank()
                            ? tenantId : ExecutionCheckpointStore.LEGACY_TENANT_ID, id)
                    .filter(previous -> previous.attempt() == current.attempt())
                    .map(ExecutionCheckpoint::attemptId)
                    .orElseGet(ExecutionAttemptId::create);
            if (agentContext == null) {
                throw new IllegalStateException("Cannot pause an execution without an AgentContext checkpoint.");
            }
            if (!(activeAgent instanceof tech.kayys.andalus.agent.react.BaseReActAgent reactAgent)
                    || reactAgent.getMemory() == null) {
                throw new IllegalStateException("Cannot pause without an active ReAct conversation memory.");
            }
            ConversationSnapshot conversation = ConversationSnapshot.capture(
                    reactAgent.getMemory().getHistory(), null);
            metadata.put("andalus.runtime.conversation-snapshot", conversation.toValue());

            // The cursor records the exact post-capture transcript boundary and
            // completed provider-step count. It is descriptive state only; exact
            // dependency resolution and a continuation entry point remain absent.
            AgentContinuationSnapshot.ReactCursor reactCursor =
                    new AgentContinuationSnapshot.ReactCursor(
                            conversation.messages().size(),
                            completedModelSteps,
                            AgentContinuationSnapshot.SafePoint.BETWEEN_PROVIDER_OPERATIONS,
                            null);
            metadata.put(AgentContinuationSnapshot.REACT_CURSOR_METADATA_KEY,
                    reactCursor.toMetadataValue());
            metadata.put(PROVIDER_INVOCATIONS_METADATA_KEY, java.util.Map.of(
                    "schemaVersion", 2,
                    "invocations", providerInvocations.values().stream()
                            .sorted(java.util.Comparator.comparingLong(ProviderInvocationRecord::sequence))
                            .map(DefaultAgentExecution::providerInvocationMetadata)
                            .toList()));
            putHostDefinitionRevisionMetadata(metadata);

            ExecutionCheckpoint pausedCheckpoint = new ExecutionCheckpoint(
                    ExecutionCheckpointId.create(), id, ExecutionStatus.PAUSED,
                    current.phase(), current.attempt(), attemptId, completedModelSteps,
                    agentContext, java.time.Instant.now(), metadata);
            executionCheckpointStore.save(
                    tenantId != null && !tenantId.isBlank()
                            ? tenantId : ExecutionCheckpointStore.LEGACY_TENANT_ID, pausedCheckpoint);

            try {
                stateStore.transitionStatus(id, ExecutionStatus.RUNNING, ExecutionStatus.PAUSED);
            } catch (RuntimeException transitionFailure) {
                // DefaultExecutionStateStore publishes its in-memory CAS before
                // appending the secondary event. Reconcile that case: the durable
                // PAUSED checkpoint already exists and must remain the authority.
                if (stateStore.get(id).status() != ExecutionStatus.PAUSED) {
                    throw transitionFailure;
                }
                LOGGER.log(Level.WARNING,
                        "Execution " + id + " reached PAUSED, but lifecycle event append failed.",
                        transitionFailure);
            }
            this.status = ExecutionStatus.PAUSED;

            // Refresh the state-store checkpoint pointer. The first PAUSED
            // checkpoint remains authoritative if this secondary write fails.
            try {
                stateStore.checkpoint(id, agentContext, metadata);
            } catch (RuntimeException checkpointIndexFailure) {
                LOGGER.log(Level.WARNING,
                        "PAUSED checkpoint committed for execution " + id
                                + ", but lifecycle checkpoint index refresh failed.",
                        checkpointIndexFailure);
            }
            if (checkpointStore != null) {
                try {
                    checkpointStore.save(id, agentContext);
                } catch (RuntimeException compatibilityStoreFailure) {
                    LOGGER.log(Level.WARNING,
                            "PAUSED checkpoint committed for execution " + id
                                    + ", but legacy AgentContext checkpoint write failed.",
                            compatibilityStoreFailure);
                }
            }
        }
    }

    @Override
    public void resume() {
        if (this.status != ExecutionStatus.PAUSED) {
            return;
        }
        throw new UnsupportedOperationException(
                "Continuation restoration is not implemented yet; this execution remains PAUSED. "
                        + "Do not transition it to RUNNING without restoring its ReAct continuation.");
    }

    @Override
    public void cancel() {
        synchronized (lifecycleLock) {
            pauseCoordinator.cancelPendingRequest();
            ExecutionStatus current = stateStore.get(id).status();
            this.status = current;
            if (current == ExecutionStatus.COMPLETED) {
                return;
            }
            if (current == ExecutionStatus.CANCELLED) {
                signalCancellation();
                return;
            }

            try {
                stateStore.transitionStatus(id, current, ExecutionStatus.CANCELLED);
                this.status = ExecutionStatus.CANCELLED;
                signalCancellation();
            } catch (InvalidExecutionTransitionException race) {
                // A completion/failure callback may have won the state-store CAS.
                // Reconcile the local view rather than reporting a stale cancellation.
                ExecutionStatus actual = stateStore.get(id).status();
                this.status = actual;
                if (actual == ExecutionStatus.CANCELLED) {
                    signalCancellation();
                    return;
                }
                if (actual != ExecutionStatus.COMPLETED
                        && actual != ExecutionStatus.FAILED && actual != ExecutionStatus.ERROR
                        && actual != ExecutionStatus.TIMEOUT) {
                    throw race;
                }
            }
        }
    }

    private void finishProviderInvocation(ProviderInvocationContext invocation,
            ProviderInvocationOutcome outcome, java.time.Instant finishedAt, String failureType) {
        providerInvocations.computeIfPresent(invocation.invocationId(), (key, current) ->
                current.finish(outcome, finishedAt, failureType));
    }

    private static java.util.Map<String, Object> providerInvocationMetadata(ProviderInvocationRecord record) {
        ProviderInvocationContext invocation = record.invocation();
        return java.util.Map.of(
                "providerId", invocation.providerId(),
                "modelId", invocation.modelId().orElse(""),
                "modelRevision", invocation.modelRevision().orElse(""),
                "executionId", invocation.executionId().orElse(""),
                "invocationId", invocation.invocationId(),
                "startedAt", invocation.startedAt().toString(),
                "finishedAt", record.finishedAt() != null ? record.finishedAt().toString() : "",
                "outcome", record.outcome().name(),
                "failureType", record.failureType());
    }

    private enum ProviderInvocationOutcome { STARTED, COMPLETED, FAILED, CANCELLED }
    private record ProviderInvocationRecord(long sequence, ProviderInvocationContext invocation,
            ProviderInvocationOutcome outcome, java.time.Instant finishedAt, String failureType) {
        private static ProviderInvocationRecord started(long sequence, ProviderInvocationContext invocation) {
            return new ProviderInvocationRecord(sequence, invocation, ProviderInvocationOutcome.STARTED, null, "");
        }
        private ProviderInvocationRecord finish(ProviderInvocationOutcome outcome,
                java.time.Instant finishedAt, String failureType) {
            if (this.outcome != ProviderInvocationOutcome.STARTED) return this;
            return new ProviderInvocationRecord(sequence, invocation, outcome, finishedAt,
                    failureType != null ? failureType : "");
        }
    }

    private static AgentToolExecutionContext defaultToolExecutionContext(
            String executionId, AgentDefinition agent, String tenantId, String userId, ExecutionBudget budget) {
        String agentId = agent != null ? agent.id().value().asString() : "unknown-agent";
        PrincipalType principalType = userId != null && !userId.isBlank()
                ? PrincipalType.USER : PrincipalType.ANONYMOUS;
        return new AgentToolExecutionContext(
                executionId, executionId, null, tenantId, userId, agentId,
                principalType, principalType == PrincipalType.USER ? userId : null,
                java.util.Set.of(), budget, ToolBudget.unlimited(), java.util.Map.of(),
                java.util.Map.of(), java.time.Instant.now());
    }

    private InferencePolicy mapBudgetToPolicy(ExecutionBudget budget) {
        if (budget == null) {
            return InferencePolicy.defaults();
        }
        if (budget.contextTokens() >= 100_000 || (budget.maxDuration() != null && budget.maxDuration().toMinutes() >= 15)) {
            return InferencePolicy.thorough();
        }
        if (budget.maxSteps() <= 15 || (budget.maxDuration() != null && budget.maxDuration().toMinutes() <= 2)) {
            return InferencePolicy.fast();
        }
        if (!budget.isCachingEnabled()) {
            return InferencePolicy.debug();
        }
        return InferencePolicy.balanced();
    }
}
