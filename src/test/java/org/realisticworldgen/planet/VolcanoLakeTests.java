package org.realisticworldgen.planet;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.DoubleBinaryOperator;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class VolcanoLakeTests {
    private static Volcanoes.Shape shape(int summit) {
        var cone=new Volcanoes.Edifice(0,Volcanoes.Kind.STRATO,Volcanoes.Setting.ARC,
                0,5000,5000,320,240,110,1.35,1,0,80,40,summit,0,.7,.6,.2,true,0,0,0,847);
        return new Volcanoes(new PlanetGrid(PlanetConfig.Size.SMALL.config()),847,List.of(cone),"").shapeOf(cone);
    }

    private static void concurrentSurvey(boolean lava) throws Exception {
        var shape=shape(lava?Volcanoes.LAVA_LAKE:Volcanoes.OPEN);
        var entered=new CountDownLatch(1);
        var release=new CountDownLatch(1);
        var centre=shape.craterCentre();
        DoubleBinaryOperator ground=(x,z)->Math.hypot(x-centre[0],z-centre[1])<23?100:130;
        var once=new AtomicBoolean();
        DoubleBinaryOperator stalled=(x,z)->{
            if(once.compareAndSet(false,true)) {
                entered.countDown();
                try {assertTrue(release.await(5,TimeUnit.SECONDS));}
                catch(InterruptedException e) {throw new AssertionError(e);}
            }
            return ground.applyAsDouble(x,z);
        };
        try(var workers=Executors.newFixedThreadPool(2)) {
            var first=workers.submit(()->lava?shape.pool(stalled):shape.lake(stalled));
            try {
                assertTrue(entered.await(2,TimeUnit.SECONDS));
                var other=workers.submit(()->lava?shape.pool(ground):shape.lake(ground));
                var result=other.get(2,TimeUnit.SECONDS);
                release.countDown();
                assertSame(result,first.get(2,TimeUnit.SECONDS));
                if(!lava)assertNotNull(result);
                DoubleBinaryOperator unexpected=(x,z)->{throw new AssertionError("resurveyed");};
                assertSame(result,lava?shape.pool(unexpected):shape.lake(unexpected));
            } finally {release.countDown();}
        }
    }
    @Test void erosionCanReenterTheCraterFromAnotherWorker() throws Exception {concurrentSurvey(false);}
    @Test void lavaPoolsAlsoSampleOutsideTheMonitor() throws Exception {concurrentSurvey(true);}
    @Test void anEmptyCraterIsStillCached() {
        var shape=shape(Volcanoes.OPEN);
        assertNull(shape.lake((x,z)->80));
        assertNull(shape.lake((x,z)->{throw new AssertionError("resurveyed");}));
    }
}
