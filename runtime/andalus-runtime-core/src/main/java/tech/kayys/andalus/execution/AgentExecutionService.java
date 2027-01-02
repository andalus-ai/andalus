package tech.kayys.andalus.execution;

import java.util.ArrayList;
import java.util.List;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Optional;
import java.lang.ref.WeakReference;
import java.lang.ref.ReferenceQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.logging.Level;
import java.util.logging.Logger;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import tech.kayys.andalus.agent.AgentContext;
import tech.kayys.andalus.context.ContextProvider;
import tech.kayys.andalus.core.AgentDefinition;
import tech.kayys.andalus.agent.AgentRequest;
import tech.kayys.andalus.execution.cache.ExecutionCache;
import tech.kayys.andalus.execution.context.DefaultRuntimeContextPlanner;
import tech.kayys.andalus.execution.context.RuntimeContextPlanner;
import tech.kayys.andalus.memory.manager.MemoryManager;
import tech.kayys.andalus.execution.event.EventLedger;
import tech.kayys.andalus.execution.AgentToolExecutionContext;
import tech.kayys.andalus.execution.AgentToolExecutionContext.PrincipalType;
import tech.kayys.andalus.execution.governance.ToolBudget;
import tech.kayys.andalus.execution.governance.quota.ToolBudgetLedger;
import tech.kayys.andalus.provider.DefaultModelRouter;
import tech.kayys.andalus.provider.ModelRouter;
import tech.kayys.andalus.provider.Provider;
import tech.kayys.andalus.model.catalog.ModelOrchestrationMetrics;

/**
 * Service for creating and managing {@link AgentExecution} instances.
 *
 * <p>Phase 4: Wires in CDI-managed {@link Provider}, {@link ModelRouter},
 * {@link RuntimeContextPlanner}, {@link MemoryManager}, and {@link ExecutionCache}
 * instances, passing them into {@link DefaultAgentExecution} so the kernel is
 * fully dependency-injected.</p>
 */
@ApplicationScoped
public class AgentExecutionService {

    private static final Logger LOG = Logger.getLogger(AgentExecutionService.class.getName());
    private static final String WORKSPACE_ROOT = "andalus.workspace.root";

    /**
     * Process-local index of live execution objects. Weak references avoid turning
     * this control-plane lookup into an unbounded owner of completed executions.
     * Durable status/history remains the responsibility of the checkpoint/event stores.
     */
    private final ReferenceQueue<AgentExecution> collectedExecutions = new ReferenceQueue<>();
    private final ConcurrentMap<ExecutionKey, ExecutionReference> executions =
            new ConcurrentHashMap<>();

    @Inject
    CheckpointStore checkpointStore;

    @Inject
    AgentToolExecutor toolExecutor;

    @Inject
    ToolBudgetLedger toolBudgetLedger;

    /** Optional application-owned identity-to-workspace resolver. */
    @Inject
    Instance<WorkspaceResolver> workspaceResolverInstances;

    /** All CDI-managed {@link Provider} beans discovered at startup. */
    @Inject
    Instance<Provider> providerInstances;

    /** Optional execution cache. */
    @Inject
    Instance<ExecutionCache> executionCacheInstances;

    /** Optional model-orchestration metrics facade. */
    @Inject
    Instance<ModelOrchestrationMetrics> orchestrationMetricsInstances;

    /**
     * Optional model router — CDI-discovered; falls back to {@link DefaultModelRouter}
     * if none is configured.
     */
    @Inject
    Instance<ModelRouter> modelRouterInstances;

    /**
     * Optional runtime context planner — CDI-discovered; falls back to
     * {@link DefaultRuntimeContextPlanner} if none is configured.
     */
    @Inject
    Instance<RuntimeContextPlanner> contextPlannerInstances;

    /**
     * Optional memory manager — CDI-discovered; may be absent in minimal deployments.
     */
    @Inject
    Instance<MemoryManager> memoryManagerInstances;

    /**
     * All CDI-managed {@link ContextProvider} beans for context assembly.
     */
    @Inject
    Instance<ContextProvider> contextProviderInstances;

    /**
     * Phase 5: Optional Event Ledger — CDI-discovered; absent in test/minimal deployments.
     */
    @Inject
    Instance<EventLedger> eventLedgerInstances;

    /**
     * P0.2: Optional Execution Checkpoint Store — CDI-discovered.
     */
    @Inject
    Instance<ExecutionCheckpointStore> executionCheckpointStoreInstances;

    /** Optional atomic tenant-scoped lifecycle persistence backend. */
    @Inject
    Instance<ExecutionLifecycleTransaction> executionLifecycleTransactionInstances;

    // ------------------------------------------------------------------
    // Factory
    // ------------------------------------------------------------------

    public AgentExecution create(AgentDefinition agent, AgentRequest request, ExecutionBudget budget) {
        return create(agent, request, budget, AgentCallerContext.anonymous(null));
    }

    /**
     * Backwards-compatible caller overload. New transport adapters should use
     * {@link AgentCallerContext} so both roles and permissions remain explicit.
     */
    public AgentExecution create(AgentDefinition agent, AgentRequest request, ExecutionBudget budget,
                                 String tenantId, String userId, java.util.Set<String> roles) {
        return create(agent, request, budget, legacyCallerContext(tenantId, userId, roles));
    }

    /** Creates an execution with a trusted caller snapshot supplied by the transport boundary. */
    public AgentExecution create(AgentDefinition agent, AgentRequest request, ExecutionBudget budget,
                                 AgentCallerContext caller) {
        return create(agent, request, budget, caller, null);
    }

    /**
     * Creates an execution with an immutable host-owned definition revision.
     * The revision is optional for non-hosted definitions, but when supplied it
     * must identify this exact tenant-scoped logical agent.
     */
    public AgentExecution create(AgentDefinition agent, AgentRequest request, ExecutionBudget budget,
                                 AgentCallerContext caller, AgentDefinitionRevision hostDefinitionRevision) {
        AgentCallerContext trustedCaller = java.util.Objects.requireNonNull(caller, "caller");
        validateHostDefinitionRevision(agent, trustedCaller, hostDefinitionRevision);
        ExecutionIdentity identity = ExecutionIdentity.create();

        AgentContext agentContext = AgentContext.builder()
            .tenantId(trustedCaller.tenantId())
            .id(new tech.kayys.andalus.identity.ResourceId.ExecutionId(
                    new tech.kayys.andalus.extension.Id(java.util.UUID.fromString(identity.executionId()))))
            .request(request)
            .build();

        List<Provider> providers = new ArrayList<>();
        if (providerInstances != null) {
            providerInstances.forEach(providers::add);
        }

        ExecutionCache cache = resolveCache();
        ExecutionBudget effectiveBudget = budget != null ? budget : ExecutionBudget.balanced();
        AgentToolExecutionContext toolContext = createToolExecutionContext(
                identity, agent, trustedCaller, effectiveBudget);

        AgentExecution execution = new DefaultAgentExecution(
            identity.executionId(),
            agent,
            agentContext,
            effectiveBudget,
            checkpointStore,
            resolveExecutionCheckpointStore(),
            toolExecutor,
            providers,
            resolveModelRouter(),
            resolveContextPlanner(),
            resolveMemoryManager(),
            cache,
            trustedCaller.tenantId(),
            trustedCaller.userId(),
            resolveEventLedger(),
            toolContext,
            resolveOrchestrationMetrics(),
            hostDefinitionRevision,
            trustedCaller.tenantId() != null && !trustedCaller.tenantId().isBlank()
                    ? resolveExecutionLifecycleTransaction() : null
        );
        registerExecution(trustedCaller.tenantId(), execution);
        return execution;
    }

    /**
     * Reads the committed lifecycle projection for a tenant-scoped execution.
     * This is a read-only durable lookup and does not reconstruct or resume an
     * AgentExecution instance.
     */
    public Optional<ExecutionLifecycleRecord> findDurableState(String tenantId, String executionId) {
        if (tenantId == null || tenantId.isBlank() || executionId == null || executionId.isBlank()) {
            return Optional.empty();
        }
        ExecutionLifecycleTransaction transaction = resolveExecutionLifecycleTransaction();
        if (transaction == null) {
            return Optional.empty();
        }
        String trustedTenant = tenantId.trim();
        String trustedExecution = executionId.trim();
        return transaction.load(trustedTenant, trustedExecution).map(record -> {
            if (!trustedTenant.equals(record.tenantId())
                    || !trustedExecution.equals(record.executionId())) {
                throw new IllegalStateException("Lifecycle store returned a record outside the requested scope");
            }
            return record;
        });
    }

    /**
     * Finds an execution created by this runtime instance under the exact tenant
     * partition. This is intentionally an in-process control-plane lookup, not a
     * durable or cross-replica execution catalogue.
     */
    public Optional<AgentExecution> findExecution(String tenantId, String executionId) {
        if (tenantId == null || tenantId.isBlank() || executionId == null || executionId.isBlank()) {
            return Optional.empty();
        }
        expungeCollectedExecutions();
        ExecutionKey key = new ExecutionKey(tenantId.trim(), executionId.trim());
        ExecutionReference reference = executions.get(key);
        if (reference == null) {
            return Optional.empty();
        }
        AgentExecution execution = reference.get();
        if (execution == null) {
            executions.remove(key, reference);
            return Optional.empty();
        }
        return Optional.of(execution);
    }

    void registerExecution(String tenantId, AgentExecution execution) {
        if (tenantId == null || tenantId.isBlank()) {
            // Anonymous/tenantless executions are deliberately not addressable
            // through authenticated tenant-scoped REST lifecycle endpoints.
            return;
        }
        expungeCollectedExecutions();
        ExecutionKey key = new ExecutionKey(tenantId.trim(), execution.id());
        executions.put(key, new ExecutionReference(key, execution, collectedExecutions));
    }

    private void expungeCollectedExecutions() {
        ExecutionReference reference;
        while ((reference = (ExecutionReference) collectedExecutions.poll()) != null) {
            executions.remove(reference.key, reference);
        }
    }

    private record ExecutionKey(String tenantId, String executionId) {}

    private static final class ExecutionReference extends WeakReference<AgentExecution> {
        private final ExecutionKey key;

        private ExecutionReference(ExecutionKey key, AgentExecution execution,
                                   ReferenceQueue<AgentExecution> queue) {
            super(execution, queue);
            this.key = key;
        }
    }

    static void validateHostDefinitionRevision(
            AgentDefinition agent,
            AgentCallerContext caller,
            AgentDefinitionRevision revision) {
        if (revision == null) {
            return;
        }
        if (agent == null || agent.identity() == null
                || !revision.definitionId().equals(agent.identity().id())) {
            throw new IllegalArgumentException(
                    "Host definition revision logical ID does not match the resolved AgentDefinition");
        }
        if (caller.tenantId() == null || !caller.tenantId().equals(revision.tenantId())) {
            throw new IllegalArgumentException(
                    "Host definition revision tenant does not match the trusted caller tenant");
        }
    }

    /** Convenience overload using the {@code balanced} profile. */
    public AgentExecution create(AgentDefinition agent, AgentRequest request) {
        return create(agent, request, ExecutionBudget.balanced());
    }

    // ------------------------------------------------------------------
    // Resume / approval
    // ------------------------------------------------------------------

    public AgentExecution resume(String executionId) {
        return resume(executionId, AgentCallerContext.anonymous(null));
    }

    /** Backwards-compatible resume overload; claims are supplied by the caller. */
    public AgentExecution resume(String executionId, String tenantId, String userId,
                                 java.util.Set<String> roles) {
        return resume(executionId, legacyCallerContext(tenantId, userId, roles));
    }

    /**
     * Resumes an execution using current trusted caller claims. Ownership is
     * checked against the checkpoint; roles and permissions are never loaded
     * from checkpoint metadata.
     */
    public AgentExecution resume(String executionId, AgentCallerContext caller) {
        AgentCallerContext trustedCaller = java.util.Objects.requireNonNull(caller, "caller");
        ExecutionCheckpointStore lifecycleStore = resolveExecutionCheckpointStore();
        java.util.Optional<ExecutionCheckpoint> lifecycleCheckpoint =
                lifecycleStore != null
                        ? lifecycleStore.load(checkpointTenantScope(trustedCaller), executionId)
                        : java.util.Optional.empty();

        java.util.Optional<AgentContext> contextOpt =
                resolveResumeContext(lifecycleCheckpoint,
                        legacyFallbackStore(trustedCaller, checkpointStore),
                        executionId);
        if (contextOpt.isEmpty()) {
            throw new IllegalArgumentException("Execution not found: " + executionId);
        }
        java.util.Map<String, Object> checkpointMetadata = lifecycleCheckpoint
                .map(ExecutionCheckpoint::metadata)
                .orElse(java.util.Map.of());

        verifyResumeIdentity(checkpointMetadata, trustedCaller);

        ExecutionCheckpoint authoritativeCheckpoint = lifecycleCheckpoint.orElseThrow(() ->
                new UnsupportedOperationException(
                        "Legacy AgentContext checkpoints cannot prove an executable continuation. "
                                + "A lifecycle checkpoint with a validated continuation snapshot is required."));

        AgentContinuationSnapshot continuation = requireContinuationSnapshot(authoritativeCheckpoint);

        // Do not construct a partially wired execution with a null definition,
        // empty provider set and synthetic budget. The current ReAct runtime has
        // no exact revision resolver or cursor-aware continuation entry point.
        throw new UnsupportedOperationException(
                "Continuation metadata for agent '" + continuation.agentId()
                        + "' is valid, but exact agent/provider/model/tool revision resolution "
                        + "and ReAct cursor restoration are not implemented.");
    }

    /**
     * Validates the durable evidence required before any continuation dependencies
     * may be reconstructed. This is intentionally stricter than loading an
     * AgentContext: a transcript or legacy context alone is not executable state.
     */
    static AgentContinuationSnapshot requireContinuationSnapshot(ExecutionCheckpoint checkpoint) {
        java.util.Objects.requireNonNull(checkpoint, "checkpoint");
        if (checkpoint.status() != ExecutionStatus.PAUSED) {
            throw new IllegalStateException(
                    "Only a PAUSED execution checkpoint can be considered for continuation.");
        }

        Object rawSafePoint = checkpoint.metadata().get("andalus.runtime.react-safe-point");
        if (!(rawSafePoint instanceof java.util.Map<?, ?> safePoint)
                || !Boolean.TRUE.equals(safePoint.get("continuationRestorationAvailable"))) {
            throw new UnsupportedOperationException(
                    "The checkpoint does not explicitly declare an executable ReAct continuation.");
        }

        AgentContinuationSnapshot continuation = AgentContinuationSnapshot
                .fromMetadata(checkpoint.metadata())
                .orElseThrow(() -> new UnsupportedOperationException(
                        "The checkpoint has no versioned agent continuation snapshot."));
        continuation.validateAgainst(checkpoint);
        return continuation;
    }

    public void approve(String executionId, AgentDecision decision) {
        approve(executionId, decision, null, null, java.util.Set.of());
    }

    public void approve(String executionId, AgentDecision decision, String tenantId,
                        String userId, java.util.Set<String> roles) {
        requireApprovalLifecycle(decision);
    }

    /**
     * Approval is deliberately fail-closed until a pending tool invocation can
     * be durably suspended, authorized, audited, and resumed exactly once.
     * A normal execution resume is not an approval operation.
     */
    static void requireApprovalLifecycle(AgentDecision decision) {
        if (!(decision instanceof AgentDecision.WaitForApproval)) {
            throw new IllegalArgumentException("Approval requires a WaitForApproval decision");
        }
        throw new UnsupportedOperationException(
                "Human approval lifecycle is not available; the pending tool invocation was not resumed or executed");
    }


    /**
     * The legacy AgentContext store is a tenantless compatibility path. It is
     * available only to anonymous callers without a tenant claim; authenticated
     * or tenant-scoped callers must use the lifecycle store's tenant partition.
     */
    static CheckpointStore legacyFallbackStore(AgentCallerContext caller, CheckpointStore legacyStore) {
        java.util.Objects.requireNonNull(caller, "caller");
        return caller.principalType() == AgentCallerContext.PrincipalType.ANONYMOUS
                && caller.tenantId() == null ? legacyStore : null;
    }

    /**
     * Resolves the recovery context with the lifecycle checkpoint as the
     * authoritative source. The legacy AgentContext store is consulted only
     * when no lifecycle checkpoint exists, preserving the migration fallback.
     */
    static Optional<AgentContext> resolveResumeContext(
            Optional<ExecutionCheckpoint> lifecycleCheckpoint,
            CheckpointStore legacyCheckpointStore,
            String executionId) {
        Optional<ExecutionCheckpoint> authoritative = lifecycleCheckpoint != null
                ? lifecycleCheckpoint : Optional.empty();
        return authoritative.map(ExecutionCheckpoint::context)
                .or(() -> legacyCheckpointStore != null
                        ? legacyCheckpointStore.load(executionId)
                        : Optional.empty());
    }

    /**
     * Verifies that a resume request presents the exact owner recorded by the
     * authoritative lifecycle checkpoint. Legacy metadata-free checkpoints
     * remain accessible only through the anonymous compatibility path.
     */
    static void verifyResumeIdentity(
            java.util.Map<String, Object> checkpointMetadata, String tenantId, String userId) {
        verifyResumeIdentity(checkpointMetadata, legacyCallerContext(tenantId, userId, java.util.Set.of()));
    }

    static void verifyResumeIdentity(
            java.util.Map<String, Object> checkpointMetadata, AgentCallerContext caller) {
        java.util.Map<String, Object> metadata = checkpointMetadata != null
                ? checkpointMetadata : java.util.Map.of();
        boolean authenticatedOrTenantScoped = caller.principalType() != AgentCallerContext.PrincipalType.ANONYMOUS
                || (caller.tenantId() != null && !caller.tenantId().isBlank());

        if (metadata.isEmpty()) {
            if (authenticatedOrTenantScoped) {
                throw new SecurityException("Execution checkpoint has no ownership metadata");
            }
            return;
        }

        String expectedPrincipalType = caller.principalType().name();
        String expectedPrincipalId = caller.principalId();
        if (!java.util.Objects.equals(caller.tenantId(), metadata.get("tenantId"))
                || !java.util.Objects.equals(caller.userId(), metadata.get("userId"))
                || !java.util.Objects.equals(expectedPrincipalType, metadata.get("principalType"))
                || !java.util.Objects.equals(expectedPrincipalId, metadata.get("principalId"))) {
            throw new SecurityException("Execution belongs to a different caller or tenant");
        }
    }

    static String checkpointTenantScope(AgentCallerContext caller) {
        if (caller.tenantId() != null && !caller.tenantId().isBlank()) {
            if (ExecutionCheckpointStore.LEGACY_TENANT_ID.equals(caller.tenantId())) {
                throw new SecurityException("The reserved legacy checkpoint namespace is not a caller tenant");
            }
            return caller.tenantId();
        }
        if (caller.principalType() == AgentCallerContext.PrincipalType.ANONYMOUS) {
            return ExecutionCheckpointStore.LEGACY_TENANT_ID;
        }
        throw new SecurityException("A tenant scope is required to access execution checkpoints");
    }

    private static AgentCallerContext legacyCallerContext(
            String tenantId, String userId, java.util.Set<String> roles) {
        if (userId == null || userId.isBlank()) {
            if (roles != null && !roles.isEmpty()) {
                throw new IllegalArgumentException("roles require an authenticated userId");
            }
            return AgentCallerContext.anonymous(tenantId);
        }
        return AgentCallerContext.user(tenantId, userId, roles, java.util.Set.of());
    }

    AgentToolExecutionContext createToolExecutionContext(
            ExecutionIdentity identity, AgentDefinition agent, String tenantId,
            String userId, java.util.Set<String> roles, ExecutionBudget executionBudget) {
        return createToolExecutionContext(identity, agent,
                legacyCallerContext(tenantId, userId, roles), executionBudget);
    }

    AgentToolExecutionContext createToolExecutionContext(
            ExecutionIdentity identity, AgentDefinition agent,
            AgentCallerContext caller, ExecutionBudget executionBudget) {
        String agentId = agent != null ? agent.id().value().asString() : "unknown-agent";
        return createToolExecutionContext(identity, agent, agentId, caller, executionBudget);
    }

    AgentToolExecutionContext createToolExecutionContext(
            ExecutionIdentity identity, AgentDefinition agent, String agentId,
            AgentCallerContext caller, ExecutionBudget executionBudget) {
        AgentToolExecutionContext.PrincipalType principalType =
                AgentToolExecutionContext.PrincipalType.valueOf(caller.principalType().name());
        ToolBudget configured = toolBudgetLedger != null
                ? toolBudgetLedger.budgetFor(caller.tenantId(), caller.userId())
                : ToolBudget.unlimited();
        ToolBudget executionBudgetForTools = new ToolBudget(
                caller.tenantId(), caller.userId(), configured.maxCalls(),
                configured.maxCostUsd(), configured.maxDurationMs());
        java.util.Map<String, Object> constraints = new LinkedHashMap<>(
                agent != null && agent.constraints() != null ? agent.constraints() : java.util.Map.of());

        // The workspace resolver is the sole authority for runtime filesystem
        // access. An agent definition or caller attribute cannot grant a path.
        constraints.remove(WORKSPACE_ROOT);
        resolveWorkspaceRoot(caller, agentId).ifPresent(path -> constraints.put(WORKSPACE_ROOT, path));

        return new AgentToolExecutionContext(
                identity.executionId(), identity.correlationId(), identity.parentExecutionId(),
                caller.tenantId(), caller.userId(), agentId, principalType,
                caller.principalId(), caller.roles(), caller.permissions(),
                executionBudget, executionBudgetForTools,
                constraints, caller.attributes(), java.time.Instant.now());
    }

    private Optional<Path> resolveWorkspaceRoot(AgentCallerContext caller, String agentId) {
        if (workspaceResolverInstances == null || workspaceResolverInstances.isUnsatisfied()) {
            return Optional.empty();
        }
        try {
            WorkspaceRequest request = new WorkspaceRequest(
                    caller.principalType(), caller.tenantId(), caller.principalId(),
                    caller.userId(), agentId);
            return WorkspaceResolution.resolve(workspaceResolverInstances.get(), request);
        } catch (RuntimeException e) {
            // Workspace access is denied without taking down unrelated agent work.
            LOG.log(Level.WARNING, "Workspace resolution failed; filesystem tools will remain unavailable", e);
            return Optional.empty();
        }
    }

    // ------------------------------------------------------------------
    // Internal resolver helpers
    // ------------------------------------------------------------------

    private ExecutionCache resolveCache() {
        if (executionCacheInstances == null || executionCacheInstances.isUnsatisfied()) {
            return null;
        }
        return executionCacheInstances.get();
    }

    private ModelRouter resolveModelRouter() {
        if (modelRouterInstances == null || modelRouterInstances.isUnsatisfied()) {
            return new DefaultModelRouter();
        }
        return modelRouterInstances.get();
    }

    private RuntimeContextPlanner resolveContextPlanner() {
        if (contextPlannerInstances == null || contextPlannerInstances.isUnsatisfied()) {
            return new DefaultRuntimeContextPlanner();
        }
        return contextPlannerInstances.get();
    }

    private MemoryManager resolveMemoryManager() {
        if (memoryManagerInstances == null || memoryManagerInstances.isUnsatisfied()) {
            return null;
        }
        return memoryManagerInstances.get();
    }

    private ModelOrchestrationMetrics resolveOrchestrationMetrics() {
        if (orchestrationMetricsInstances == null || orchestrationMetricsInstances.isUnsatisfied()) {
            return null;
        }
        return orchestrationMetricsInstances.get();
    }

    private EventLedger resolveEventLedger() {
        if (eventLedgerInstances == null || eventLedgerInstances.isUnsatisfied()) {
            return null;
        }
        return eventLedgerInstances.get();
    }

    private ExecutionCheckpointStore resolveExecutionCheckpointStore() {
        if (executionCheckpointStoreInstances == null || executionCheckpointStoreInstances.isUnsatisfied()) {
            return null;
        }
        return executionCheckpointStoreInstances.get();
    }

    private ExecutionLifecycleTransaction resolveExecutionLifecycleTransaction() {
        if (executionLifecycleTransactionInstances == null
                || executionLifecycleTransactionInstances.isUnsatisfied()) {
            return null;
        }
        return executionLifecycleTransactionInstances.get();
    }
}
