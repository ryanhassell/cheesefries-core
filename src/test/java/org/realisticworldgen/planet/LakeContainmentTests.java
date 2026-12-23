package org.realisticworldgen.planet;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LakeContainmentTests {
    private static PlanetGrid grid(PlanetConfig.Topology topology) {
        return new PlanetGrid(new PlanetConfig(4096,32,12,.70,1,.45,63,topology,true));
    }

    private static LakeGraph lake(PlanetGrid grid,int... cells) {
        var height=new float[grid.count];
        Arrays.fill(height,121);
        height[grid.index(0,16,16)]=60;
        for(int cell:cells) height[cell]=75;
        return new LakeGraph(grid,height,new Drainage(grid,height,new float[grid.count],63),63);
    }

    @Test void aSharedInteriorPreservesBedReliefAcrossTheWholeSquare() {
        var g=grid(PlanetConfig.Topology.BOUNDED);
        var graph=lake(g,g.index(0,5,5),g.index(0,6,5),g.index(0,5,6),g.index(0,6,6));
        // Sample at the 64-block grid spacing of the reported lake, including half-cell ties.
        for(int x=0;x<=64;x++) for(int z=0;z<=64;z++) {
            double gx=5+x/64.,gz=5+z/64.,bed=65+.01*x+.04*z;
            assertEquals(121,graph.water(g,0,gx,gz,bed));
            assertEquals(bed,graph.contain(g,0,gx,gz,bed));
        }
    }

    @Test void enclosedCellsAcrossWorldSeamsUseTheSameRule() {
        for(var topology:new PlanetConfig.Topology[]{PlanetConfig.Topology.WRAPPED,PlanetConfig.Topology.CUBE}) {
            var g=grid(topology);
            var graph=lake(g,g.index(0,-1,5),g.index(0,0,5),g.index(0,-1,6),g.index(0,0,6));
            assertEquals(121,graph.water(g,0,-.5,5.5,75));
            assertEquals(75,graph.contain(g,0,-.5,5.5,75));
        }
    }

    @Test void singleCellAndOpenShoreKeepTheOriginalBankProfile() {
        var g=grid(PlanetConfig.Topology.BOUNDED);
        var graph=lake(g,g.index(0,5,5));
        for(int i=0;i<=144;i++) {
            double d=i/64.;
            double rise=Noise.smooth(Noise.clamp((d-.55)/.60,0,1));
            double fade=1-Noise.smooth(Noise.clamp((d-1.45)/.70,0,1));
            assertEquals(Noise.lerp(75,123,rise*fade),graph.contain(g,0,5+d,5,75));
        }
        var open=lake(g,g.index(0,5,5),g.index(0,5,6),g.index(0,6,5));
        assertEquals(graph.contain(g,0,5.5,5.5,75),open.contain(g,0,5.5,5.5,75));
        assertTrue(open.contain(g,0,6.65,6,75)>121);
    }

    @Test void theOuterBankOfAnotherBasinStillAppliesInsideALake() {
        var g=grid(PlanetConfig.Topology.BOUNDED);
        int adjacent=g.index(0,8,5);
        var other=lake(g,adjacent);
        var both=lake(g,g.index(0,5,5),g.index(0,6,5),g.index(0,5,6),g.index(0,6,6),adjacent);
        assertNotEquals(both.lake(g.index(0,6,5)),both.lake(adjacent));
        double bank=other.contain(g,0,5.98,5.2,75);
        assertTrue(bank>75);
        assertEquals(bank,both.contain(g,0,5.98,5.2,75));
    }
}
