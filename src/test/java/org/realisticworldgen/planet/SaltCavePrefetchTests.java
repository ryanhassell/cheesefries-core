package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.riverform.RiverFormOptions;

import static org.junit.jupiter.api.Assertions.*;

class SaltCavePrefetchTests {
    private static final long SEED=-8017371772679740918L;
    private static final PlanetConfig CONFIG=new PlanetConfig(8192,32,12,.70,1,.45,63,
            PlanetConfig.Topology.BOUNDED,true,1,.75);

    private static long tiles(PlanetModel model) {
        var fine=model.fineErosion();
        return fine.tilesComputed()+fine.tilesLoaded();
    }

    private static long prepare(PlanetModel model) {
        model.prepareSampler();
        CrystalCaves.of(model);
        return tiles(model);
    }

    @Test void batchingLeavesRejectedCoastTilesCold() {
        // Keep the exact pre-shelf walk used when recovering an older planet.
        var model=new PlanetModel(SEED,CONFIG,s->{},RiverFormOptions.PRODUCTION,false);
        long before=prepare(model);
        var salt=SaltCaves.of(model);
        assertEquals(4,salt.districts());
        assertTrue(salt.caves().isEmpty());
        assertTrue(salt.census().contains("90 with no crust over them, 0 off the face"));
        // The unfiltered batch touched twelve tiles, including four used only
        // by coastal draws the final walk rejects without reading the ground.
        assertTrue(tiles(model)-before<=8,
                "prefetch read terrain outside the eligible candidate walk");
        assertRejectedTilesCold(model);
    }

    @Test void shapedLakeBatchCostsOnlyTheTilesNeededByEligibleDraws() {
        var model=new PlanetModel(SEED,CONFIG);
        long before=prepare(model);
        var salt=SaltCaves.of(model);
        assertEquals(4,salt.districts());
        assertTrue(salt.caves().isEmpty());
        assertTrue(salt.census().contains("6 evaporite country cells, 2 arid basin, 4 hot dry coast"),salt.census());
        assertTrue(salt.census().contains("99 with no crust over them, 0 off the face"),salt.census());
        long used=tiles(model)-before;

        // On a fresh copy, three real draws span the entire eligible walk. The two
        // basin draws each straddle four tiles. The later coastal draw overlaps two.
        var control=new PlanetModel(SEED,CONFIG);
        long start=prepare(control);
        for(int[] basin:new int[][]{{-2560,-2044},{-1558,-1486}}) {
            int x=basin[0],z=basin[1];
            assertEquals(Sediment.EVAPORITE.ordinal(),control.sediment(control.grid.cellAt(x,z)));
            control.column(x,z);
        }
        assertEquals(8,tiles(control)-start);
        assertTrue(plain(control,-1477,-1053)>0);
        control.column(-1477,-1053);
        assertEquals(10,tiles(control)-start);
        assertEquals(tiles(control)-start,used,"batch must match the eligible footprint");
        assertEquals(salt.census(),SaltCaves.of(control).census());
        assertEquals(used,tiles(control)-start,"the walk needed tiles outside the three draws");
        assertRejectedTilesCold(model);
    }

    private static double plain(PlanetModel model,int x,int z) {
        var p=model.grid.facePoint(x,z);
        return Sabkhas.of(model).plain(p.face(),p.u(),p.v());
    }

    private static void assertRejectedTilesCold(PlanetModel model) {
        // First two attempts in coastal cells 761 and 510, in batch order. Reading
        // each rejected column now must fetch one previously untouched tile.
        for(int[] point:new int[][]{{2321,1973},{2367,2015},{3825,-249},{3669,-29}}) {
            int x=point[0],z=point[1];
            assertEquals(0,plain(model,x,z));
            long before=tiles(model);
            model.column(x,z);
            assertEquals(before+1,tiles(model),"rejected coast already warmed at "+x+","+z);
        }
    }
}
