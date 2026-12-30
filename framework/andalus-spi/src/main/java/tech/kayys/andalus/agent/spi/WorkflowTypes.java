package tech.kayys.andalus.agent.spi;

import java.time.Instant;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Container for workflow-related value types.
 */
public final class WorkflowTypes {

    private WorkflowTypes() {}

    public record WorkflowRunId(String id) {
        @Override public String toString() { return id; }
    }

    public record WorkflowRun(WorkflowRunId runId, String workflowId, String tenantId, Instant createdAt, RunStatus status, Map<String, Object> metadata) {}

    /**
     * Request to create a workflow run. Inputs are execution data; metadata is
     * descriptive run context and must not be substituted for workflow inputs.
     */
    public record CreateRunRequest(
            String workflowId,
            String tenantId,
            String runId,
            Map<String, Object> inputs,
            Map<String, Object> metadata) {

        public CreateRunRequest {
            inputs = immutableCopy(inputs);
            metadata = immutableCopy(metadata);
        }

        private static Map<String, Object> immutableCopy(Map<String, Object> values) {
            return values == null
                    ? Map.of()
                    : Collections.unmodifiableMap(new HashMap<>(values));
        }

        /**
         * Compatibility constructor for the former four-field contract, where
         * the final map represented workflow inputs despite being named metadata.
         */
        @Deprecated
        public CreateRunRequest(
                String workflowId,
                String tenantId,
                String runId,
                Map<String, Object> legacyInputs) {
            this(workflowId, tenantId, runId, legacyInputs, Map.of());
        }

        public static Builder builder() { return new Builder(); }

        public static final class Builder {
            private String workflowId;
            private String tenantId = "default";
            private String runId;
            private Map<String, Object> inputs;
            private Map<String, Object> metadata;

            private Builder() {}
            public Builder workflowId(String v) { this.workflowId = v; return this; }
            public Builder tenantId(String v) { this.tenantId = v; return this; }
            public Builder runId(String v) { this.runId = v; return this; }
            public Builder inputs(Map<String, Object> v) { this.inputs = v; return this; }

            /**
             * Legacy alias for workflow inputs. Use {@link #runMetadata(Map)}
             * for descriptive metadata in the separated request contract.
             */
            @Deprecated
            public Builder metadata(Map<String, Object> v) {
                this.inputs = v;
                return this;
            }

            public Builder runMetadata(Map<String, Object> v) {
                this.metadata = v;
                return this;
            }
            public CreateRunRequest build() {
                return new CreateRunRequest(
                        workflowId,
                        tenantId,
                        runId,
                        inputs == null ? Map.of() : inputs,
                        metadata == null ? Map.of() : metadata);
            }
        }
    }

    public record RunResponse(WorkflowRunId runId, String workflowId, RunStatus status, Map<String, Object> outputs, String error, long durationMs, Instant updatedAt) {}

    public record RunStatus(WorkflowRunId runId, String state, int currentStep, int totalSteps, long durationMs, Instant startedAt, Instant completedAt) {}

    public record RunHistory(WorkflowRunId runId, String workflowId, List<ExecutionEvent> events, Map<String, Object> inputs, Map<String, Object> outputs, RunStatus finalStatus) {}

    public record ExecutionEvent(Instant timestamp, String eventType, String nodeId, String nodeName, Map<String, Object> data, String error) {}

    public record Signal(String name, Map<String, Object> payload) {}

    /**
     * Capabilities reported by a durable workflow backend.
     *
     * <p>{@code maxConcurrentRuns} is the backend's known, configured concurrency
     * limit. A positive value is an explicit limit; {@code 0} means the backend
     * cannot currently report a reliable limit. Implementations must not invent
     * a positive value or use zero to mean that no runs are allowed.</p>
     *
     * <p>{@code supportedTransports} lists transport identifiers actually
     * supported by the backend instance.</p>
     *
     * @param supportsSuspension whether run suspension is supported
     * @param supportsSignals whether external signals are supported
     * @param supportsHistory whether execution history is supported
     * @param supportsVersioning whether workflow versioning is supported
     * @param maxConcurrentRuns known concurrency limit, or {@code 0} when unknown
     * @param supportedTransports transports supported by this backend instance
     */
    public record WorkflowCapabilities(
            boolean supportsSuspension,
            boolean supportsSignals,
            boolean supportsHistory,
            boolean supportsVersioning,
            int maxConcurrentRuns,
            List<String> supportedTransports) {
        public WorkflowCapabilities {
            if (maxConcurrentRuns < 0) {
                throw new IllegalArgumentException("maxConcurrentRuns must be zero (unknown) or positive");
            }
            supportedTransports = supportedTransports == null
                    ? List.of()
                    : List.copyOf(supportedTransports);
        }
    }
}
