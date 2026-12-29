package tech.kayys.andalus.execution;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExecutionPauseCoordinatorTest {

    @Test
    void pauseRequestClosesAdmissionUntilSafePointIsCommitted() {
        ExecutionPauseCoordinator coordinator = new ExecutionPauseCoordinator();
        assertTrue(coordinator.tryBeginProviderOperation());

        var completion = coordinator.requestPause();
        assertTrue(coordinator.isPauseRequested());
        assertFalse(coordinator.tryBeginProviderOperation());

        AtomicInteger commits = new AtomicInteger();
        coordinator.reachSafePoint(4, step -> {
            assertEquals(4, step);
            commits.incrementAndGet();
        });
        coordinator.reachSafePoint(4, step -> commits.incrementAndGet());

        assertEquals(4, completion.join());
        assertEquals(1, commits.get());
    }

    @Test
    void failedSafePointCommitCompletesRequestExceptionallyAndAllowsRetry() {
        ExecutionPauseCoordinator coordinator = new ExecutionPauseCoordinator();
        var failed = coordinator.requestPause();

        coordinator.reachSafePoint(2, step -> {
            throw new IllegalStateException("checkpoint unavailable");
        });

        assertThrows(CompletionException.class, failed::join);
        assertFalse(coordinator.isPauseRequested());
        assertTrue(coordinator.tryBeginProviderOperation());

        var retry = coordinator.requestPause();
        coordinator.reachSafePoint(3, step -> {});
        assertEquals(3, retry.join());
    }

    @Test
    void normalCompletionRejectsPendingAndFuturePauseRequests() {
        ExecutionPauseCoordinator coordinator = new ExecutionPauseCoordinator();
        var pending = coordinator.requestPause();

        coordinator.completeExecution();

        assertFalse(coordinator.isPauseRequested());
        assertFalse(coordinator.tryBeginProviderOperation());
        assertThrows(java.util.concurrent.CancellationException.class, pending::join);
        assertThrows(CompletionException.class, () -> coordinator.requestPause().join());
    }

    @Test
    void pendingPauseCanBeWithdrawnAfterTimeout() {
        ExecutionPauseCoordinator coordinator = new ExecutionPauseCoordinator();
        var completion = coordinator.requestPause();

        assertTrue(coordinator.cancelPendingRequest());
        assertFalse(coordinator.isPauseRequested());
        assertTrue(coordinator.tryBeginProviderOperation());
        assertThrows(java.util.concurrent.CancellationException.class, completion::join);
    }
}
