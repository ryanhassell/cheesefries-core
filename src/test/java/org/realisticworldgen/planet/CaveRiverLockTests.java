package org.realisticworldgen.planet;

import java.lang.management.ManagementFactory;
import java.util.Arrays;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CaveRiverLockTests {
    // Sparse rivers leave the regional lithology and ecoregions cold after valley-floor setup.
    private static PlanetModel coldModel() {
        return new PlanetModel(847,new PlanetConfig(4096,32,8,.9,1,.45,63,
                PlanetConfig.Topology.BOUNDED,true,.25,.75));
    }

    @Test void caveRiversLeaveTheModelFreeForTheFirstRockProfile() throws Exception {
        var model=coldModel();
        var bean=ManagementFactory.getThreadMXBean();
        var lookup=new FutureTask<>(model::caveRivers);
        var worker=Thread.ofPlatform().unstarted(lookup);
        // Stop the reader at the exact monitor used by Lithology.regional. Inspect its locks
        // before taking the reverse path so a regression fails without deadlocking the test.
        try {
            synchronized(model.lithology) {
                worker.start();
                while(true) {
                    if(lookup.isDone()) fail("Expected a cold rock profile, got "+lookup.get());
                    var state=bean.getThreadInfo(new long[]{worker.threadId()},true,false)[0];
                    if(state!=null&&state.getThreadState()==Thread.State.BLOCKED
                            &&state.getLockOwnerId()==Thread.currentThread().threadId()) {
                        assertFalse(Arrays.stream(state.getLockedMonitors()).anyMatch(lock->
                                lock.getClassName().equals(PlanetModel.class.getName())
                                &&lock.getIdentityHashCode()==System.identityHashCode(model)),
                                "A rock profile needs the model monitor to build ecoregions");
                        break;
                    }
                    Thread.yield();
                }
                model.lithology.profile(0,0,model.grid.u(0),model.grid.v(0));
            }
        } finally {
            worker.join();
        }
        assertSame(lookup.get(),model.caveRivers());
    }

    @Test void failedProfileLeavesBothDependenciesAndCaveRiversRetryable() {
        var model=coldModel();
        var failure=new IllegalStateException("first rock heat read");
        var first=new AtomicBoolean(true);
        model.lithology.bind(cell->{
            if(first.getAndSet(false)) throw failure;
            return .5;
        },cell->0,model::height);
        assertSame(failure,assertThrows(IllegalStateException.class,model::caveRivers));
        assertNull(model.derived(SolubleBeds.class));
        assertNull(model.derived(WaterTable.class));
        var caves=model.caveRivers();
        assertSame(caves,model.caveRivers());
        assertNotNull(model.derived(SolubleBeds.class));
        assertNotNull(model.derived(WaterTable.class));
    }
}
