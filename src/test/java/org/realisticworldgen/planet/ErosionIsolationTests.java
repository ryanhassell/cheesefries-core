package org.realisticworldgen.planet;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;

import static org.junit.jupiter.api.Assertions.*;

@Isolated
class ErosionIsolationTests {
    private static final int X=-608,Z=-1632;
    private static PlanetModel model(long seed) {
        return new PlanetModel(seed,new PlanetConfig(4096,32,8,.9,1,.45,63,
                PlanetConfig.Topology.BOUNDED,true,.25,.75));
    }

    private String cache;
    private Consumer<FineErosion.Probe> probe;

    @BeforeEach void coldTiles() {
        cache=System.clearProperty("rwg.tileCache");
        probe=FineErosion.probe;
    }
    @AfterEach void restore() {
        FineErosion.probe=probe;
        if(cache!=null) System.setProperty("rwg.tileCache",cache);
    }

    @Test void nestedQueryCachesTheSameSurfaceAsAnIndependentPlanet() {
        var control=model(847);
        var expected=control.column(X,Z);
        double profile=control.groundForProfile(0,X/2048.,Z/2048.);
        var outer=model(848);
        var inner=model(847);
        var first=new AtomicBoolean(true);
        FineErosion.probe=tile->{
            if(!first.getAndSet(false)) return;
            assertTrue(FineErosion.computing());
            assertEquals(expected,inner.column(X,Z));
            assertEquals(profile,inner.groundForProfile(0,X/2048.,Z/2048.));
            assertThrows(IllegalStateException.class,()->outer.groundForProfile(0,0,0));
        };
        outer.fineDeposit(1408,1216);
        assertFalse(first.get());
        assertFalse(FineErosion.computing());
        assertEquals(expected,inner.column(X,Z));
        assertEquals(expected,inner.sample(X,Z));
        assertEquals(control.column(X+1,Z-1),inner.column(X+1,Z-1));
    }

    @Test void distinctModelsWithTheSameSeedRestoreOuterGuardAfterNestedFailure() {
        var outer=model(847);
        var inner=model(847);
        var first=new AtomicBoolean(true);
        var failure=new IllegalArgumentException("inner failure");
        FineErosion.probe=tile->{
            assertTrue(FineErosion.computing(outer));
            if(!first.getAndSet(false)) {
                assertTrue(FineErosion.computing(inner));
                assertThrows(IllegalStateException.class,()->outer.groundForProfile(0,0,0));
                throw failure;
            }
            assertFalse(FineErosion.computing(inner));
            assertSame(failure,assertThrows(IllegalArgumentException.class,()->inner.fineDeposit(X,Z)));
            assertTrue(FineErosion.computing(outer));
            assertFalse(FineErosion.computing(inner));
        };
        outer.fineDeposit(X,Z);
        assertFalse(first.get());
        assertFalse(FineErosion.computing());
        FineErosion.probe=null;
        assertEquals(outer.column(X,Z),inner.column(X,Z));
        assertFalse(FineErosion.computing());
    }
}
