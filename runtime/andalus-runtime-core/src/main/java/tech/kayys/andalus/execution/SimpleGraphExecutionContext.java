package tech.kayys.andalus.execution;

import java.util.Map;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import tech.kayys.andalus.agent.AgentRequest;
/**
 * Minimal {@link GraphExecutionContext} adapter built from an {@link AgentRequest}.
 *
 * <p>Used by {@link tech.kayys.andalus.core.DefaultAndalusRuntime} to convert the
 * top-level runtime request into the graph-execution context expected by
 * {@link ExecutionEngine}. Only the execution ID and variable map are populated;
 * graph-level concepts (nodes, graphs) return {@code null} since they are never
 * accessed on the linear agent execution path.</p>
 *
 * <p>Trusted caller identity is held separately from graph variables. It must
 * never be reconstructed from prompt or variable-store content.</p>
 */
public final class SimpleGraphExecutionContext implements GraphExecutionContext {

    /** Type-safe key for the agent prompt string. */
    public static final VariableKey<String> PROMPT_KEY = VariableKey.of("prompt", String.class);

    private final UUID executionId;
    private final SimpleVariableStore variableStore;
    private final AgentCallerContext agentCallerContext;
    private final AgentRequest originalRequest;

    private SimpleGraphExecutionContext(UUID executionId, Map<String, Object> vars,
                                        AgentCallerContext callerContext, AgentRequest originalRequest) {
        this.executionId = executionId;
        this.variableStore = new SimpleVariableStore(vars);
        this.agentCallerContext = callerContext != null
                ? callerContext
                : AgentCallerContext.anonymous(null);
        this.originalRequest = originalRequest;
    }

    /**
     * Creates a {@link SimpleGraphExecutionContext} from an {@link AgentRequest}.
     * The request content is stored under {@link #PROMPT_KEY}.
     */
    public static SimpleGraphExecutionContext fromRequest(AgentRequest request) {
        return fromRequestWithAgentCaller(request, AgentCallerContext.anonymous(null));
    }

    /**
     * Backwards-compatible factory for the original tenant/user/roles caller
     * snapshot. New transport adapters should use
     * {@link #fromRequestWithAgentCaller(AgentRequest, AgentCallerContext)}.
     */
    public static SimpleGraphExecutionContext fromRequest(
            AgentRequest request, ExecutionCallerContext callerContext) {
        return fromRequestWithAgentCaller(request, toAgentCallerContext(callerContext));
    }

    /**
     * Creates a request context with the complete trusted caller snapshot,
     * including principal type, principal ID, roles, permissions and attributes.
     */
    public static SimpleGraphExecutionContext fromRequestWithAgentCaller(
            AgentRequest request, AgentCallerContext callerContext) {
        UUID id = UUID.randomUUID();
        Map<String, Object> vars = new ConcurrentHashMap<>();
        if (request != null && request.content() != null) {
            vars.put(PROMPT_KEY.name(), request.content());
        }
        return new SimpleGraphExecutionContext(id, vars, callerContext, request);
    }

    /**
     * Legacy caller view retained for existing integrations. This projection
     * intentionally exposes only tenant, user and roles; use
     * {@link #agentCallerContext()} when forwarding execution identity.
     */
    @Deprecated
    public ExecutionCallerContext callerContext() {
        if (agentCallerContext.principalType() == AgentCallerContext.PrincipalType.USER) {
            return new ExecutionCallerContext(agentCallerContext.tenantId(),
                    agentCallerContext.userId(), agentCallerContext.roles());
        }
        return new ExecutionCallerContext(agentCallerContext.tenantId(), null, Set.of());
    }

    /** Full trusted caller identity; never sourced from graph variables. */
    public AgentCallerContext agentCallerContext() {
        return agentCallerContext;
    }

    /** Original request envelope; identity fields are not trusted by runtime adapters. */
    public Optional<AgentRequest> originalRequest() {
        return Optional.ofNullable(originalRequest);
    }

    private static AgentCallerContext toAgentCallerContext(ExecutionCallerContext callerContext) {
        if (callerContext == null || callerContext.userId() == null) {
            return AgentCallerContext.anonymous(callerContext != null ? callerContext.tenantId() : null);
        }
        return AgentCallerContext.user(callerContext.tenantId(), callerContext.userId(),
                callerContext.roles(), Set.of());
    }

    /** Convenience accessor for the stored prompt, if any. */
    public Optional<String> prompt() {
        return variableStore.get(PROMPT_KEY);
    }

    // -------------------------------------------------------------------------
    // GraphExecutionContext
    // -------------------------------------------------------------------------

    @Override public UUID executionId() { return executionId; }

    /** Not used on the linear agent execution path — returns null. */
    @Override public ExecutionGraph graph() { return null; }

    @Override public VariableStore variables() { return variableStore; }

    /** Returns an empty ResourceContext. */
    @Override public ResourceContext resources() {
        return new ResourceContext(Map.of(), Map.of());
    }

    /** Not used on the linear agent execution path — returns null. */
    @Override public ExecutionNode currentNode() { return null; }

    @Override public Optional<GraphExecutionContext> parent() { return Optional.empty(); }

    @Override public ExecutionMetadata metadata() {
        return new ExecutionMetadata(executionId.toString(), null, null, Instant.now(), Map.of());
    }

    @Override
    public GraphExecutionContext createChild(Map<String, Object> childVariables) {
        Map<String, Object> merged = new ConcurrentHashMap<>(variableStore.rawMap());
        if (childVariables != null) merged.putAll(childVariables);
        return new SimpleGraphExecutionContext(UUID.randomUUID(), merged, agentCallerContext, originalRequest);
    }

    // =========================================================================
    // Minimal VariableStore backed by a ConcurrentHashMap
    // =========================================================================

    private static final class SimpleVariableStore implements VariableStore {

        private final Map<String, Object> map;

        SimpleVariableStore(Map<String, Object> map) {
            this.map = map;
        }

        Map<String, Object> rawMap() { return map; }

        @Override
        @SuppressWarnings("unchecked")
        public <T> Optional<T> get(VariableKey<T> key) {
            Object val = map.get(key.name());
            if (val == null) return Optional.empty();
            try { return Optional.of(key.type().cast(val)); }
            catch (ClassCastException e) { return Optional.empty(); }
        }

        @Override
        public <T> T get(VariableKey<T> key, T defaultValue) {
            return this.<T>get(key).orElse(defaultValue);
        }

        @Override public <T> void put(VariableKey<T> key, T value) {
            map.put(key.name(), value);
        }

        @Override public <T> void put(VariableKey<T> key, T value, VariableScope scope) {
            put(key, value);
        }

        @Override public boolean has(VariableKey<?> key) { return map.containsKey(key.name()); }

        @Override public <T> Optional<T> remove(VariableKey<T> key) {
            Optional<T> existing = get(key);
            map.remove(key.name());
            return existing;
        }

        @Override public Set<VariableKey<?>> keys() { return Set.of(); }
        @Override public Set<VariableEntry<?>> entries() { return Set.of(); }

        @Override public VariableStore createChild() {
            return new SimpleVariableStore(new ConcurrentHashMap<>(map));
        }

        @Override public void merge(VariableStore other) {}
        @Override public void clear(VariableScope scope) { map.clear(); }

        @Override public VariableSnapshot snapshot() {
            return new VariableSnapshot(new ConcurrentHashMap<>(map));
        }
    }
}