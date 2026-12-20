package org.realisticworldgen.planet.riverform;

import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;

import static org.junit.jupiter.api.Assertions.*;

class HeadwaterIsolationTests {
    private static PlanetModel planet(long seed) {
        return new PlanetModel(seed,new PlanetConfig(4096,32,8,.5,1,.45,63,
                PlanetConfig.Topology.BOUNDED,true,4,0));
    }

    @Test void coldColumnDuringAnotherPlanetsTraceMatchesIsolatedSampling() {
        var outer=planet(847);
        var inner=planet(848);
        var isolated=planet(848);
        var expected=isolated.column(1364,-1524);
        var heads=inner.channels.source(Headwaters.class);
        assertEquals(0,heads.profilesBuilt());
        var result=new AtomicReference<PlanetModel.Sample>();
        var tracing=new Headwaters(outer.seed,outer.grid,outer.drainage,outer.rivers,outer.moistureField(),(face,u,v)->{
            if(result.get()==null) {
                assertTrue(RiverFeatures.profiling());
                result.set(inner.column(1364,-1524)); // head 154 is cold
                assertEquals(expected,inner.sample(1364,-1524)); // and now warm
                assertTrue(RiverFeatures.profiling());
            }
            return outer.groundForProfile(face,u,v);
        });
        var actual=tracing.profile(78);
        assertFalse(RiverFeatures.profiling());
        assertEquals(expected,result.get());
        assertEquals(1,heads.profilesBuilt());
        assertSame(actual,tracing.profile(78));
        var reference=outer.channels.source(Headwaters.class).profile(78);
        assertArrayEquals(reference.main().x(),actual.main().x());
        assertArrayEquals(reference.main().z(),actual.main().z());
        assertArrayEquals(reference.main().level(),actual.main().level());
    }

    @Test void equalSeedsCanNestButARepeatNetworkFailsAndUnwinds() {
        var a=planet(847).rivers;
        var b=planet(847).rivers;
        RiverFeatures.profile(a,()->{
            assertThrows(IllegalStateException.class,()->RiverFeatures.profile(b,()->
                    RiverFeatures.profile(a,()->"cycle")));
            assertTrue(RiverFeatures.profiling());
            assertThrows(IllegalStateException.class,()->RiverFeatures.profile(a,()->"same"));
            assertEquals("retry",RiverFeatures.profile(b,()->"retry"));
            assertTrue(RiverFeatures.profiling());
            return null;
        });
        assertFalse(RiverFeatures.profiling());
        assertEquals("clean",RiverFeatures.profile(a,()->"clean"));
    }

    @Test void unscopedCallsKeepTheOriginalStrictGuard() {
        var network=planet(848).rivers;
        assertThrows(IllegalStateException.class,()->RiverFeatures.profile(()->RiverFeatures.profile(()->0)));
        assertThrows(IllegalStateException.class,()->RiverFeatures.profile(()->RiverFeatures.profile(network,()->0)));
        assertThrows(IllegalStateException.class,()->RiverFeatures.profile(network,()->RiverFeatures.profile(()->0)));
        assertFalse(RiverFeatures.profiling());
    }

    @Test void separateWorkerCanUseTheSameNetworkDuringAnActiveTrace() {
        var network=planet(848).rivers;
        try(var worker=Executors.newSingleThreadExecutor()) {
            RiverFeatures.profile(network,()->{
                var result=worker.submit(()->{
                    assertFalse(RiverFeatures.profiling());
                    assertTrue(RiverFeatures.profile(network,RiverFeatures::profiling));
                    return RiverFeatures.profiling();
                });
                assertFalse(assertDoesNotThrow(()->result.get()));
                assertTrue(RiverFeatures.profiling());
                return null;
            });
        }
        assertFalse(RiverFeatures.profiling());
    }
}
