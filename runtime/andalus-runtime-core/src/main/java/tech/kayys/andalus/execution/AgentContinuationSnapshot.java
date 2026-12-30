package tech.kayys.andalus.execution;

import java.math.BigInteger;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Versioned, Runtime-owned description of the state needed to continue an
 * agent execution. This value is stored in ExecutionCheckpoint metadata and
 * encoded by the existing allow-listed CheckpointValueCodec.
 *
 * <p>It is deliberately a value object: it contains stable identifiers and
 * immutable revisions, never live provider/tool instances or credentials.
 * It does not claim that a continuation cursor is executable until the ReAct
 * loop emits and consumes the same safe-point contract.</p>
 */
public record AgentContinuationSnapshot(
        int schemaVersion,
        String executionId,
        String tenantId,
        String ownerSubject,
        String principalType,
        String agentId,
        String logicalAgentId,
        String definitionResourceId,
        String agentRevision,
        String agentDefinitionSha256,
        String invocationId,
        Map<String, Object> normalizedInvocation,
        ExecutionBudgetSnapshot budget,
        ReactCursor cursor,
        ProviderModelReference providerModel,
        List<ToolReference> tools,
        HostDefinitionRevision hostDefinitionRevision) {

    /**
     * Source-compatible constructor for schema 1/2 callers without the
     * explicit logical/resource identity fields introduced in schema 3.
     */
    public AgentContinuationSnapshot(int schemaVersion, String executionId, String tenantId,
            String ownerSubject, String principalType, String agentId, String agentRevision,
            String agentDefinitionSha256, String invocationId, Map<String, Object> normalizedInvocation,
            ExecutionBudgetSnapshot budget, ReactCursor cursor, ProviderModelReference providerModel,
            List<ToolReference> tools, HostDefinitionRevision hostDefinitionRevision) {
        this(schemaVersion, executionId, tenantId, ownerSubject, principalType, agentId, null, null,
                agentRevision, agentDefinitionSha256, invocationId, normalizedInvocation, budget, cursor,
                providerModel, tools, hostDefinitionRevision);
    }

    /** Schema 3 constructor when no host-owned definition revision is available. */
    public AgentContinuationSnapshot(int schemaVersion, String executionId, String tenantId,
            String ownerSubject, String principalType, String agentId, String logicalAgentId,
            String definitionResourceId, String agentRevision, String agentDefinitionSha256,
            String invocationId, Map<String, Object> normalizedInvocation, ExecutionBudgetSnapshot budget,
            ReactCursor cursor, ProviderModelReference providerModel, List<ToolReference> tools) {
        this(schemaVersion, executionId, tenantId, ownerSubject, principalType, agentId, logicalAgentId,
                definitionResourceId, agentRevision, agentDefinitionSha256, invocationId, normalizedInvocation,
                budget, cursor, providerModel, tools, null);
    }

    /** Source-compatible constructor for callers without a host revision. */
    public AgentContinuationSnapshot(int schemaVersion, String executionId, String tenantId,
            String ownerSubject, String principalType, String agentId, String agentRevision,
            String agentDefinitionSha256, String invocationId, Map<String, Object> normalizedInvocation,
            ExecutionBudgetSnapshot budget, ReactCursor cursor, ProviderModelReference providerModel,
            List<ToolReference> tools) {
        this(schemaVersion, executionId, tenantId, ownerSubject, principalType, agentId, agentRevision,
                agentDefinitionSha256, invocationId, normalizedInvocation, budget, cursor, providerModel,
                tools, null);
    }

    /** Latest schema; schema 1 and 2 remain readable for existing checkpoints. */
    public static final int SCHEMA_VERSION = 3;
    public static final int MIN_SUPPORTED_SCHEMA_VERSION = 1;
    public static final String METADATA_KEY = "andalus.runtime.agent-continuation";
    /** Stable logical agent key; distinct from the legacy workspace-facing agentId. */
    public static final String LOGICAL_AGENT_ID_METADATA_KEY = "andalus.runtime.logical-agent-id";
    /** Generated AgentDefinition resource instance ID; diagnostic/reference only. */
    public static final String DEFINITION_RESOURCE_ID_METADATA_KEY =
            "andalus.runtime.agent-definition-resource-id";
    /** Exact immutable revision coordinate supplied by the owning host adapter. */
    public static final String HOST_DEFINITION_REVISION_METADATA_KEY =
            "andalus.runtime.host-definition-revision";
    private static final Pattern SHA_256 = Pattern.compile("[a-f0-9]{64}");
    private static final Pattern SECRET_KEY =
            Pattern.compile("(?i).*(password|passwd|secret|credential|api[-_]?key|access[-_]?token|refresh[-_]?token|private[-_]?key).*");

    public AgentContinuationSnapshot {
        if (schemaVersion < MIN_SUPPORTED_SCHEMA_VERSION || schemaVersion > SCHEMA_VERSION) {
            throw new IllegalArgumentException("Unsupported agent continuation schema: " + schemaVersion);
        }
        if (schemaVersion == 1 && hostDefinitionRevision != null) {
            throw new IllegalArgumentException("Schema 1 cannot contain a host definition revision");
        }
        if (schemaVersion < 3 && (logicalAgentId != null || definitionResourceId != null)) {
            throw new IllegalArgumentException("Schemas 1 and 2 cannot contain explicit agent identity fields");
        }
        if (schemaVersion == 3) {
            if (logicalAgentId == null || logicalAgentId.isBlank()) {
                throw new IllegalArgumentException("logicalAgentId must not be blank");
            }
            if (definitionResourceId == null || definitionResourceId.isBlank()) {
                throw new IllegalArgumentException("definitionResourceId must not be blank");
            }
        }
        requireText(executionId, "executionId");
        requireText(tenantId, "tenantId");
        requireText(ownerSubject, "ownerSubject");
        requireText(principalType, "principalType");
        requireText(agentId, "agentId");
        requireText(agentRevision, "agentRevision");
        requireDigest(agentDefinitionSha256, "agentDefinitionSha256");
        requireText(invocationId, "invocationId");
        normalizedInvocation = immutableInvocation(normalizedInvocation);
        Objects.requireNonNull(budget, "budget");
        Objects.requireNonNull(cursor, "cursor");
        Objects.requireNonNull(providerModel, "providerModel");
        tools = tools == null ? List.of() : List.copyOf(tools);
        if (hostDefinitionRevision != null
                && (!tenantId.equals(hostDefinitionRevision.tenantId())
                || !(schemaVersion >= 3 ? logicalAgentId : agentId).equals(hostDefinitionRevision.definitionId()))) {
            throw new IllegalArgumentException("Host definition revision does not match snapshot tenant/agent identity");
        }
    }

    /**
     * Verifies that this continuation payload belongs to the lifecycle
     * checkpoint carrying it. Tenant and principal authorization must still
     * be re-evaluated by the resume service.
     */
    public void validateAgainst(ExecutionCheckpoint checkpoint) {
        Objects.requireNonNull(checkpoint, "checkpoint");
        if (!executionId.equals(checkpoint.executionId())) {
            throw new IllegalArgumentException(
                    "Agent continuation executionId does not match lifecycle checkpoint");
        }

        // A continuation snapshot is executable only when its tenant and
        // principal binding match the lifecycle checkpoint. These checks do
        // not replace fresh authorization at resume time.
        requireCheckpointIdentity(checkpoint, "tenantId", tenantId);
        requireCheckpointIdentity(checkpoint, "agentId", agentId);
        if (schemaVersion >= 3) {
            requireCheckpointIdentity(checkpoint, LOGICAL_AGENT_ID_METADATA_KEY, logicalAgentId);
            requireCheckpointIdentity(checkpoint, DEFINITION_RESOURCE_ID_METADATA_KEY, definitionResourceId);
        }
        requireCheckpointIdentity(checkpoint, "principalType", principalType);
        requireCheckpointIdentity(checkpoint, "principalId", ownerSubject);

        Object rawCursor = checkpoint.metadata().get(REACT_CURSOR_METADATA_KEY);
        if (rawCursor == null) {
            throw new IllegalArgumentException("Lifecycle checkpoint is missing its typed ReAct cursor");
        }
        ReactCursor checkpointCursor = ReactCursor.fromMetadataValue(rawCursor);
        if (!cursor.equals(checkpointCursor)) {
            throw new IllegalArgumentException(
                    "Agent continuation cursor does not match lifecycle checkpoint cursor");
        }

        Object rawHostRevision = checkpoint.metadata().get(HOST_DEFINITION_REVISION_METADATA_KEY);
        if (hostDefinitionRevision == null) {
            if (rawHostRevision != null) {
                throw new IllegalArgumentException(
                        "Lifecycle checkpoint contains an unbound host definition revision");
            }
        } else {
            if (rawHostRevision == null) {
                throw new IllegalArgumentException(
                        "Lifecycle checkpoint is missing its host definition revision");
            }
            HostDefinitionRevision checkpointRevision =
                    HostDefinitionRevision.fromMetadataValue(rawHostRevision);
            if (!hostDefinitionRevision.equals(checkpointRevision)) {
                throw new IllegalArgumentException(
                        "Agent continuation host definition revision does not match lifecycle checkpoint");
            }
        }
    }

    private static void requireCheckpointIdentity(
            ExecutionCheckpoint checkpoint, String metadataKey, String expected) {
        Object rawValue = checkpoint.metadata().get(metadataKey);
        if (!(rawValue instanceof String actual) || actual.isBlank()) {
            throw new IllegalArgumentException(
                    "Lifecycle checkpoint is missing required identity metadata: " + metadataKey);
        }
        if (!expected.equals(actual)) {
            throw new IllegalArgumentException(
                    "Agent continuation " + metadataKey + " does not match lifecycle checkpoint");
        }
    }

    public Map<String, Object> toMetadataValue() {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("schemaVersion", schemaVersion);
        value.put("executionId", executionId);
        value.put("tenantId", tenantId);
        value.put("ownerSubject", ownerSubject);
        value.put("principalType", principalType);
        value.put("agentId", agentId);
        if (schemaVersion >= 3) {
            value.put("logicalAgentId", logicalAgentId);
            value.put("definitionResourceId", definitionResourceId);
        }
        value.put("agentRevision", agentRevision);
        value.put("agentDefinitionSha256", agentDefinitionSha256);
        if (hostDefinitionRevision != null) {
            value.put("hostDefinitionRevision", hostDefinitionRevision.toMetadataValue());
        }
        value.put("invocationId", invocationId);
        value.put("normalizedInvocation", normalizedInvocation);
        value.put("budget", Map.of(
                "maxIterations", budget.maxIterations(),
                "maxInputTokens", budget.maxInputTokens(),
                "maxOutputTokens", budget.maxOutputTokens(),
                "deadlineAt", budget.deadlineAt() == null ? "" : budget.deadlineAt().toString()));
        value.put("cursor", Map.of(
                "turnIndex", cursor.turnIndex(),
                "stepIndex", cursor.stepIndex(),
                "safePoint", cursor.safePoint().name(),
                "pendingOperationId", cursor.pendingOperationId() == null ? "" : cursor.pendingOperationId()));
        value.put("providerModel", Map.of(
                "providerId", providerModel.providerId(),
                "modelId", providerModel.modelId(),
                "configurationRevision", providerModel.configurationRevision(),
                "configurationSha256", providerModel.configurationSha256()));
        value.put("tools", tools.stream().map(tool -> Map.<String, Object>of(
                "toolId", tool.toolId(),
                "revision", tool.revision(),
                "schemaSha256", tool.schemaSha256())).toList());
        return Collections.unmodifiableMap(value);
    }

    public static Optional<AgentContinuationSnapshot> fromMetadata(Map<String, Object> metadata) {
        if (metadata == null || !metadata.containsKey(METADATA_KEY)) return Optional.empty();
        Map<?, ?> value = requireMap(metadata.get(METADATA_KEY), "agent continuation");
        Map<?, ?> budgetValue = requireMap(value.get("budget"), "budget");
        Map<?, ?> cursorValue = requireMap(value.get("cursor"), "cursor");
        Map<?, ?> providerValue = requireMap(value.get("providerModel"), "providerModel");
        List<ToolReference> tools = new ArrayList<>();
        Object rawTools = value.get("tools");
        if (!(rawTools instanceof List<?> list)) throw invalid("tools", "a list");
        for (Object rawTool : list) {
            Map<?, ?> tool = requireMap(rawTool, "tool");
            tools.add(new ToolReference(
                    string(tool, "toolId"), string(tool, "revision"), string(tool, "schemaSha256")));
        }
        HostDefinitionRevision hostRevision = null;
        Object rawHostRevision = value.get("hostDefinitionRevision");
        if (rawHostRevision != null) {
            Map<?, ?> host = requireMap(rawHostRevision, "hostDefinitionRevision");
            hostRevision = new HostDefinitionRevision(
                    string(host, "hostNamespace"), string(host, "tenantId"),
                    string(host, "definitionKind"), string(host, "definitionId"),
                    Math.toIntExact(number(host, "publishedVersion")),
                    string(host, "documentSha256"),
                    Math.toIntExact(number(host, "mapperCompatibilityVersion")));
        }
        Object invocation = value.get("normalizedInvocation");
        Map<?, ?> rawInvocation = requireMap(invocation, "normalizedInvocation");
        Map<String, Object> invocationMap = new LinkedHashMap<>();
        rawInvocation.forEach((key, item) -> {
            if (!(key instanceof String text)) throw invalid("normalizedInvocation key", "a string");
            invocationMap.put(text, item);
        });
        return Optional.of(new AgentContinuationSnapshot(
                Math.toIntExact(number(value, "schemaVersion")),
                string(value, "executionId"),
                string(value, "tenantId"),
                string(value, "ownerSubject"),
                string(value, "principalType"),
                string(value, "agentId"),
                optionalString(value, "logicalAgentId"),
                optionalString(value, "definitionResourceId"),
                string(value, "agentRevision"),
                string(value, "agentDefinitionSha256"),
                string(value, "invocationId"),
                invocationMap,
                new ExecutionBudgetSnapshot(
                        number(budgetValue, "maxIterations"),
                        number(budgetValue, "maxInputTokens"),
                        number(budgetValue, "maxOutputTokens"),
                        optionalInstant(budgetValue, "deadlineAt")),
                new ReactCursor(
                        number(cursorValue, "turnIndex"),
                        number(cursorValue, "stepIndex"),
                        SafePoint.valueOf(string(cursorValue, "safePoint")),
                        emptyToNull(string(cursorValue, "pendingOperationId"))),
                new ProviderModelReference(
                        string(providerValue, "providerId"),
                        string(providerValue, "modelId"),
                        string(providerValue, "configurationRevision"),
                        string(providerValue, "configurationSha256")),
                tools, hostRevision));
    }

    private static Map<String, Object> immutableInvocation(Map<String, Object> source) {
        Objects.requireNonNull(source, "normalizedInvocation");
        Map<String, Object> copy = new LinkedHashMap<>();
        source.forEach((key, value) -> {
            requireText(key, "normalizedInvocation key");
            if (SECRET_KEY.matcher(key).matches()) {
                throw new IllegalArgumentException("Credential-like invocation field is not checkpointable: " + key);
            }
            copy.put(key, immutableValue(value, key));
        });
        return Collections.unmodifiableMap(copy);
    }

    private static Object immutableValue(Object value, String path) {
        if (value == null || value instanceof String || value instanceof Boolean
                || value instanceof Byte || value instanceof Short || value instanceof Integer
                || value instanceof Long || value instanceof BigInteger || value instanceof java.math.BigDecimal
                || value instanceof Instant) return value;
        if (value instanceof Double number) {
            if (!Double.isFinite(number)) throw new IllegalArgumentException("Non-finite invocation number at " + path);
            return java.math.BigDecimal.valueOf(number);
        }
        if (value instanceof Float number) {
            if (!Float.isFinite(number)) throw new IllegalArgumentException("Non-finite invocation number at " + path);
            return java.math.BigDecimal.valueOf(number.doubleValue());
        }
        if (value instanceof List<?> list) {
            List<Object> copy = new ArrayList<>(list.size());
            for (int i = 0; i < list.size(); i++) copy.add(immutableValue(list.get(i), path + "[" + i + "]"));
            return Collections.unmodifiableList(copy);
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> copy = new LinkedHashMap<>();
            map.forEach((key, item) -> {
                if (!(key instanceof String text)) throw new IllegalArgumentException(path + " map keys must be strings");
                if (SECRET_KEY.matcher(text).matches()) {
                    throw new IllegalArgumentException("Credential-like invocation field is not checkpointable: " + text);
                }
                copy.put(text, immutableValue(item, path + "." + text));
            });
            return Collections.unmodifiableMap(copy);
        }
        throw new IllegalArgumentException("Unsupported invocation value at " + path + ": " + value.getClass().getName());
    }

    private static void requireDigest(String value, String field) {
        requireText(value, field);
        if (!SHA_256.matcher(value).matches()) throw new IllegalArgumentException(field + " must be a lowercase SHA-256 hex digest");
    }

    private static String requireText(String value, String field) {
        Objects.requireNonNull(value, field);
        if (value.isBlank()) throw new IllegalArgumentException(field + " must not be blank");
        return value;
    }

    private static Map<?, ?> requireMap(Object value, String field) {
        if (!(value instanceof Map<?, ?> map)) throw invalid(field, "an object");
        return map;
    }

    private static String string(Map<?, ?> map, String field) {
        Object value = map.get(field);
        if (!(value instanceof String text)) throw invalid(field, "a string");
        return text;
    }

    private static String optionalString(Map<?, ?> map, String field) {
        Object value = map.get(field);
        if (value == null) return null;
        if (!(value instanceof String text)) throw invalid(field, "a string");
        return text;
    }

    private static long number(Map<?, ?> map, String field) {
        Object value = map.get(field);
        if (value instanceof BigInteger integer) return integer.longValueExact();
        if (value instanceof Byte || value instanceof Short || value instanceof Integer || value instanceof Long) {
            return ((Number) value).longValue();
        }
        throw invalid(field, "an integer");
    }

    private static Instant optionalInstant(Map<?, ?> map, String field) {
        String value = string(map, field);
        return value.isEmpty() ? null : Instant.parse(value);
    }

    private static String emptyToNull(String value) {
        return value.isEmpty() ? null : value;
    }

    private static IllegalArgumentException invalid(String field, String expected) {
        return new IllegalArgumentException("Agent continuation field '" + field + "' must be " + expected);
    }

    public record ExecutionBudgetSnapshot(long maxIterations, long maxInputTokens,
            long maxOutputTokens, Instant deadlineAt) {
        public ExecutionBudgetSnapshot {
            if (maxIterations < 0 || maxInputTokens < 0 || maxOutputTokens < 0) {
                throw new IllegalArgumentException("Execution budget limits must not be negative");
            }
        }
    }

    /**
     * Encodes the ReAct loop position independently from dependency resolution.
     * This is a cursor contract only: it does not make the checkpoint resumable.
     */
    public static final String REACT_CURSOR_METADATA_KEY = "andalus.runtime.react-cursor";

    public record ReactCursor(long turnIndex, long stepIndex, SafePoint safePoint,
            String pendingOperationId) {
        public ReactCursor {
            if (turnIndex < 0 || stepIndex < 0) {
                throw new IllegalArgumentException("ReAct cursor indexes must not be negative");
            }
            Objects.requireNonNull(safePoint, "safePoint");
            if (pendingOperationId != null && pendingOperationId.isBlank()) {
                throw new IllegalArgumentException("pendingOperationId must be null or non-blank");
            }
        }

        public Map<String, Object> toMetadataValue() {
            Map<String, Object> value = new LinkedHashMap<>();
            value.put("schemaVersion", 1);
            value.put("turnIndex", turnIndex);
            value.put("stepIndex", stepIndex);
            value.put("safePoint", safePoint.name());
            value.put("pendingOperationId", pendingOperationId == null ? "" : pendingOperationId);
            return Collections.unmodifiableMap(value);
        }

        public static ReactCursor fromMetadataValue(Object rawValue) {
            Map<?, ?> value = requireMap(rawValue, "react cursor");
            if (number(value, "schemaVersion") != 1) {
                throw new IllegalArgumentException("Unsupported ReAct cursor schema");
            }
            SafePoint safePoint;
            try {
                safePoint = SafePoint.valueOf(string(value, "safePoint"));
            } catch (IllegalArgumentException invalidSafePoint) {
                throw new IllegalArgumentException("Unsupported ReAct cursor safe point", invalidSafePoint);
            }
            String pendingOperationId = string(value, "pendingOperationId");
            return new ReactCursor(number(value, "turnIndex"), number(value, "stepIndex"),
                    safePoint, emptyToNull(pendingOperationId));
        }
    }

    public enum SafePoint {
        BETWEEN_MODEL_AND_TOOL,
        BETWEEN_TOOL_AND_MODEL,
        AFTER_TOOL_RESULT,
        /** Provider stream and nested tool callbacks are quiescent; the next loop action is a model operation. */
        BETWEEN_PROVIDER_OPERATIONS
    }

    public record ProviderModelReference(String providerId, String modelId,
            String configurationRevision, String configurationSha256) {
        public ProviderModelReference {
            requireText(providerId, "providerId");
            requireText(modelId, "modelId");
            requireText(configurationRevision, "configurationRevision");
            requireDigest(configurationSha256, "configurationSha256");
        }
    }

    /** Immutable host-owned definition coordinate embedded in schema 2 checkpoints. */
    public record HostDefinitionRevision(String hostNamespace, String tenantId, String definitionKind,
            String definitionId, int publishedVersion, String documentSha256,
            int mapperCompatibilityVersion) {
        public HostDefinitionRevision {
            requireText(hostNamespace, "hostNamespace");
            requireText(tenantId, "tenantId");
            requireText(definitionKind, "definitionKind");
            requireText(definitionId, "definitionId");
            requireDigest(documentSha256, "documentSha256");
            if (publishedVersion < 1) throw new IllegalArgumentException("publishedVersion must be >= 1");
            if (mapperCompatibilityVersion < 1) {
                throw new IllegalArgumentException("mapperCompatibilityVersion must be >= 1");
            }
        }

        /** Host-owned canonical document digest; intentionally distinct from the mapped agent digest. */
        public Map<String, Object> toMetadataValue() {
            return Map.of(
                    "hostNamespace", hostNamespace,
                    "tenantId", tenantId,
                    "definitionKind", definitionKind,
                    "definitionId", definitionId,
                    "publishedVersion", publishedVersion,
                    "documentSha256", documentSha256,
                    "mapperCompatibilityVersion", mapperCompatibilityVersion);
        }

        public static HostDefinitionRevision fromMetadataValue(Object rawValue) {
            Map<?, ?> value = requireMap(rawValue, "host definition revision");
            return new HostDefinitionRevision(
                    string(value, "hostNamespace"),
                    string(value, "tenantId"),
                    string(value, "definitionKind"),
                    string(value, "definitionId"),
                    Math.toIntExact(number(value, "publishedVersion")),
                    string(value, "documentSha256"),
                    Math.toIntExact(number(value, "mapperCompatibilityVersion")));
        }
    }

    public record ToolReference(String toolId, String revision, String schemaSha256) {
        public ToolReference {
            requireText(toolId, "toolId");
            requireText(revision, "revision");
            requireDigest(schemaSha256, "schemaSha256");
        }
    }
}
