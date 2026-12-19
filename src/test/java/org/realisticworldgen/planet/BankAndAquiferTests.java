package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BankAndAquiferTests {
    @Test void aShelfBreakIsNotAnInlandCliff() {
        var grid=new PlanetGrid(PlanetConfig.Size.SMALL.config());
        var heights=new float[grid.count];
        int centre=grid.index(0,8,8);
        int drop=grid.neighbor(centre,1,0);
        int bank=grid.neighbor(centre,-1,0);
        int diagonal=grid.neighbor(centre,1,-1);
        int sea=grid.config.seaLevel();
        java.util.Arrays.fill(heights,sea);
        heights[drop]=sea-11;
        assertFalse(SedimentTransport.steepBank(grid,heights,centre,drop));
        heights[bank]=sea+11;
        assertTrue(SedimentTransport.steepBank(grid,heights,centre,drop));
        // Eleven metres is a steep face at 64 m, but not at 64 sqrt(2).
        heights[diagonal]=sea-11;
        assertFalse(SedimentTransport.steepBank(grid,heights,centre,diagonal));
        heights[diagonal]=sea-15;
        assertTrue(SedimentTransport.steepBank(grid,heights,centre,diagonal));
        heights[centre]=sea-4;
        heights[bank]=sea+6;
        assertFalse(SedimentTransport.steepBank(grid,heights,centre,diagonal));
    }

    @Test void dryPocketsConvergeAndTheBudgetCloses() {
        var m=new PlanetModel(847,PlanetConfig.Size.SMALL.config());
        var t=WaterTable.of(m);
        assertTrue(t.lastChange<WaterTable.TOLERANCE);
        assertTrue(t.sweeps<WaterTable.MAX_SWEEPS);
        assertTrue(t.rechargeTotal>0);
        assertEquals(t.rechargeTotal,t.toSea+t.toRivers+t.toLakes+t.toSeepage+t.toDrains,
                2e-4*t.rechargeTotal);
        int shore=0,sand=0,rock=0;
        for(int i=0;i<m.grid.count;i++) {
            double depth=m.config.seaLevel()-m.height(i);
            if(depth<=-5||depth>=6) continue;
            shore++;
            var sediment=m.transport.sediment(i);
            if(sediment==Sediment.SAND||sediment==Sediment.CARBONATE)sand++;
            if(sediment==Sediment.VOLCANIC)rock++;
        }
        assertTrue(shore>1000);
        assertTrue(sand>=.62*shore);
        assertTrue(rock<=.25*shore);
    }
}
