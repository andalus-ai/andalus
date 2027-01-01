package tech.kayys.andalus.execution.core.lifecycle;

import org.junit.jupiter.api.Test;
import tech.kayys.andalus.execution.lifecycle.*;

import static org.junit.jupiter.api.Assertions.*;

class DefaultExecutionStateMachineTenantTest {

    @Test
    void identicalExecutionIdsHaveIndependentTenantStateAndHistory() {
        DefaultExecutionStateMachine machine = new DefaultExecutionStateMachine();

        assertEquals(ExecutionState.CREATED, machine.state("tenant-a", "exec-1"));
        assertEquals(ExecutionState.CREATED, machine.state("tenant-b", "exec-1"));

        assertTrue(machine.transition("tenant-a", "exec-1",
                ExecutionTransition.of(ExecutionState.CREATED, ExecutionState.ADMITTED, "tenant A")).success());

        assertEquals(ExecutionState.ADMITTED, machine.state("tenant-a", "exec-1"));
        assertEquals(ExecutionState.CREATED, machine.state("tenant-b", "exec-1"));
        assertEquals(1, machine.history("tenant-a", "exec-1").size());
        assertTrue(machine.history("tenant-b", "exec-1").isEmpty());
    }

    @Test
    void blankTenantAndExecutionIdsAreRejected() {
        DefaultExecutionStateMachine machine = new DefaultExecutionStateMachine();
        assertThrows(IllegalArgumentException.class, () -> machine.state(" ", "exec-1"));
        assertThrows(IllegalArgumentException.class, () -> machine.state("tenant-a", " "));
    }
}
