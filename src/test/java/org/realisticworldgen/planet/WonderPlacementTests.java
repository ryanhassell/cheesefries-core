package org.realisticworldgen.planet;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.Wonders.Kind.*;

class WonderPlacementTests {
    private final PlanetGrid grid=new PlanetGrid(PlanetConfig.Size.SMALL.config());
    private final float[] height=new float[grid.count],uplift=new float[grid.count],zero=new float[grid.count];
    private final int basin=grid.index(0,80,100);

    private List<Wonders.Wonder> carve() {
        return Wonders.carve(847,grid,height,zero,uplift,zero,zero);
    }

    private void setUpSites(int distance) {
        Arrays.fill(height,100);
        height[basin]=height[basin+distance]=250;
        uplift[basin]=60;
    }

    @Test void twoSeparateBowlsCanShareAnUpland() {
        setUpSites(50);
        var placed=carve();
        assertEquals(List.of(RING_BASIN,AMPHITHEATER),placed.stream().map(Wonders.Wonder::kind).toList());
        assertEquals(basin,placed.getFirst().cell());
        assertEquals(basin+50,placed.getLast().cell());
        assertEquals(155,height[basin]);
        assertEquals(175,height[basin+50]);
        assertEquals(100,height[basin+25]);
    }

    @Test void closeOrClippedBowlsStayRejected() {
        setUpSites(38);
        height[grid.index(0,4,100)]=250;
        assertEquals(List.of(RING_BASIN),carve().stream().map(Wonders.Wonder::kind).toList());
    }

    @Test void largerAndWrappedPlanesKeepOriginalSpacing() {
        for(var topology:List.of(PlanetConfig.Topology.BOUNDED,PlanetConfig.Topology.WRAPPED)) {
            int side=topology==PlanetConfig.Topology.WRAPPED?grid.config.side():grid.config.side()*2;
            var other=new PlanetGrid(new PlanetConfig(side,grid.n,32,.70,1,.45,63,topology,true));
            setUpSites(50);
            var placed=Wonders.carve(847,other,height,zero,uplift,zero,zero);
            assertEquals(List.of(RING_BASIN),placed.stream().map(Wonders.Wonder::kind).toList());
        }
    }

    @Test void anExistingWinnerKeepsItsSiteEvenWithABetterNearbyScore() {
        setUpSites(50);
        int distant=basin+120;
        height[distant]=154;
        var placed=carve();
        assertEquals(2,placed.size());
        assertEquals(AMPHITHEATER,placed.getLast().kind());
        assertEquals(distant,placed.getLast().cell());
        assertEquals(250,height[basin+50]);
    }

    @Test void aFullGapBetweenFootprintsBeatsABetterScoringTightFit() {
        setUpSites(50);
        // Neither site clears the original 104.84-cell spacing. The farther site leaves
        // the entire 35.84-cell gap between radial footprints, despite lower relief.
        int farther=basin+75;
        height[farther]=154;
        var placed=carve();
        assertEquals(List.of(RING_BASIN,AMPHITHEATER),placed.stream().map(Wonders.Wonder::kind).toList());
        assertEquals(farther,placed.getLast().cell());
    }

    @Test void aBowlFitsBesideTheRiftButNotAcrossItsTaperedEnd() {
        float[] crust=new float[grid.count];
        crust[basin]=1;
        Arrays.fill(height,100);
        height[basin]=250;
        var rift=Wonders.shape(RIFT_VALLEY,847,grid,basin,height,grid.config.seaLevel(),
                grid.config.cellWidth(),grid.n);
        assertNotNull(rift);
        int dx=(int)Math.round(40*Math.cos(rift.bearing()));
        int dz=(int)Math.round(40*Math.sin(rift.bearing()));
        int ahead=grid.neighbor(basin,dx,dz),beside=grid.neighbor(basin,-dz,dx);
        uplift[ahead]=uplift[beside]=60;
        height[ahead]=height[beside]=250;

        var placed=Wonders.carve(847,grid,height,zero,uplift,crust,crust);
        assertEquals(List.of(RIFT_VALLEY,RING_BASIN),placed.stream().map(Wonders.Wonder::kind).toList());
        assertEquals(rift,placed.getFirst());
        assertEquals(beside,placed.getLast().cell());
        assertEquals(250,height[ahead]);
    }
}
