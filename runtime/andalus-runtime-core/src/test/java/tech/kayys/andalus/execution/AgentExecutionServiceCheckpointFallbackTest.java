package tech.kayys.andalus.execution;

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
    void missingLifecycleAndLegacyCheckpointsRemainMissing() {
        Optional<AgentContext> resolved = AgentExecutionService.resolveResumeContext(
                Optional.empty(), null, "execution-missing");

        assertTrue(resolved.isEmpty());
    }
}
