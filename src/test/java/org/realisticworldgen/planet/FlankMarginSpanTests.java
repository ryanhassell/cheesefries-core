package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FlankMarginSpanTests {
    @Test void mixedChambersRetainTheirOpeningsWaterAndAccessRoutes() {
        var model=new PlanetModel(847,new PlanetConfig(4096,128,16,.52,1.15,.45,63,
                PlanetConfig.Topology.BOUNDED,true,2.5,.75));
        model.prepareSampler();
        var caves=FlankMarginCaves.of(model);
        // r56 reference. One negative and two positive sites span multiple chunk
        // boundaries. Include the shell in the scan to detect stray openings.
        long[] ids={7684940672782475246L,8936099596693596052L,-330056252644095495L};
        long[] expected={0x7cc75ad4cc94060eL,0xee59d1493264f1e7L,0x433fb83d49b08c58L};
        assertEquals(ids.length,caves.bodies().size());
        for(int i=0;i<ids.length;i++) {
            var body=caves.bodies().get(i);
            assertEquals(ids[i],body.id());
            assertEquals(FlankMarginCaves.State.MIXED,body.state());
            long hash=1;
            for(int z=body.minZ()-1;z<=body.maxZ()+1;z++)
                for(int x=body.minX()-1;x<=body.maxX()+1;x++)
                    for(int y=body.minY()-1;y<=body.maxY()+1;y++)
                        hash=31*hash+caves.code(x,y,z)+(caves.accessRoute(x,y,z)?4:0);
            assertEquals(expected[i],hash,"chamber "+body.id());
        }
    }
}
