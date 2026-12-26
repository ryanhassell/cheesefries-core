package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.riverform.RiverFormOptions;

import static org.junit.jupiter.api.Assertions.*;

class FlankMarginSpanTests {
    @Test void mixedChambersRetainTheirOpeningsWaterAndAccessRoutes() {
        // The easternmost chamber on 847 is now dry. Keep its full shell check
        // and cover a third mixed, multi-chunk opening on the same preset.
        verify(new PlanetModel(847,config()),
                new Site(7684940672782475246L,0x7cc75ad4cc94060eL,891),
                new Site(876054583589636700L,0x246d608b7febe1a3L,11),
                new Site(7892253784516600926L,0x534e0c140ad5ea21L,0));
        verify(new PlanetModel(850,config()),new Site(186887844013918407L,0x5b37780324065ac4L,134));
    }

    @Test void preShelfChambersMatchTheOriginalMixedCensus() {
        verify(new PlanetModel(847,config(),s->{},RiverFormOptions.PRODUCTION,false),
                new Site(7684940672782475246L,0x7cc75ad4cc94060eL,891),
                new Site(8936099596693596052L,0xee59d1493264f1e7L,1262),
                new Site(-330056252644095495L,0x433fb83d49b08c58L,1290));
    }

    private static PlanetConfig config() {
        return new PlanetConfig(4096,128,16,.52,1.15,.45,63,PlanetConfig.Topology.BOUNDED,true,2.5,.75);
    }

    private record Site(long id,long hash,int water) {}

    private static void verify(PlanetModel model,Site... sites) {
        model.prepareSampler();
        var caves=FlankMarginCaves.of(model);
        assertEquals(sites.length,caves.bodies().size());
        for(int i=0;i<sites.length;i++) {
            var body=caves.bodies().get(i);
            var site=sites[i];
            assertEquals(site.id(),body.id());
            assertEquals(site.water()==0?FlankMarginCaves.State.DRY:FlankMarginCaves.State.MIXED,body.state());
            assertTrue(body.chunks().size()>1);
            long hash=1;
            int water=0,air=0;
            boolean entrance=false,roofed=false;
            // Include the shell in the scan to detect stray openings.
            for(int z=body.minZ()-1;z<=body.maxZ()+1;z++)
                for(int x=body.minX()-1;x<=body.maxX()+1;x++)
                    for(int y=body.minY()-1;y<=body.maxY()+1;y++) {
                        byte code=caves.code(x,y,z);
                        boolean route=caves.accessRoute(x,y,z);
                        hash=31*hash+code+(route?4:0);
                        if(code==FlankMarginCaves.WATER) water++;
                        if(code==FlankMarginCaves.AIR) air++;
                        if(!route) continue;
                        assertNotEquals(FlankMarginCaves.KEEP,code);
                        if(caves.accessRoute(x,y+1,z)) {
                            int ground=model.column(x,z).top(model.config.seaLevel());
                            entrance|=y>ground;
                            roofed|=y+1<=ground-FlankMarginCaves.ROOF;
                        }
                    }
            assertEquals(site.hash(),hash,"chamber "+body.id());
            assertEquals(site.water(),water);
            assertTrue(air>0);
            assertTrue(entrance&&roofed,"two-high access from outside to under the roof: "+body.id());
        }
    }
}
