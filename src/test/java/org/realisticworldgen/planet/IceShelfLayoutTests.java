package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class IceShelfLayoutTests {
    @Test void aShallowSmallCoastFloatsOneShelfAndStillRefusesGroundedFringes() {
        var model=new PlanetModel(99,PlanetConfig.Size.SMALL.config());
        var ice=IceShelves.of(model);
        // PlanetBiomeSource asks at quart centres even where no shelf can reach.
        // A rejected claim outside the bins must not start sampling fine terrain.
        var cache=model.columnCache();
        long reads=cache.hits()+cache.misses();
        for(int origin:new int[]{-64,0}) {
            for(int x=origin;x<origin+64;x+=16) for(int z=origin;z<origin+64;z+=16)
                assertFalse(ice.touches(x,z));
            for(int x=origin+2;x<origin+64;x+=4) for(int z=origin+2;z<origin+64;z+=4)
                assertFalse(ice.claims(x,64,z));
        }
        if(ColumnCache.statsEnabled()) assertEquals(reads,cache.hits()+cache.misses());

        var valid=ice.shelves().stream().map(ice::layout).filter(l->l.valid).toList();
        assertEquals(1,valid.size(),"the deep quarter of the basin overstates the depth the ice actually reaches");
        var layout=valid.getFirst();
        assertEquals(4,layout.shelf.id());
        assertTrue(layout.frontBoard>=IceShelves.FRONT_LEAST);
        assertTrue(layout.hingeBoard>=layout.frontBoard);
        assertTrue(layout.area>=IceShelves.LEAST_AREA&&layout.frontLength>0);
        assertTrue(layout.afloat>=IceShelves.AFLOAT_LEAST);
        assertTrue(ice.shelves().stream().map(ice::layout)
                .anyMatch(l->!l.valid&&l.afloat<IceShelves.AFLOAT_LEAST));

        // Check the actual keel, including the undulation and rise above the front height.
        int plain=0,floating=0;
        for(int j=0;j<layout.h;j++) for(int i=0;i<layout.w;i++) {
            if(layout.nodeKind(i,j)!=2||layout.nodeFront(i,j)<=0) continue;
            int x=layout.ox+i*layout.step,z=layout.oz+j*layout.step;
            var a=layout.at(x,z);
            if(a==null||a.part()!=IceShelves.Part.SHELF||a.crack()||a.lake()!=null) continue;
            plain++;
            if(a.keel()>a.ground()) floating++;
        }
        assertTrue(plain>0&&floating>=IceShelves.AFLOAT_LEAST*plain,"a shelf must float on its own footprint");

        // Surface returned by the released locator. Neither a berg nor the landward apron counts.
        int x=1320,z=6792;
        var at=ice.at(x,z);
        assertNotNull(at);
        assertEquals(layout.shelf.id(),at.shelf().id());
        assertEquals(IceShelves.Part.SHELF,at.part());
        assertFalse(at.crack());
        assertNull(at.lake());
        assertEquals(74,at.top());
        assertTrue(ice.claims(x,at.top()+1,z));
        assertTrue(ice.claims(x,at.top()+128,z));
        assertEquals(IceShelves.Material.FIRN,layout.code(at,x,at.top(),z,(int)Math.floor(at.ground())));
    }
}
