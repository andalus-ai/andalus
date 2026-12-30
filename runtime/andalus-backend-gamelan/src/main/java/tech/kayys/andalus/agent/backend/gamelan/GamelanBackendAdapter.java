package tech.kayys.andalus.agent.backend.gamelan;

import io.smallrye.mutiny.Uni;
import org.jboss.logging.Logger;
import tech.kayys.gamelan.engine.execution.ExecutionHistory;
import tech.kayys.gamelan.engine.run.RunResponse;
import tech.kayys.gamelan.sdk.client.GamelanClient;
import tech.kayys.gamelan.sdk.client.GamelanClientConfig;
import tech.kayys.andalus.agent.spi.WorkflowBackend;
import tech.kayys.andalus.agent.spi.WorkflowTypes.CreateRunRequest;
import tech.kayys.andalus.agent.spi.WorkflowTypes.ExecutionEvent;
import tech.kayys.andalus.agent.spi.WorkflowTypes.RunHistory;
import tech.kayys.andalus.agent.spi.WorkflowTypes.RunStatus;
import tech.kayys.andalus.agent.spi.WorkflowTypes.Signal;
import tech.kayys.andalus.agent.spi.WorkflowTypes.WorkflowCapabilities;
import tech.kayys.andalus.agent.spi.WorkflowTypes.WorkflowRun;
import tech.kayys.andalus.agent.spi.WorkflowTypes.WorkflowRunId;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Adapts the current Gamelan workflow SDK to the backend-agnostic Andalus
 * {@link WorkflowBackend} contract.
 */
public class GamelanBackendAdapter implements WorkflowBackend {

    private static final Logger LOG = Logger.getLogger(GamelanBackendAdapter.class);

    private final GamelanClient gamelanClient;
    private volatile WorkflowCapabilities capabilities = defaultCapabilities("UNKNOWN");
    private volatile boolean initialized;

    public GamelanBackendAdapter(GamelanClient gamelanClient) {
        this.gamelanClient = Objects.requireNonNull(gamelanClient, "gamelanClient");
    }

    @Override
    public String name() {
        return "gamelan";
    }

    @Override
    public String version() {
        return "1.0.0";
    }

    @Override
    public Uni<WorkflowRun> createRun(CreateRunRequest request) {
        ensureInitialized();
        try {
            requireConfiguredTenant(request.tenantId());
        } catch (RuntimeException tenantFailure) {
            return Uni.createFrom().failure(tenantFailure);
        }
        final Map<String, String> metadataLabels;
        try {
            metadataLabels = toLabels(request.metadata());
        } catch (IllegalArgumentException invalidMetadata) {
            return Uni.createFrom().failure(invalidMetadata);
        }

        return gamelanClient.runs()
                .create(request.workflowId())
                .inputs(request.inputs() == null ? Map.of() : request.inputs())
                .correlationId(request.runId())
                .label("tenantId", request.tenantId())
                .labels(metadataLabels)
                .execute()
                .map(response -> toWorkflowRun(response, request))
                .onFailure().transform(error -> {
                    LOG.errorf(error, "Failed to create Gamelan workflow run for workflow %s", request.workflowId());
                    return new RuntimeException("Failed to create workflow run: " + error.getMessage(), error);
                });
    }

    @Override
    @Override
    public Uni<tech.kayys.andalus.agent.spi.WorkflowTypes.RunResponse> startRun(
            String tenantId, WorkflowRunId runId, Map<String, Object> inputs) {
        return tenantBound(tenantId, () -> startRun(runId, inputs));
    }

    public Uni<tech.kayys.andalus.agent.spi.WorkflowTypes.RunResponse> startRun(
            WorkflowRunId runId,
            Map<String, Object> inputs) {
        ensureInitialized();

        // The current Gamelan SDK start operation does not accept input overrides.
        // Do not silently discard values supplied through the backend-neutral SPI.
        if (inputs != null && !inputs.isEmpty()) {
            return Uni.createFrom().failure(new UnsupportedOperationException(
                    "The configured Gamelan SDK cannot apply input overrides when starting an existing run; "
                            + "provide inputs when creating the run"));
        }

        return gamelanClient.runs()
                .start(runId.id())
                .map(this::toRunResponse)
                .onFailure().transform(error -> wrap("start", runId, error));
    }

    @Override
    public Uni<tech.kayys.andalus.agent.spi.WorkflowTypes.RunResponse> suspendRun(
            String tenantId, WorkflowRunId runId, String reason) {
        return tenantBound(tenantId, () -> suspendRun(runId, reason));
    }

    @Override
    public Uni<tech.kayys.andalus.agent.spi.WorkflowTypes.RunResponse> suspendRun(WorkflowRunId runId) {
        ensureInitialized();

        return gamelanClient.runs()
                .suspend(runId.id())
                .reason("Suspended by Andalus agent")
                .execute()
                .map(this::toRunResponse)
                .onFailure().transform(error -> wrap("suspend", runId, error));
    }

    @Override
    public Uni<tech.kayys.andalus.agent.spi.WorkflowTypes.RunResponse> suspendRun(
            WorkflowRunId runId, String reason) {
        ensureInitialized();
        if (reason == null || reason.isBlank()) {
            return Uni.createFrom().failure(new IllegalArgumentException("reason must not be blank"));
        }
        return gamelanClient.runs()
                .suspend(runId.id())
                .reason(reason)
                .execute()
                .map(this::toRunResponse)
                .onFailure().transform(error -> wrap("suspend", runId, error));
    }

    @Override
    public Uni<tech.kayys.andalus.agent.spi.WorkflowTypes.RunResponse> resumeRun(
            String tenantId, WorkflowRunId runId, Map<String, Object> inputs) {
        return tenantBound(tenantId, () -> resumeRun(runId, inputs));
    }

    @Override
    public Uni<tech.kayys.andalus.agent.spi.WorkflowTypes.RunResponse> resumeRun(
            WorkflowRunId runId,
            Map<String, Object> inputs) {
        ensureInitialized();

        return gamelanClient.runs()
                .resume(runId.id())
                .data(inputs == null ? Map.of() : inputs)
                .execute()
                .map(this::toRunResponse)
                .onFailure().transform(error -> wrap("resume", runId, error));
    }

    @Override
    public Uni<tech.kayys.andalus.agent.spi.WorkflowTypes.RunResponse> cancelRun(
            String tenantId, WorkflowRunId runId, String reason) {
        return tenantBound(tenantId, () -> cancelRun(runId, reason));
    }

    @Override
    public Uni<tech.kayys.andalus.agent.spi.WorkflowTypes.RunResponse> cancelRun(
            WorkflowRunId runId,
            String reason) {
        ensureInitialized();

        return gamelanClient.runs()
                .cancel(runId.id(), reason)
                .flatMap(ignored -> gamelanClient.runs().get(runId.id()))
                .map(this::toRunResponse)
                .onFailure().transform(error -> wrap("cancel", runId, error));
    }

    @Override
    public Uni<tech.kayys.andalus.agent.spi.WorkflowTypes.RunResponse> signalRun(
            String tenantId, WorkflowRunId runId, Signal signal) {
        return tenantBound(tenantId, () -> signalRun(runId, signal));
    }

    @Override
    public Uni<tech.kayys.andalus.agent.spi.WorkflowTypes.RunResponse> signalRun(
            WorkflowRunId runId,
            Signal signal) {
        ensureInitialized();

        return gamelanClient.runs()
                .signal(runId.id())
                .name(signal.name())
                .payload(signal.payload() == null ? Map.of() : signal.payload())
                .execute()
                .flatMap(ignored -> gamelanClient.runs().get(runId.id()))
                .map(this::toRunResponse)
                .onFailure().transform(error -> wrap("signal", runId, error));
    }

    @Override
    public Uni<RunHistory> getRunHistory(String tenantId, WorkflowRunId runId) {
        return tenantBound(tenantId, () -> getRunHistory(runId));
    }

    @Override
    public Uni<RunHistory> getRunHistory(WorkflowRunId runId) {
        ensureInitialized();

        return gamelanClient.runs()
                .getHistory(runId.id())
                .map(this::toRunHistory)
                .onFailure().transform(error -> wrap("history", runId, error));
    }

    @Override
    public Uni<RunStatus> getRunStatus(String tenantId, WorkflowRunId runId) {
        return tenantBound(tenantId, () -> getRunStatus(runId));
    }

    @Override
    public Uni<RunStatus> getRunStatus(WorkflowRunId runId) {
        ensureInitialized();

        return gamelanClient.runs()
                .get(runId.id())
                .map(this::toRunStatus)
                .onFailure().transform(error -> wrap("status", runId, error));
    }

    @Override
    public Uni<java.util.List<WorkflowRun>> listRuns(String tenantId, int limit) {
        return listRuns(tenantId, 0, limit);
    }

    @Override
    public Uni<java.util.List<WorkflowRun>> listRuns(String tenantId, int page, int size) {
        ensureInitialized();
        if (tenantId == null || tenantId.isBlank()) {
            return Uni.createFrom().failure(
                    new IllegalArgumentException("tenantId must not be blank"));
        }
        if (page < 0) {
            return Uni.createFrom().failure(
                    new IllegalArgumentException("page must not be negative"));
        }
        if (size <= 0) {
            return Uni.createFrom().failure(
                    new IllegalArgumentException("size must be greater than zero"));
        }

        GamelanClientConfig clientConfig = gamelanClient.config();
        if (clientConfig == null || !tenantId.equals(clientConfig.tenantId())) {
            return Uni.createFrom().failure(new IllegalArgumentException(
                    "Requested tenant does not match the configured Gamelan client tenant"));
        }

        // Tenant scope is applied by the SDK transport: REST sends the configured
        // tenant header and gRPC embeds the configured tenant in QueryRunsRequest.
        // Do not fetch an unscoped page and filter it locally.
        return gamelanClient.runs()
                .query()
                .page(page)
                .size(size)
                .execute()
                .map(responses -> responses.stream()
                        .map(response -> toWorkflowRun(
                                response,
                                new CreateRunRequest(
                                        response.getWorkflowId(),
                                        tenantId,
                                        null,
                                        Map.of(),
                                        Map.of())))
                        .toList())
                .onFailure().transform(error -> {
                    LOG.errorf(error, "Failed to list Gamelan workflow runs for tenant %s", tenantId);
                    return new RuntimeException("Failed to list workflow runs for tenant " + tenantId, error);
                });
    }

    @Override
    public Uni<Long> countActiveRuns(String tenantId) {
        ensureInitialized();
        if (tenantId == null || tenantId.isBlank()) {
            return Uni.createFrom().failure(
                    new IllegalArgumentException("tenantId must not be blank"));
        }

        GamelanClientConfig clientConfig = gamelanClient.config();
        if (clientConfig == null || !tenantId.equals(clientConfig.tenantId())) {
            return Uni.createFrom().failure(new IllegalArgumentException(
                    "Requested tenant does not match the configured Gamelan client tenant"));
        }

        // The Gamelan SDK applies its configured tenant to the active-count request.
        return gamelanClient.runs()
                .getActiveCount()
                .onFailure().transform(error -> {
                    LOG.errorf(error, "Failed to count active Gamelan workflow runs for tenant %s", tenantId);
                    return new RuntimeException(
                            "Failed to count active workflow runs for tenant " + tenantId, error);
                });
    }

    /**
     * Reports local adapter lifecycle readiness only. The Gamelan SDK currently
     * exposes no health-probe operation, so this must not be interpreted as
     * confirmation that a remote Gamelan service is reachable.
     */
    @Override
    public boolean isHealthy() {
        return initialized;
    }

    @Override
    public WorkflowCapabilities capabilities() {
        ensureInitialized();
        return capabilities;
    }

    @Override
    public void initialize(Map<String, Object> config) {
        if (initialized) {
            return;
        }
        GamelanClientConfig clientConfig = gamelanClient.config();
        String transport = clientConfig != null && clientConfig.transport() != null
                ? clientConfig.transport().name()
                : "UNKNOWN";
        capabilities = defaultCapabilities(transport);
        initialized = true;
    }

    @Override
    public void shutdown() {
        if (!initialized) {
            return;
        }
        try {
            gamelanClient.close();
        } finally {
            initialized = false;
        }
    }

    private WorkflowRun toWorkflowRun(RunResponse response, CreateRunRequest request) {
        WorkflowRunId runId = workflowRunId(response);
        return new WorkflowRun(
                runId,
                firstNonBlank(response.getWorkflowId(), request.workflowId()),
                request.tenantId(),
                response.getCreatedAt(),
                toRunStatus(response),
                toMetadata(response, request));
    }

    /**
     * Gamelan persists run metadata through string-valued labels. Preserve
     * values without lossy stringification and reject unsupported metadata
     * explicitly instead of silently dropping or changing it.
     */
    private Map<String, String> toLabels(Map<String, Object> metadata) {
        if (metadata == null || metadata.isEmpty()) {
            return Map.of();
        }
        Map<String, String> labels = new LinkedHashMap<>();
        metadata.forEach((key, value) -> {
            if (key == null || key.isBlank()) {
                throw new IllegalArgumentException("Workflow metadata keys must not be blank");
            }
            if ("tenantId".equals(key)) {
                throw new IllegalArgumentException(
                        "Workflow metadata must not override the reserved tenantId label");
            }
            if (value == null) {
                throw new IllegalArgumentException(
                        "Gamelan metadata label values must not be null: " + key);
            }
            if (!(value instanceof String text)) {
                throw new IllegalArgumentException(
                        "Gamelan supports string-valued workflow metadata labels only: " + key);
            }
            labels.put(key, text);
        });
        return Collections.unmodifiableMap(labels);
    }

    /**
     * Preserves backend labels in the backend-neutral run metadata. Labels are
     * used for attribution (for example, {@code agentId}) and must not be lost
     * when a run is returned from a list query, where the original create request
     * is no longer available.
     */
    private Map<String, Object> toMetadata(RunResponse response, CreateRunRequest request) {
        Map<String, Object> metadata = new LinkedHashMap<>();
        if (request.metadata() != null) {
            metadata.putAll(request.metadata());
        }
        Map<String, String> labels = response.getLabels();
        if (labels != null) {
            labels.forEach((key, value) -> {
                if (key != null && value != null) {
                    metadata.put(key, value);
                }
            });
        }
        return Collections.unmodifiableMap(metadata);
    }

    private tech.kayys.andalus.agent.spi.WorkflowTypes.RunResponse toRunResponse(RunResponse response) {
        return new tech.kayys.andalus.agent.spi.WorkflowTypes.RunResponse(
                workflowRunId(response),
                response.getWorkflowId(),
                toRunStatus(response),
                response.getOutputs() == null ? Map.of() : response.getOutputs(),
                response.getErrorMessage(),
                response.getDurationMs() == null ? 0 : response.getDurationMs(),
                null); // Gamelan RunResponse exposes no updatedAt timestamp.
    }

    private RunStatus toRunStatus(RunResponse response) {
        WorkflowRunId runId = workflowRunId(response);
        return new RunStatus(
                runId,
                firstNonBlank(response.getStatus(), response.getPhase(), "unknown"),
                response.getNodesExecuted() == null ? 0 : response.getNodesExecuted(),
                response.getNodesTotal() == null ? 0 : response.getNodesTotal(),
                response.getDurationMs() == null ? 0 : response.getDurationMs(),
                response.getStartedAt(),
                response.getCompletedAt());
    }

    private RunHistory toRunHistory(ExecutionHistory history) {
        WorkflowRunId runId = new WorkflowRunId(history.getRunId() == null
                ? ""
                : history.getRunId().value());

        List<ExecutionEvent> events = history.getEvents() == null
                ? List.of()
                : history.getEvents().stream()
                        .map(event -> new ExecutionEvent(
                                event.getTimestamp(),
                                event.getEventType() == null ? "unknown" : event.getEventType().name(),
                                firstString(event.getMetadata(), event.getPayload(), "nodeId", "node_id"),
                                firstString(event.getMetadata(), event.getPayload(), "nodeName", "node_name"),
                                eventData(event.getMetadata(), event.getPayload()),
                                event.getError() == null ? null : event.getError().getMessage()))
                        .toList();

        var currentState = history.getCurrentState();
        long durationMs = history.getTotalDuration() == null ? 0 : history.getTotalDuration().toMillis();

        RunStatus finalStatus = new RunStatus(
                runId,
                currentState == null ? "unknown" : currentState.map(Enum::name).orElse("unknown"),
                history.getStatistics() == null ? 0 : history.getStatistics().getCompletedNodes(),
                history.getStatistics() == null ? 0 : history.getStatistics().getTotalNodeExecutions(),
                durationMs,
                history.getCreated(),
                currentState != null && currentState.filter(state -> state.isTerminal()).isPresent()
                        ? history.getLastUpdated()
                        : null);

        return new RunHistory(
                runId,
                history.getWorkflowId() == null ? null : history.getWorkflowId().toString(),
                events,
                latestSnapshot(history.getInputSnapshots()),
                latestSnapshot(history.getOutputSnapshots()),
                finalStatus);
    }

    private Map<String, Object> eventData(Map<String, Object> metadata, Map<String, Object> payload) {
        if ((metadata == null || metadata.isEmpty()) && (payload == null || payload.isEmpty())) {
            return Map.of();
        }
        java.util.LinkedHashMap<String, Object> data = new java.util.LinkedHashMap<>();
        if (metadata != null) {
            data.putAll(metadata);
        }
        if (payload != null) {
            data.putAll(payload);
        }
        return java.util.Collections.unmodifiableMap(data);
    }

    private String firstString(
            Map<String, Object> primary,
            Map<String, Object> secondary,
            String... keys) {
        for (String key : keys) {
            Object value = primary == null ? null : primary.get(key);
            if (value instanceof String text && !text.isBlank()) {
                return text;
            }
            value = secondary == null ? null : secondary.get(key);
            if (value instanceof String text && !text.isBlank()) {
                return text;
            }
        }
        return null;
    }

    private Map<String, Object> latestSnapshot(Map<Instant, Map<String, Object>> snapshots) {
        if (snapshots == null || snapshots.isEmpty()) {
            return Map.of();
        }
        return snapshots.entrySet().stream()
                .max(Map.Entry.comparingByKey())
                .map(Map.Entry::getValue)
                .orElse(Map.of());
    }

    private WorkflowRunId workflowRunId(RunResponse response) {
        return new WorkflowRunId(response.getRunId() == null ? "" : response.getRunId());
    }

    private WorkflowCapabilities defaultCapabilities(String transport) {
        return new WorkflowCapabilities(
                true,
                true,
                true,
                true,
                0, // Gamelan does not currently expose a configured concurrency limit.
                List.of(transport));
    }

    private RuntimeException wrap(String operation, WorkflowRunId runId, Throwable error) {
        LOG.errorf(error, "Failed to %s Gamelan workflow run %s", operation, runId);
        return new RuntimeException("Failed to " + operation + " workflow run: " + error.getMessage(), error);
    }

    private String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return null;
    }

    private <T> Uni<T> tenantBound(String tenantId, java.util.function.Supplier<Uni<T>> operation) {
        try {
            ensureInitialized();
            requireConfiguredTenant(tenantId);
            return operation.get();
        } catch (RuntimeException failure) {
            return Uni.createFrom().failure(failure);
        }
    }

    private void requireConfiguredTenant(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("tenantId must not be blank");
        }
        GamelanClientConfig clientConfig = gamelanClient.config();
        if (clientConfig == null || !tenantId.equals(clientConfig.tenantId())) {
            throw new SecurityException(
                    "Authenticated tenant does not match the configured Gamelan client tenant");
        }
    }

    private void ensureInitialized() {
        if (!initialized) {
            initialize(Map.of());
        }
    }
}
