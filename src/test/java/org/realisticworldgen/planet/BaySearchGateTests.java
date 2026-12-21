package org.realisticworldgen.planet;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BaySearchGateTests {
    static PlanetModel model() {
        return new PlanetModel(847,new PlanetConfig(4096,32,16,.60,1,.45,63,PlanetConfig.Topology.BOUNDED,true));
    }

    static BioBays.Cluster cluster(BioBays bays) throws Exception {
        var field=BioBays.class.getDeclaredField("clusters");
        field.setAccessible(true);
        return (BioBays.Cluster)((List<?>)field.get(bays)).getFirst();
    }

    @Test void dryChunkAndOysterMarginStayColdUntilRealSeaIsAsked() throws Exception {
        var m=model();
        var b=BioBays.of(m);
        var target=cluster(b);
        var dry=m.column(-830,-510);
        var wet=m.column(-830,-766);
        assertFalse(BioBays.water(dry,63));
        assertTrue(BioBays.water(wet,63));
        assertNull(target.bays);
        assertFalse(b.claimsQuart(-208,16,-128,true,true));
        assertNull(target.bays,"dry biome started a bay search");
        assertFalse(b.claimsQuart(-208,0,-192,false,false));
        assertFalse(b.claimsQuart(-208,22,-192,false,false));
        assertNull(target.bays,"deep or sky quart started a bay search");
        for(int z=-524;z<-484;z++) for(int x=-844;x<-804;x++) assertFalse(b.oysterShore(x,z));
        assertNull(target.bays,"dry oyster pass started a bay search");
        b.claimsQuart(-208,16,-192,false,false);
        assertNotNull(target.bays);
        assertEquals(b.water(wet,-830,-766),b.claimsQuart(-208,16,-192,false,false));
    }

    @Test void dryOysterSupportNearWaterCanStillResolveAnUnsearchedCluster() throws Exception {
        var m=model();
        var b=BioBays.of(m);
        var target=cluster(b);
        // Locate the first dry column along a real transition with lattice water immediately beside it.
        int x=-830;
        for(int z=-766;z<=-510;z+=4) {
            if(!BioBays.water(m.column(x,z),63)||m.column(x,z+4).height()<63) continue;
            boolean shore=b.oysterShore(x,z+4);
            assertNotNull(target.bays,"dry bank with adjacent water was skipped");
            assertEquals(b.bayAt(x,z+4)!=null,shore);
            return;
        }
        fail("fixture no longer crosses the waterline");
    }

    @Test void searchedWaterKeepsItsBiomeAndEmptyBinsAvoidTerrainReads() throws Exception {
        var m=model();
        var b=BioBays.of(m);
        var target=cluster(b);
        var cells=new byte[25];
        java.util.Arrays.fill(cells,(byte)1);
        // A cached water patch around the real sea column (-830,-766).
        target.bays=List.of(new BioBays.Bay(target.id,-830,-766,-830,-766,4,16,400,3,0,.6,.2,.1,
                -210,-194,5,5,cells));
        assertTrue(b.claimsQuart(-208,16,-192,false,false));
        assertTrue(b.oysterShore(-830,-766));
        var cache=m.columnCache();
        long reads=cache.hits()+cache.misses();
        assertFalse(b.claimsQuart(-208,16,-128,false,false));
        assertFalse(b.claimsQuart(0,16,0,false,false));
        if(ColumnCache.statsEnabled()) assertEquals(reads,cache.hits()+cache.misses());
    }
}
