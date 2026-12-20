package org.realisticworldgen.planet;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DerivedRetryTests {
    @Test void failedBuildIsRetiredBeforeItsWaitersCanRetry() throws Exception {
        var cache=new DerivedCache();
        var failure=new IllegalStateException("failed construction");
        var entered=new CountDownLatch(1);
        var release=new CountDownLatch(1);
        var build=new FutureTask<>(()->cache.getOrBuild(String.class,()->{
            entered.countDown();
            try {release.await();}
            catch(InterruptedException e) {throw new AssertionError(e);}
            throw failure;
        }));
        var owner=Thread.ofPlatform().start(build);
        try {
            entered.await();
            // Observe the publication point directly. Checking after the owner returns
            // would miss the interval between waking waiters and running its finally.
            var flightsField=DerivedCache.class.getDeclaredField("flights");
            flightsField.setAccessible(true);
            var flights=(Map<?,?>)flightsField.get(cache);
            var flight=flights.get(String.class);
            var futureField=flight.getClass().getDeclaredField("future");
            futureField.setAccessible(true);
            var pending=(CompletableFuture<?>)futureField.get(flight);
            var retired=pending.handle((value,error)->error==failure&&flights.get(String.class)!=flight);
            release.countDown();
            assertSame(failure,assertThrows(ExecutionException.class,build::get).getCause());
            assertTrue(retired.join(),"A retry could still see the failed flight");
            assertNull(cache.get(String.class));
            assertEquals("retry",cache.getOrBuild(String.class,()->"retry"));
            assertEquals("retry",cache.getOrBuild(String.class,()->fail("unexpected rebuild")));
        } finally {
            release.countDown();
            owner.join();
        }
    }
}
