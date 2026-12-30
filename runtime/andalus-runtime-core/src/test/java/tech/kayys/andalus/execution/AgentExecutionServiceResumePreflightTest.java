package tech.kayys.andalus.execution;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Instant;
import java.util.Map;

import org.junit.jupiter.api.Test;

import tech.kayys.andalus.agent.AgentContext;

class AgentExecutionServiceResumePreflightTest {

    @Test
    void rejectsPausedCheckpointWhoseSafePointIsOnlyDescriptive() {
        ExecutionCheckpoint checkpoint = checkpoint(
                ExecutionStatus.PAUSED,
                Map.of("andalus.runtime.react-safe-point", Map.of(
                        "schemaVersion", 1,
                        "completedModelSteps", 3,
                        "boundary", "BETWEEN_PROVIDER_OPERATIONS",
                        "continuationRestorationAvailable", false)));

        UnsupportedOperationException failure = assertThrows(
                UnsupportedOperationException.class,
                () -> AgentExecutionService.requireContinuationSnapshot(checkpoint));

        assertEquals(
                "The checkpoint does not explicitly declare an executable ReAct continuation.",
                failure.getMessage());
    }

    @Test
    void rejectsCheckpointWithoutExplicitContinuationReadiness() {
        ExecutionCheckpoint checkpoint = checkpoint(ExecutionStatus.PAUSED, Map.of());

        UnsupportedOperationException failure = assertThrows(
                UnsupportedOperationException.class,
                () -> AgentExecutionService.requireContinuationSnapshot(checkpoint));

        assertEquals(
                "The checkpoint does not explicitly declare an executable ReAct continuation.",
                failure.getMessage());
    }

    @Test
    void requiresVersionedSnapshotEvenWhenSafePointClaimsReadiness() {
        ExecutionCheckpoint checkpoint = checkpoint(
                ExecutionStatus.PAUSED,
                Map.of("andalus.runtime.react-safe-point", Map.of(
                        "schemaVersion", 1,
                        "completedModelSteps", 3,
                        "boundary", "BETWEEN_PROVIDER_OPERATIONS",
                        "continuationRestorationAvailable", true)));

        UnsupportedOperationException failure = assertThrows(
                UnsupportedOperationException.class,
                () -> AgentExecutionService.requireContinuationSnapshot(checkpoint));

        assertEquals(
                "The checkpoint has no versioned agent continuation snapshot.",
                failure.getMessage());
    }

    @Test
    void acceptsCheckpointOnlyWhenCompleteSnapshotAndIdentityEvidenceMatch() {
        AgentContinuationSnapshot.ReactCursor cursor = new AgentContinuationSnapshot.ReactCursor(
                2, 3, AgentContinuationSnapshot.SafePoint.BETWEEN_PROVIDER_OPERATIONS, null);
        AgentContinuationSnapshot snapshot = new AgentContinuationSnapshot(
                AgentContinuationSnapshot.SCHEMA_VERSION,
                "execution-1", "tenant-1", "subject-1", "USER",
                "workspace-agent-1", "logical-agent-1", "resource-agent-1",
                "revision-7", "a".repeat(64), "invocation-1", Map.of(),
                new AgentContinuationSnapshot.ExecutionBudgetSnapshot(10, 1000, 500, null),
                cursor,
                new AgentContinuationSnapshot.ProviderModelReference(
                        "provider-1", "model-1", "config-7", "b".repeat(64)),
                java.util.List.of());

        Map<String, Object> metadata = new java.util.LinkedHashMap<>();
        metadata.put("tenantId", snapshot.tenantId());
        metadata.put("agentId", snapshot.agentId());
        metadata.put(AgentContinuationSnapshot.LOGICAL_AGENT_ID_METADATA_KEY, snapshot.logicalAgentId());
        metadata.put(AgentContinuationSnapshot.DEFINITION_RESOURCE_ID_METADATA_KEY, snapshot.definitionResourceId());
        metadata.put("principalType", snapshot.principalType());
        metadata.put("principalId", snapshot.ownerSubject());
        metadata.put(AgentContinuationSnapshot.REACT_CURSOR_METADATA_KEY, cursor.toMetadataValue());
        metadata.put(AgentContinuationSnapshot.METADATA_KEY, snapshot.toMetadataValue());
        metadata.put("andalus.runtime.react-safe-point", Map.of(
                "schemaVersion", 1,
                "completedModelSteps", 3,
                "boundary", "BETWEEN_PROVIDER_OPERATIONS",
                "continuationRestorationAvailable", true));

        AgentContinuationSnapshot restored = AgentExecutionService.requireContinuationSnapshot(
                checkpoint(ExecutionStatus.PAUSED, metadata));

        assertEquals(snapshot, restored);
    }

    @Test
    void rejectsNonPausedCheckpointBeforeReadingContinuationMetadata() {
        ExecutionCheckpoint checkpoint = checkpoint(ExecutionStatus.RUNNING, Map.of());

        assertThrows(
                IllegalStateException.class,
                () -> AgentExecutionService.requireContinuationSnapshot(checkpoint));
    }

    @Test
    void acceptsResumeOnlyForExactTenantAndPrincipalIdentity() {
        Map<String, Object> ownership = Map.of(
                "tenantId", "tenant-a",
                "userId", "user-a",
                "principalType", "USER",
                "principalId", "user-a");

        assertDoesNotThrow(() -> AgentExecutionService.verifyResumeIdentity(
                ownership,
                AgentCallerContext.user("tenant-a", "user-a", java.util.Set.of(), java.util.Set.of())));
    }

    @Test
    void rejectsResumeFromDifferentTenant() {
        Map<String, Object> ownership = Map.of(
                "tenantId", "tenant-a",
                "userId", "user-a",
                "principalType", "USER",
                "principalId", "user-a");

        assertThrows(SecurityException.class, () -> AgentExecutionService.verifyResumeIdentity(
                ownership,
                AgentCallerContext.user("tenant-b", "user-a", java.util.Set.of(), java.util.Set.of())));
    }

    @Test
    void rejectsResumeFromDifferentUserWithinSameTenant() {
        Map<String, Object> ownership = Map.of(
                "tenantId", "tenant-a",
                "userId", "user-a",
                "principalType", "USER",
                "principalId", "user-a");

        assertThrows(SecurityException.class, () -> AgentExecutionService.verifyResumeIdentity(
                ownership,
                AgentCallerContext.user("tenant-a", "user-b", java.util.Set.of(), java.util.Set.of())));
    }

    @Test
    void rejectsAuthenticatedResumeWhenOwnershipMetadataIsMissing() {
        assertThrows(SecurityException.class, () -> AgentExecutionService.verifyResumeIdentity(
                Map.of(),
                AgentCallerContext.user("tenant-a", "user-a", java.util.Set.of(), java.util.Set.of())));
    }

    @Test
    void allowsMetadataFreeResumeOnlyForAnonymousTenantlessCompatibilityCaller() {
        assertDoesNotThrow(() -> AgentExecutionService.verifyResumeIdentity(
                Map.of(), AgentCallerContext.anonymous(null)));
        assertThrows(SecurityException.class, () -> AgentExecutionService.verifyResumeIdentity(
                Map.of(), AgentCallerContext.anonymous("tenant-a")));
    }

    private static ExecutionCheckpoint checkpoint(
            ExecutionStatus status, Map<String, Object> metadata) {
        return new ExecutionCheckpoint(
                ExecutionCheckpointId.create(),
                "execution-1",
                status,
                ExecutionPhase.INFERENCE,
                0,
                ExecutionAttemptId.of("attempt-1"),
                3,
                AgentContext.builder().sessionId("session-1").build(),
                Instant.parse("2026-12-27T00:00:00Z"),
                metadata);
    }
}
