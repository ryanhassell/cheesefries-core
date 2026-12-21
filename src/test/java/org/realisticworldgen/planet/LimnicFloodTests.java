package org.realisticworldgen.planet;

import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.LimnicLakes.*;

class LimnicFloodTests {
    private static final List<double[]> PATH=List.of(new double[]{-4.75,0,3},new double[]{-1.75,0,6},
            new double[]{1.25,0,9},new double[]{4.25,0,12});

    private static PlanetModel.Sample ground(double h,double water) {
        return new PlanetModel.Sample(h,water,0,.5,0,0,0,0,0,0,null,0,0,0,0,0,0,0,0,0,0);
    }

    // Golden values from the original priority flood, including every sorted margin key and top.
    private static long fingerprint(List<Pool> pools) {
        long h=1;
        for(var p:pools) {
            for(long v:new long[]{p.id(),p.lake(),p.x(),p.z(),Double.doubleToRawLongBits(p.floor()),
                    Double.doubleToRawLongBits(p.surface()),Double.doubleToRawLongBits(p.distance()),
                    p.minX(),p.minZ(),p.maxX(),p.maxZ()}) h=31*h+v;
            for(long k:p.cells()) h=31*h+k;
            for(float top:p.tops()) h=31*h+Float.floatToRawIntBits(top);
        }
        return h;
    }

    private static List<Pool> bowl(double west,double east,boolean repeated) {
        int[] reads={0};
        var result=pools(3,PATH,1,(x,z)->{
            reads[0]++;
            if(z==0&&Math.abs(x)==24&&Double.isFinite(west)) return ground(93,x<0?west:east);
            int q=repeated?Math.floorMod(x+32,64)-32:x;
            return ground(100+(repeated?.014:.0026)*(q*q+z*z),Double.NaN);
        });
        assertEquals(16074,reads[0],"overlapping strides and wet columns read once");
        return result;
    }

    @Test void openTrialLevelsCanRetryWithoutCarryingVisitedOrClaimedCells() {
        var result=bowl(Double.NaN,Double.NaN,false);
        assertEquals(1,result.size());
        var pool=result.getFirst();
        double firstLevel=100+THICK_FAR+(THICK_NEAR-THICK_FAR)*(1-9./REACH);
        assertEquals(firstLevel-2,pool.surface(),1e-12);
        assertEquals(1521,pool.latticeCells());
        assertEquals(0x86a2132322729935L,fingerprint(result));
    }

    @Test void equidistantWaterSourcesKeepTheirOriginalPrecedence() {
        assertTrue(bowl(110,110,false).isEmpty());
        assertTrue(bowl(110,95,false).isEmpty());
        assertEquals(0xf7b0fe35a6fd8ea1L,fingerprint(bowl(95,110,false)));
        assertEquals(0x1113c5ee995c1de5L,fingerprint(bowl(95,95,false)));
    }

    @Test void adjacentPoolsKeepDistinctSortedMarginsAndSignedCoordinates() {
        var result=bowl(95,95,true);
        assertEquals(List.of(0,-64,64),result.stream().map(Pool::x).toList());
        assertEquals(0xf77822a5efdaee55L,fingerprint(result));
    }
}
