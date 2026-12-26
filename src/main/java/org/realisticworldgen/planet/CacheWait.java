package org.realisticworldgen.planet;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.ForkJoinTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;

/**
 * Wait for a cache entry that another caller already owns and is building inline.
 *
 * A worker joining an unfinished CompletableFuture can run an unrelated asynchronous
 * chunk job before it parks. That job can re-enter the cave builder on the very same
 * stack while the cave builder is waiting for an erosion tile. Let the pool compensate
 * for a parked worker, but never borrow this worker for a second chunk in that interval.
 * Only use this for synchronous cache owners, never queued computations.
 */
final class CacheWait implements ForkJoinPool.ManagedBlocker {
    private final CompletableFuture<?> result;
    private final Semaphore ready = new Semaphore(0);

    private CacheWait(CompletableFuture<?> result) {
        this.result = result;
        result.whenComplete((value, failure) -> ready.release());
    }

    @Override public boolean isReleasable() {
        return result.isDone();
    }

    @Override public boolean block() {
        if (!isReleasable()) ready.acquireUninterruptibly();
        return true;
    }

    static <T> T join(CompletableFuture<T> result) {
        if (!result.isDone() && ForkJoinTask.inForkJoinPool()) {
            var waiter = new CacheWait(result);
            try {
                ForkJoinPool.managedBlock(waiter);
            } catch (InterruptedException stopping) {
                Thread.currentThread().interrupt();
                waiter.block();
            } catch (RejectedExecutionException saturated) {
                // At the pool's spare-worker limit the owner is still running.
                waiter.block();
            }
        }
        // Preserve the future's original failure and cancellation semantics.
        return result.join();
    }
}
