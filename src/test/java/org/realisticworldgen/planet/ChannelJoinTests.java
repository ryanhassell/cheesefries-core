package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ChannelJoinTests {
    @Test void sedimentAtTheEdgeOfAnOutletCannotCreateABankfullStep() {
        for(double h:new double[]{62.8,63.46,63.99,64.2}) {
            double base=RiverNetwork.bank(h,1.56,.8,63,63,h,0);
            assertEquals(h,base,1e-12);
            double trace=RiverNetwork.bank(h,1.56,.8,63,63,h,1e-8);
            assertEquals(base,trace,1e-7);
            assertTrue(trace>=base);
            double edge=RiverNetwork.bank(h,1.56,.080001,63,63,h,1);
            assertEquals(base,edge,1e-7);
        }
        assertTrue(RiverNetwork.bank(63.46,1.56,.8,63,63,63.46,1)>64);
    }

    @Test void channelAndLeveeStayContinuousAtTheTwoCellBoundaries() {
        var model=new PlanetModel(847,PlanetConfig.Size.SMALL.config());
        var upper=model.sample(4256-1e-5,-3052.16);
        var lower=model.sample(4256+1e-5,-3052.16);
        assertEquals(1,upper.riverWater()-lower.riverWater(),0);
        assertTrue(Math.max(upper.channelDistance(),lower.channelDistance())<.2);
        assertEquals(upper.riverWater()-upper.height(),lower.riverWater()-lower.height(),.01);
        var a=model.sample(800-1e-5,-1516.16);
        var b=model.sample(800+1e-5,-1516.16);
        assertEquals(model.config.seaLevel(),a.riverWater(),0);
        assertEquals(a.riverWater(),b.riverWater(),0);
        assertEquals(a.height(),b.height(),.01);
        System.out.printf("Join steps %.9f and %.9f%n",upper.height()-lower.height(),Math.abs(b.height()-a.height()));
    }
}
