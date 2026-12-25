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
    private boolean terminal;
    private CompletableFuture<Integer> safePoint = new CompletableFuture<>();

    CompletableFuture<Integer> requestPause() {
        synchronized (monitor) {
            if (terminal) {
                return CompletableFuture.failedFuture(
                        new IllegalStateException("Execution completed before a pause safe point was reached."));
            }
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
            return !requested && !terminal;
        }
    }

    boolean isPauseRequested() {
        synchronized (monitor) {
            return requested && !terminal;
        }
    }

    boolean reachSafePoint(int completedModelSteps, IntConsumer commit) {
        CompletableFuture<Integer> completion;
        synchronized (monitor) {
            if (!requested || committing || terminal || safePoint.isDone()) {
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

    /** Marks normal completion as the winner when no pause safe point was reached. */
    void completeExecution() {
        CompletableFuture<Integer> completion = null;
        synchronized (monitor) {
            terminal = true;
            if (requested && !committing && !safePoint.isDone()) {
                requested = false;
                completion = safePoint;
            }
        }
        if (completion != null) {
            completion.completeExceptionally(
                    new CancellationException("Execution completed before the requested pause safe point."));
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
