package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class HypogeneShieldTests {
    private record Block(int x,int y,int z) {}

    private static int check(HypogeneCaves caves,int x0,int z0) {
        int[] relevant=IntStream.range(0,caves.bodies().size()).filter(i->{
            var b=caves.bodies().get(i);
            return b.minX()<=x0+15 && b.maxX()>=x0 && b.minZ()<=z0+15 && b.maxZ()>=z0;
        }).toArray();
        assertArrayEquals(relevant,caves.ids(x0,z0,x0+15,z0+15));
        assertEquals(relevant.length>0,caves.touches(x0,z0));
        var expected=new ArrayList<Block>();
        for(int z=z0;z<z0+16;z++) for(int x=x0;x<x0+16;x++) {
            for(var volume:caves.volumes) {
                var b=volume.body;
                if(x<b.minX() || x>b.maxX() || z<b.minZ() || z>b.maxZ()) continue;
                for(int y=b.minY();y<=b.maxY();y++) if(volume.at(x,y,z)!=HypogeneCaves.Code.KEEP)
                    expected.add(new Block(x,y,z));
            }
        }
        var actual=new ArrayList<Block>();
        caves.forEachShielded(x0,z0,(x,y,z)->actual.add(new Block(x,y,z)));
        assertEquals(expected,actual);
        return actual.size();
    }

    @Test void orderedShieldMatchesVolumeScanAcrossChunkAndBinEdges() {
        var m=new PlanetModel(-8017371772679740918L,new PlanetConfig(8192,64,16,.52,1.15,.45,
                63,PlanetConfig.Topology.BOUNDED,true,2.5,.75));
        var caves=HypogeneCaves.of(m);
        int total=0;
        for(var b:caves.bodies()) {
            for(int z=Math.floorDiv(b.minZ(),16)*16;z<=b.maxZ();z+=16)
                for(int x=Math.floorDiv(b.minX(),16)*16;x<=b.maxX();x+=16)
                    total+=check(caves,x,z);
            int x=(int)Math.floor(b.x()),z=(int)Math.floor(b.z());
            check(caves,Math.floorDiv(x+32,64)*64-8,Math.floorDiv(z+32,64)*64-8);
            check(caves,b.minX()-15,b.minZ()-15);
            check(caves,b.maxX(),b.maxZ());
        }
        assertTrue(total>0);
        assertEquals(0,check(caves,-4096,-4096));
        check(caves,-8,-8);
    }
}
