package tech.kayys.andalus.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import org.junit.jupiter.api.Test;

import tech.kayys.andalus.agent.AgentContext;

/** Characterizes the lifecycle-first, legacy-fallback recovery policy. */
class AgentExecutionServiceCheckpointFallbackTest {

    @Test
    void lifecycleCheckpointWinsWhenBothStoresHaveAContext() {
        String executionId = "execution-lifecycle-wins";
        AgentContext lifecycleContext = AgentContext.builder().sessionId("lifecycle").build();
        AgentContext legacyContext = AgentContext.builder().sessionId("legacy").build();
        InMemoryCheckpointStore legacyStore = new InMemoryCheckpointStore();
        legacyStore.save(executionId, legacyContext);

        ExecutionCheckpoint lifecycleCheckpoint = ExecutionCheckpoint.of(
                executionId,
                ExecutionStatus.PAUSED,
                ExecutionPhase.CONTEXT,
                1,
                2,
                lifecycleContext);

        Optional<AgentContext> resolved = AgentExecutionService.resolveResumeContext(
                Optional.of(lifecycleCheckpoint), legacyStore, executionId);

        assertSame(lifecycleContext, resolved.orElseThrow());
    }

    @Test
    void legacyStoreIsUsedOnlyWhenLifecycleCheckpointIsAbsent() {
        String executionId = "execution-legacy-fallback";
        AgentContext legacyContext = AgentContext.builder().sessionId("legacy").build();
        InMemoryCheckpointStore legacyStore = new InMemoryCheckpointStore();
        legacyStore.save(executionId, legacyContext);

        Optional<AgentContext> resolved = AgentExecutionService.resolveResumeContext(
                Optional.empty(), legacyStore, executionId);

        assertSame(legacyContext, resolved.orElseThrow());
    }

    @Test
    void legacyFallbackIsAvailableOnlyToAnonymousTenantlessCallers() {
        InMemoryCheckpointStore legacyStore = new InMemoryCheckpointStore();

        assertSame(legacyStore, AgentExecutionService.legacyFallbackStore(
                AgentCallerContext.anonymous(null), legacyStore));
        assertNull(AgentExecutionService.legacyFallbackStore(
                AgentCallerContext.anonymous("tenant-a"), legacyStore));
        assertNull(AgentExecutionService.legacyFallbackStore(
                AgentCallerContext.user("tenant-a", "user-a", java.util.Set.of(), java.util.Set.of()),
                legacyStore));
        assertNull(AgentExecutionService.legacyFallbackStore(
                AgentCallerContext.user(null, "user-a", java.util.Set.of(), java.util.Set.of()),
                legacyStore));
    }

    @Test
    void authenticatedCallersWithoutTenantCannotResolveCheckpointScope() {
        org.junit.jupiter.api.Assertions.assertThrows(
                SecurityException.class,
                () -> AgentExecutionService.checkpointTenantScope(
                        AgentCallerContext.user(null, "user-a", java.util.Set.of(), java.util.Set.of())));
    }

    @Test
    void reservedLegacyNamespaceCannotBeClaimedAsCallerTenant() {
        org.junit.jupiter.api.Assertions.assertThrows(
                SecurityException.class,
                () -> AgentExecutionService.checkpointTenantScope(
                        AgentCallerContext.user(
                                ExecutionCheckpointStore.LEGACY_TENANT_ID,
                                "user-a",
                                java.util.Set.of(),
                                java.util.Set.of())));
    }

    @Test
    void authenticatedCallerUsesItsVerifiedTenantAsCheckpointScope() {
        assertEquals("tenant-a", AgentExecutionService.checkpointTenantScope(
                AgentCallerContext.user("tenant-a", "user-a", java.util.Set.of(), java.util.Set.of())));
    }

    @Test
    void missingLifecycleAndLegacyCheckpointsRemainMissing() {
        Optional<AgentContext> resolved = AgentExecutionService.resolveResumeContext(
                Optional.empty(), null, "execution-missing");

        assertTrue(resolved.isEmpty());
    }
}
