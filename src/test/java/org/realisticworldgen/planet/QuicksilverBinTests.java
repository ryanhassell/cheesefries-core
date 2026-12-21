package org.realisticworldgen.planet;

import java.util.ArrayList;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class QuicksilverBinTests {
    @Test void emptyBinsAndSaveChangesInvalidateThePreviousOutline() {
        var a=QuicksilverRegions.fixture(2,2,250,0,.8,1,128);
        var b=QuicksilverRegions.fixture(8194,8194,250,0,.8,2,128);
        var c=QuicksilverRegions.fixture(490,490,180,0,.8,3,128);
        assertEquals(1,c.near(2,2).size());
        assertEquals(0,c.regions().getFirst().horizontal(2.5,2.5));
        for(int i=0;i<3;i++) {
            // Same raw x XOR z, different bins. Both hits and misses must be local.
            assertTrue(a.claims(2,64,2));
            assertFalse(a.claims(8194,64,8194));
            assertFalse(a.claims(8194,68,8194));
            assertTrue(b.claims(8194,64,8194));
            assertFalse(b.claims(2,64,2));
            assertTrue(a.claims(2,64,2));
            assertFalse(c.claims(2,64,2));
        }
    }

    @Test void differentBlocksOfOneQuartCanHaveDifferentOutlines() {
        var regions=QuicksilverRegions.fixture(-512,512,200,0,.8,847,128);
        var r=regions.regions().getFirst();
        int different=0;
        for(int x=-896;x<-128;x+=4) {
            double left=r.horizontal(x+.5,512.5),right=r.horizontal(x+3.5,512.5);
            if(left!=right)different++;
            assertEquals(left,regions.membership(x,64,512));
            assertEquals(right,regions.membership(x+3,64,512));
            assertEquals(left,regions.membership(x,64,512));
        }
        assertTrue(different>0);
    }

    @Test void sectionOrderMatchesDirectMembershipOnBothSidesOfBinEdges() {
        for(int count:new int[]{1,9}) {
            var rows=new ArrayList<QuicksilverRegions.Region>();
            for(int i=0;i<count;i++)
                rows.add(new QuicksilverRegions.Region(i,i,-512+8*i,512-8*i,200,.8,false,.7,.6,.2,847+i));
            var regions=new QuicksilverRegions(rows,(x,z)->96+Math.floorMod(x+z,11));
            assertEquals(count,regions.near(-512,512).size());
            for(int y=-46;y<=74;y+=4) for(int z:new int[]{510,514,650})
                for(int x:new int[]{-1026,-710,-514,-510,-390,-2,2}) {
                    double expected=0;
                    for(var r:rows)
                        expected=Math.max(expected,r.horizontal(x+.5,z+.5)
                                *QuicksilverRegions.vertical(regions.ground(x,z)-y,y));
                    assertEquals(expected,regions.membership(x,y,z));
                }
        }
    }
}
