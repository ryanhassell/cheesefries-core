package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class IceShelfLayoutTests {
    @Test void aShallowSmallCoastFloatsOneShelfAndStillRefusesGroundedFringes() {
        var model=new PlanetModel(99,PlanetConfig.Size.SMALL.config());
        var ice=IceShelves.of(model);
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
