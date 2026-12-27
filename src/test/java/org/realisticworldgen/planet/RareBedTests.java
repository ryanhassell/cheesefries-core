package org.realisticworldgen.planet;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.Deposits.Ore;
import org.realisticworldgen.planet.Deposits.Type;

import static org.junit.jupiter.api.Assertions.*;

class RareBedTests {
    private static PlanetModel tiny(int seed) {
        return new PlanetModel(seed,new PlanetConfig(4096,32,8,.55,1,.45,63,PlanetConfig.Topology.WRAPPED,true));
    }

    @Test void olderWorldKeepsItsLayoutAndOnlyOneVerifiedOpalSeamIsAddedOnOptIn() {
        var legacy=Deposits.of(tiny(7));
        assertThrows(IllegalStateException.class,()->Deposits.configureRareBeds(legacy.model(),true));
        var model=tiny(7);
        Deposits.configureRareBeds(model,true);
        var fresh=Deposits.of(model);
        var replay=new Deposits(model);
        int added=0;
        for(int tx=-4;tx<4;tx++) for(int tz=-4;tz<4;tz++) {
            var old=Arrays.stream(legacy.tile(tx,tz)).map(RareBedTests::identity).toList();
            var now=Arrays.stream(fresh.tile(tx,tz)).map(RareBedTests::identity).toList();
            assertTrue(now.containsAll(old));
            assertEquals(now,Arrays.stream(replay.tile(tx,tz)).map(RareBedTests::identity).toList());
            for(var d:fresh.tile(tx,tz)) if(!old.contains(identity(d))) {
                assertEquals(Type.SANDSTONE_OPAL,d.type);
                assertTrue(model.moisture(model.grid.cellAt(d.x,d.z))<.35);
                verify(fresh,d);
                added++;
            }
        }
        assertEquals(1,added);
        assertNull(fresh.guaranteed(Ore.OPAL));
        assertEquals(legacy.guaranteed().stream().map(RareBedTests::identity).toList(),
                fresh.guaranteed().stream().map(RareBedTests::identity).toList());
    }

    private static List<?> identity(Deposit d) {
        return List.of(d.type,d.seed,d.x,d.y,d.z,d.a,d.b,d.c,d.phi,d.p0,d.p1,d.p2,d.p3);
    }

    @Test void ultramaficCountryAndNoHostControl() {
        for(int seed:new int[]{1,6}) {
            var m=tiny(seed);
            Deposits.configureRareBeds(m,true);
            var sites=Deposits.of(m);
            for(var ore:List.of(Ore.JADE,Ore.PLATINUM)) {
                var found=sites.centred(-2048,-2048,2047,2047).stream().filter(d->d.ore()==ore).toList();
                if(seed==1) {
                    assertEquals(0,sites.hostCells(ore).length);
                    assertTrue(found.isEmpty());
                } else {
                    assertEquals(1,found.size());
                    verify(sites,found.getFirst());
                }
            }
        }
    }

    private static void verify(Deposits sites,Deposit d) {
        var m=sites.model();
        int x=(int)Math.floor(d.x),y=(int)Math.floor(d.y),z=(int)Math.floor(d.z),cell=m.grid.cellAt(x,z);
        assertFalse(d.anchor||d.promoted);
        assertTrue(sites.hostCellSet(d.ore()).get(cell));
        assertTrue(sites.inCell(d.ore(),cell).contains(d));
        assertTrue(d.type.hosts.contains(m.geology.at(x+.5,z+.5)));
        if(!d.type.rowUnits.isEmpty()) assertTrue(d.type.rowUnits.contains(m.lithology.unit(x,z,y)));
        var s=m.column(x,z);
        int depth=s.top(m.config.seaLevel())-y;
        assertTrue(!Double.isFinite(s.water())&&depth>Math.ceil(s.sand())&&depth<=36);
        assertEquals(Deposits.Part.ORE,d.part(x,y,z));
        for(int bx:new int[]{x,x+m.config.side()})
            assertTrue(sites.near(bx,z,bx,z).stream().anyMatch(other->
                    other.type==d.type&&other.seed==d.seed&&other.part(bx,y,z)==Deposits.Part.ORE));
    }
}
