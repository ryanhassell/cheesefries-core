package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class WrappedGlacierTests {
    private static Glaciers glaciers(long seed) {
        return Glaciers.of(new PlanetModel(seed,new PlanetConfig(4096,64,16,.5,1.4,.35,63,
                PlanetConfig.Topology.WRAPPED,true)));
    }

    @Test void theTongueContinuesIntoTheOppositeChunkWithTheSameIceAndPortal() {
        var g=glaciers(1);
        var source=g.at(1488,-2049);
        assertNotNull(source);
        assertEquals(Glaciers.Part.ICE,source.part());
        assertTrue(source.thickness()>35);
        assertEquals(source,g.at(1488,2047));
        var layout=g.layout(source.tongue());
        int checked=0;
        for(int x=1472;x<1504;x++) for(int z=2032;z<2048;z++) {
            var a=layout.at(x,z-4096);
            if(a==null||a.part()!=Glaciers.Part.ICE) continue;
            var actual=g.at(x,z);
            assertEquals(a,actual);
            int bed=(int)Math.floor(a.floor()+.5);
            for(int y=bed+1;y<=Math.floor(a.surface());y++)
                assertEquals(layout.code(a,x,y,z-4096,bed),layout.code(actual,x,y,z,bed));
            checked++;
        }
        assertTrue(checked>256);
        var cave=layout.cave;
        assertNotNull(cave);
        assertTrue(layout.caveAir(cave.x(),cave.floor()+1,cave.z()));
        assertTrue(layout.caveAir(cave.x(),cave.floor()+1,cave.z()+4096));
    }

    @Test void aCornerImagePassesBothTheChunkAndBiomeGates() {
        var g=glaciers(8);
        var source=g.at(2048,-2049);
        assertNotNull(source);
        assertEquals(Glaciers.Part.ICE,source.part());
        assertTrue(source.thickness()>30);
        assertTrue(source.tongue().maxZ()<2032);
        assertTrue(g.touches(-2048,2032));
        assertTrue(g.near(-2048,2047,-2048,2047).contains(source.tongue()));
        assertEquals(source,g.at(-2048,2047));
        assertTrue(g.claims(-2048,(int)Math.floor(source.surface()),2047));
        assertEquals(source,g.at(2048,-2049));

        // Only the grounded sheet repeats. Keep the marine margin and berg inventory as generated.
        var coast=g.at(-442,1967-4096);
        assertEquals(Glaciers.Part.ICE,coast.part());
        assertTrue(coast.floor()<=63);
        assertNull(g.at(-442,1967));
        assertEquals(Glaciers.Part.BERG,g.at(-358,1964-4096).part());
        assertNull(g.at(-358,1964));
    }
}
