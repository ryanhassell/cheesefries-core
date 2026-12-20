package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class QuicksilverRegionCacheTests {
    @Test void idleWorkerDoesNotKeepThePreviousTerrainAfterASaveSwitch() throws ReflectiveOperationException {
        var previous=QuicksilverRegions.fixture(0,0,320,0,.9,847,128);
        var next=QuicksilverRegions.fixture(4096,4096,320,0,.9,848,128);
        assertTrue(previous.claims(0,64,0));
        assertTrue(next.near(0,0).isEmpty());
        assertFalse(next.claims(0,64,0));

        // Check the retention path directly. GC scheduling must not decide whether this regression passes.
        var field=QuicksilverRegions.class.getDeclaredField("MEMO");
        field.setAccessible(true);
        Object memo=((ThreadLocal<?>)field.get(null)).get();
        for(var member:memo.getClass().getDeclaredFields()) {
            member.setAccessible(true);
            Object value=member.get(memo);
            assertNotSame(previous,value,"A worker retaining the region index also retains its planet through Ground");
            assertFalse(value instanceof QuicksilverRegions.Ground,"Ground can capture the planet");
        }
    }

    @Test void sameColumnUsesTheCurrentWorldOutlineAndVerticalBand() {
        var centre=QuicksilverRegions.fixture(-8,-8,320,0,.9,847,128);
        var offset=QuicksilverRegions.fixture(-488,-488,180,0,.9,848,128);
        var lower=new QuicksilverRegions(centre.regions(),(x,z)->80);
        // Same bin and same number of candidates, but the second centre is too far away.
        assertEquals(1,offset.near(-8,-8).size());
        assertEquals(0,offset.regions().getFirst().horizontal(-7.5,-7.5));
        for(int pass=0;pass<4;pass++) {
            assertEquals(1,centre.membership(-8,64,-8));
            assertEquals(0,centre.membership(-8,112,-8));
            assertEquals(0,offset.membership(-8,64,-8));
            assertEquals(0,lower.membership(-8,64,-8));
            assertEquals(1,lower.membership(-8,16,-8));
        }
    }
}
