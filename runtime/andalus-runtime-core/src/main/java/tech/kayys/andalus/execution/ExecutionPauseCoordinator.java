package tech.kayys.andalus.execution;

import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.function.IntConsumer;

/**
 * Coordinates provider-operation admission with a cooperative ReAct pause.
 *
 * <p>The gate does not interrupt an admitted provider stream. The ReAct loop
 * reports a safe point only after that stream and any tool callback have
 * completed. Persistence and lifecycle publication remain owned by Runtime.</p>
 */
final class ExecutionPauseCoordinator {

    private final Object monitor = new Object();

    private boolean requested;
    private boolean committing;
    private CompletableFuture<Integer> safePoint = new CompletableFuture<>();

    CompletableFuture<Integer> requestPause() {
        synchronized (monitor) {
            if (!requested) {
                requested = true;
                committing = false;
                safePoint = new CompletableFuture<>();
            }
            return safePoint;
        }
    }

    boolean tryBeginProviderOperation() {
        synchronized (monitor) {
            return !requested;
        }
    }

    boolean isPauseRequested() {
        synchronized (monitor) {
            return requested;
        }
    }

    boolean reachSafePoint(int completedModelSteps, IntConsumer commit) {
        CompletableFuture<Integer> completion;
        synchronized (monitor) {
            if (!requested || committing || safePoint.isDone()) {
                return false;
            }
            committing = true;
            completion = safePoint;
        }

        try {
            commit.accept(completedModelSteps);
            completion.complete(completedModelSteps);
            return true;
        } catch (Throwable failure) {
            synchronized (monitor) {
                requested = false;
                committing = false;
            }
            completion.completeExceptionally(failure);
            return false;
        }
    }

    /**
     * Withdraws a timed-out request only if the safe-point commit has not
     * started. Returns false when the commit already owns the decision.
     */
    boolean cancelPendingRequest() {
        CompletableFuture<Integer> completion;
        synchronized (monitor) {
            if (!requested || committing || safePoint.isDone()) {
                return false;
            }
            requested = false;
            completion = safePoint;
        }
        completion.completeExceptionally(new CancellationException("Pause request withdrawn."));
        return true;
    }
}
