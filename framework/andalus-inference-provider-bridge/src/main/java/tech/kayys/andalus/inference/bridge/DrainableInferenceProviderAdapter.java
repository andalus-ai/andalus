package tech.kayys.andalus.inference.bridge;

import tech.kayys.andalus.harness.inference.InferenceProviderAdapter;
import tech.kayys.andalus.harness.inference.InferenceRequest;
import tech.kayys.andalus.harness.inference.InferenceResult;
import tech.kayys.andalus.harness.inference.InferenceStatus;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Adds an explicit stop-accepting and in-flight drain boundary around an
 * inference adapter.
 *
 * <p>Hosts must stop acceptance, unregister the wrapper from dispatch, and
 * then await drain before shutting down the underlying provider. A request
 * that resolved the wrapper immediately before it was unregistered is still
 * rejected once stopAccepting() wins the admission lock.</p>
 */
public final class DrainableInferenceProviderAdapter implements InferenceProviderAdapter {

    private final InferenceProviderAdapter delegate;
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition drained = lock.newCondition();
    private boolean accepting = true;
    private int inFlight;

    public DrainableInferenceProviderAdapter(InferenceProviderAdapter delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate cannot be null");
    }

    @Override
    public String providerId() {
        return delegate.providerId();
    }

    @Override
    public boolean supports(String modelId) {
        lock.lock();
        try {
            return accepting && delegate.supports(modelId);
        } finally {
            lock.unlock();
        }
    }

    @Override
    public CompletionStage<InferenceResult> execute(InferenceRequest request) {
        lock.lock();
        try {
            if (!accepting) {
                return CompletableFuture.completedFuture(
                        InferenceResult.failed(InferenceStatus.PROVIDER_UNAVAILABLE,
                                "Provider is stopping and no longer accepts requests"));
            }
            inFlight++;
        } finally {
            lock.unlock();
        }

        final CompletionStage<InferenceResult> execution;
        try {
            execution = delegate.execute(request);
            if (execution == null) {
                completeOne();
                return CompletableFuture.completedFuture(
                        InferenceResult.failed(InferenceStatus.FAILED,
                                "Provider returned no execution stage"));
            }
        } catch (RuntimeException failure) {
            completeOne();
            return CompletableFuture.completedFuture(
                    InferenceResult.failed(InferenceStatus.FAILED,
                            "Provider execution could not be started: " + failure.getClass().getSimpleName()));
        }

        try {
            return execution.whenComplete((result, failure) -> completeOne());
        } catch (RuntimeException callbackFailure) {
            completeOne();
            return CompletableFuture.completedFuture(
                    InferenceResult.failed(InferenceStatus.FAILED,
                            "Provider completion tracking failed: "
                                    + callbackFailure.getClass().getSimpleName()));
        }
    }

    /**
     * Atomically prevents new invocations, including calls holding a previously
     * resolved reference to this adapter.
     */
    public void stopAccepting() {
        lock.lock();
        try {
            accepting = false;
            signalIfDrained();
        } finally {
            lock.unlock();
        }
    }

    /**
     * Waits until every invocation admitted before stopAccepting() completes.
     *
     * @return true when drained; false when the timeout expires
     * @throws IllegalStateException if called before stopAccepting()
     */
    public boolean awaitDrained(Duration timeout) throws InterruptedException {
        Objects.requireNonNull(timeout, "timeout cannot be null");
        if (timeout.isNegative()) {
            throw new IllegalArgumentException("timeout cannot be negative");
        }
        long remaining = timeout.toNanos();
        lock.lockInterruptibly();
        try {
            if (accepting) {
                throw new IllegalStateException("stopAccepting() must be called before awaiting drain");
            }
            while (inFlight > 0) {
                if (remaining <= 0) {
                    return false;
                }
                remaining = drained.awaitNanos(remaining);
            }
            return true;
        } finally {
            lock.unlock();
        }
    }

    public int inFlightCount() {
        lock.lock();
        try {
            return inFlight;
        } finally {
            lock.unlock();
        }
    }

    public boolean isAccepting() {
        lock.lock();
        try {
            return accepting;
        } finally {
            lock.unlock();
        }
    }

    private void completeOne() {
        lock.lock();
        try {
            if (inFlight <= 0) {
                throw new IllegalStateException("Inference in-flight counter underflow");
            }
            inFlight--;
            signalIfDrained();
        } finally {
            lock.unlock();
        }
    }

    private void signalIfDrained() {
        if (!accepting && inFlight == 0) {
            drained.signalAll();
        }
    }
}
