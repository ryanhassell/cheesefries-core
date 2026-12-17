package org.realisticworldgen.planet.atmosphere;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Row-band parallelism for grid loops (ATMOSPHERE-DESIGN 3.2, tasks T19 and T29p): rows {@code [0, rows)} are cut into
 * {@code threads} contiguous bands; the calling thread runs the first band itself and the others run on reused worker
 * threads, the caller waiting for all. A band body must write only its own rows' outputs and read nothing another band
 * writes; every reduction runs afterwards, sequentially in index order, so the result never depends on the band count.
 * One band runs on the calling thread with no other thread involved.
 *
 * <p><b>Threads are reused</b> (T29p). The workers come from one process-wide pool of daemon threads that grows on demand
 * (an idle worker is reused, a new one is started only when none is idle, so nested or concurrent calls never wait for a
 * worker and cannot deadlock) and lets a worker that stayed idle for {@link #IDLE_SECONDS} end. A worker runs a band at
 * the priority of the thread that asked for it (the atmosphere worker's below-normal priority on a server), as the
 * per-call threads of T19 did. Band boundaries depend only on {@code rows} and {@code threads}, never on which thread
 * runs a band, so the pool changes nothing but the cost of starting threads.
 *
 * <p>Pure: imports only {@code java.*}. A failure inside a band is rethrown on the caller after every band has ended; an
 * interrupt of the caller is kept (its flag set) and reported after every band has ended, so no band is still writing
 * when the caller returns.
 */
final class RowBands {
    private RowBands() {}

    /** Seconds an idle worker waits for another band before it ends. */
    static final long IDLE_SECONDS = 60;

    private static final AtomicInteger WORKER_IDS = new AtomicInteger();
    private static final ThreadFactory FACTORY = r -> {
        Thread t = new Thread(r, "atmos-band-" + WORKER_IDS.getAndIncrement());
        t.setDaemon(true);
        return t;
    };
    /** Workers on demand: a hand-off queue, no core threads, idle ones end after {@link #IDLE_SECONDS}. */
    private static final ThreadPoolExecutor POOL = new ThreadPoolExecutor(0, Integer.MAX_VALUE, IDLE_SECONDS,
            TimeUnit.SECONDS, new SynchronousQueue<>(), FACTORY);

    /** The body of one band: rows {@code [z0, z1)}. */
    @FunctionalInterface
    interface Body {
        void rows(int z0, int z1);
    }

    /** Workers started since the class loaded (for tests: a second call must not start new ones). */
    static int workersStarted() {
        return WORKER_IDS.get();
    }

    /** Runs {@code body} over {@code rows} rows in {@code threads} bands (clamped to {@code [1, rows]}). */
    static void run(int rows, int threads, Body body) {
        int bands = Math.max(1, Math.min(threads, rows));
        if (bands == 1) {
            body.rows(0, rows);
            return;
        }
        Throwable[] failures = new Throwable[bands];
        CountDownLatch done = new CountDownLatch(bands - 1);
        int priority = Thread.currentThread().getPriority();
        for (int b = 1; b < bands; b++) {
            int z0 = (int) ((long) b * rows / bands);
            int z1 = (int) ((long) (b + 1) * rows / bands);
            int slot = b;
            Runnable band = () -> {
                try {
                    body.rows(z0, z1);
                } catch (RuntimeException | Error e) {
                    failures[slot] = e;
                } finally {
                    done.countDown();
                }
            };
            try {
                POOL.execute(() -> {
                    Thread me = Thread.currentThread();
                    if (me.getPriority() != priority) me.setPriority(priority);
                    band.run();
                });
            } catch (RejectedExecutionException | OutOfMemoryError e) {
                // No worker could be started: the band runs here instead, with the same rows and the same result.
                band.run();
            }
        }
        try {
            body.rows(0, (int) ((long) rows / bands));
        } catch (RuntimeException | Error e) {
            failures[0] = e;
        }
        boolean interrupted = false;
        while (true) {
            try {
                done.await();
                break;
            } catch (InterruptedException e) {
                interrupted = true;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("row band interrupted");
        }
        for (Throwable t : failures) {
            if (t instanceof RuntimeException re) throw re;
            if (t instanceof Error er) throw er;
        }
    }
}
