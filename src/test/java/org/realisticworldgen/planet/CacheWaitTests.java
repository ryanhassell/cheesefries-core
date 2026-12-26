package org.realisticworldgen.planet;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.*;

@Isolated
class CacheWaitTests {
    private static final class Outer {}
    private static final class Dependency {}

    private static void await(CountDownLatch latch) {
        try {
            if(!latch.await(8,SECONDS)) throw new AssertionError("missing latch");
        } catch(InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    private static final class Gate {
        final CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);
        void hold() {
            entered.countDown();
            await(release);
        }
    }

    // Two occupied workers. A spare stealing the local AsyncSupply would mask the bug.
    // Use a bounded wait on the test thread, never a queued task to release the producer.
    private static void exercise(Gate gate,Supplier<?> producer,Supplier<?> reader) throws Exception {
        exercise(gate,producer,reader,null);
    }

    private static void exercise(Gate gate,Supplier<?> producer,Supplier<?> reader,Error expected) throws Exception {
        var pool=new ForkJoinPool(2,ForkJoinPool.defaultForkJoinWorkerThreadFactory,null,false,
                2,2,1,p->true,30,SECONDS);
        var cache=new DerivedCache();
        var builds=new AtomicInteger();
        var queued=new AtomicReference<CompletableFuture<Outer>>();
        var waiting=new AtomicReference<Thread>();
        var started=new CountDownLatch(1);
        var result=new AtomicReference<Object>();
        var enteredDuringBuild=new AtomicBoolean();
        try {
            var first=CompletableFuture.supplyAsync(()->{
                started.countDown();
                await(gate.entered);
                return cache.getOrBuild(Outer.class,()->{
                    builds.incrementAndGet();
                    // Negative control: Java 25 stops helpAsyncBlocker at a non-async queue head.
                    // Test the failure path independently of the sibling reentry on the old implementation.
                    if(expected!=null) pool.execute((Runnable)()->{});
                    queued.set(CompletableFuture.supplyAsync(()->{
                        boolean early=cache.get(Outer.class)==null;
                        // After publication of the dependency the other worker may legally steal
                        // this task before Outer completes. Only same-stack reentry is forbidden.
                        boolean reentered=early&&Thread.currentThread()==waiting.get();
                        enteredDuringBuild.set(reentered);
                        return cache.getOrBuild(Outer.class,()->{
                            throw new AssertionError("second builder");
                        });
                    },pool));
                    waiting.set(Thread.currentThread());
                    if(expected==null) result.set(reader.get());
                    else result.set(assertThrows(Error.class,reader::get));
                    assertTrue(Thread.currentThread().isInterrupted(),"lost interrupt on cache wait");
                    Thread.interrupted();
                    return new Outer();
                });
            },pool);
            await(started);
            var owner=CompletableFuture.supplyAsync(producer,pool);
            await(gate.entered);
            long stop=System.nanoTime()+SECONDS.toNanos(6);
            for(;;) {
                if(first.isDone()) {
                    first.get(1,SECONDS);
                    fail("reader returned before publication");
                }
                var worker=waiting.get();
                if(worker!=null&&(worker.getState()==Thread.State.WAITING||worker.getState()==Thread.State.TIMED_WAITING)) {
                    // Cover both the tile and derived dependency waits without depending on a wait helper name.
                    boolean inside=false;
                    for(var f:worker.getStackTrace())
                        if(f.getClassName().equals(FineErosion.class.getName())||
                                f.getClassName().equals(DerivedCache.class.getName())) inside=true;
                    if(inside) {
                        worker.interrupt();
                        break;
                    }
                }
                if(System.nanoTime()-stop>=0) fail("reader never parked in dependency wait");
                if(Thread.interrupted()) throw new InterruptedException();
                LockSupport.parkNanos(200_000);
            }
            gate.release.countDown();
            var canonical=first.get(10,SECONDS);
            if(expected==null) assertSame(owner.get(5,SECONDS),result.get());
            else {
                assertSame(expected,assertThrows(ExecutionException.class,()->owner.get(5,SECONDS)).getCause());
                assertSame(expected,result.get(),"reader did not receive the original error");
            }
            assertSame(canonical,queued.get().get(5,SECONDS));
            assertSame(canonical,cache.get(Outer.class));
            assertEquals(1,builds.get());
            assertFalse(enteredDuringBuild.get(),"queued sibling ran under the outer construction");
        } finally {
            gate.release.countDown();
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(5,SECONDS),"worker pool did not terminate");
        }
    }

    @Test void waitingForAnotherDerivedKindCannotRunSiblingConstruction() throws Exception {
        var cache=new DerivedCache();
        var gate=new Gate();
        exercise(gate,()->cache.getOrBuild(Dependency.class,()->{
            gate.hold();
            return new Dependency();
        }),()->cache.getOrBuild(Dependency.class,()->fail("reader built the dependency")));
    }

    @Test void waitingForFineTileCannotRunSiblingConstruction() throws Exception {
        String old=System.clearProperty("rwg.tileCache");
        try {
            var model=new PlanetModel(847,new PlanetConfig(4096,32,8,.9,1,.45,63,
                    PlanetConfig.Topology.BOUNDED,true,.25,.75));
            var fine=model.fineErosion();
            var gate=new Gate();
            var first=new AtomicBoolean(true);
            model.lithology.bind(i->{
                if(first.getAndSet(false)) gate.hold();
                return .5;
            },i->0,model::height);
            exercise(gate,()->fine.tileAt(0,2,0),()->fine.tileAt(0,2,0));
            assertEquals(1,fine.tilesComputed());
        } finally {
            if(old!=null) System.setProperty("rwg.tileCache",old);
        }
    }

    @Test void interruptedWaiterSeesSameErrorAndCanRetry() throws Exception {
        var cache=new DerivedCache();
        var gate=new Gate();
        var failure=new AssertionError("controlled dependency failure");
        exercise(gate,()->cache.getOrBuild(Dependency.class,()->{
            gate.hold();
            throw failure;
        }),()->cache.getOrBuild(Dependency.class,()->fail("reader built the dependency")),failure);
        assertNull(cache.get(Dependency.class));
        assertSame(cache.getOrBuild(Dependency.class,Dependency::new),cache.get(Dependency.class));
    }

    @Test void actualRecursionStillFailsAndDoesNotPoisonRetry() throws Exception {
        var pool=new ForkJoinPool(1);
        try {
            var cache=new DerivedCache();
            var task=CompletableFuture.supplyAsync(()->cache.getOrBuild(Outer.class,
                    ()->cache.getOrBuild(Outer.class,Outer::new)),pool);
            var thrown=assertThrows(ExecutionException.class,()->task.get(5,SECONDS));
            assertInstanceOf(IllegalStateException.class,thrown.getCause());
            assertNull(cache.get(Outer.class));
            assertSame(cache.getOrBuild(Outer.class,Outer::new),cache.get(Outer.class));
        } finally {
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(5,SECONDS),"recursion pool did not terminate");
        }
    }
}
