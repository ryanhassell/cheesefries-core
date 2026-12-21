package org.realisticworldgen.planet;

import java.io.IOException;
import java.util.HashSet;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import org.realisticworldgen.planet.Deposits.Ore;
import org.realisticworldgen.planet.Deposits.Part;
import org.realisticworldgen.planet.Deposits.Type;
import org.realisticworldgen.planet.Geology.Province;
import org.realisticworldgen.planet.PlanetConfig.Topology;
import static org.realisticworldgen.planet.PlacerTransportTests.*;

/** Real ore shapes with controlled siting and a replaceable ground predicate. */
class PlacerSourcesTests {
    final PlanetGrid grid=grid(Topology.BOUNDED,32);
    final int cell=grid.cellAt(-64,-64);
    final PlacerSources.Ground valid=(d,x,y,z)->true;
    final PlacerSources.Contact none=(tx,tz)->null;

    static Deposit body(Type type) {
        return switch(type) {
            case GOLD_LODE,EPITHERMAL_GOLD,GREISEN_TIN ->
                new Deposit(type,73,-64,-64,110,32,55,1.7,.34,2,15,.21,.16,false,false);
            case KIMBERLITE_PIPE -> pipe(.008,26);
            case MARBLE_RUBY,BASALT_SAPPHIRE,SCHIST_GARNET ->
                new Deposit(type,41,-64,-64,90,9,6,4,1.22,.27,0,0,0,false,false);
            case REEF_PLATINUM ->
                new Deposit(type,38,-64,-64,80,80,52,3,.74,.04,-.03,1,3,false,false);
            default -> throw new AssertionError(type);
        };
    }
    static Deposit pipe(double grade,double cap) {
        return new Deposit(Type.KIMBERLITE_PIPE,19,-64,-64,108,17,148,grade,.5,.05,-.08,cap,0,false,false);
    }

    PlacerSources sources(Deposit body,PlacerSources.Ground ground) {
        return new PlacerSources(grid,new Deposit[Ore.values().length],c->body.type.hosts.iterator().next(),
            (type,tx,tz,i,j,want)->type==body.type&&want==cell?body:null,ground,none);
    }

    @Test void removingEachBodyOrDenyingItsRockRemovesItsEntireTrail() throws IOException {
        var drain=blank(grid);
        drain.downstream[cell]=cell+1;
        drain.downstream[cell+1]=cell+2;
        for(Type type:new Type[]{Type.GOLD_LODE,Type.EPITHERMAL_GOLD,Type.GREISEN_TIN,
                Type.REEF_PLATINUM,Type.KIMBERLITE_PIPE,Type.MARBLE_RUBY,Type.BASALT_SAPPHIRE}) {
            var body=body(type);
            var good=new PlacerTransport(grid,drain,c->true,sources(body,(d,x,y,z)->{
                assertEquals(cell,grid.cellAt(x,z));
                assertTrue(y>=Deposits.FLOOR);
                assertNotEquals(Part.NONE,d.part(x,y,z));
                return true;
            }));
            var rejected=new PlacerTransport(grid,drain,c->true,sources(body,(d,x,y,z)->false));
            var empty=new PlacerTransport(grid,drain,c->true,new PlacerSources(grid,
                new Deposit[Ore.values().length],c->type.hosts.iterator().next(),(t,tx,tz,i,j,want)->null,valid,none));
            for(var ore:new Ore[]{type.ore,type==Type.EPITHERMAL_GOLD?Ore.SILVER:
                    type==Type.KIMBERLITE_PIPE?Ore.GARNET:type.ore}) {
                assertTrue(good.strength(ore,cell)>good.strength(ore,cell+2),type.name());
                assertTrue(good.strength(ore,cell+2)>0,type.name());
                assertEquals(2,good.reach(ore,cell+2));
                assertEquals(0,good.strength(ore,cell-1));
                assertEquals(0,rejected.strength(ore,cell+2));
                assertEquals(0,empty.strength(ore,cell+2));
                assertEquals(0,empty.reach(ore,cell+2));
            }
        }
    }

    @Test void silverNeedsBothPartsOfOneEpithermalVein() {
        var epithermal=body(Type.EPITHERMAL_GOLD);
        var goldOnly=sources(epithermal,(d,x,y,z)->d.part(x,y,z)==Part.ORE);
        var silverOnly=sources(epithermal,(d,x,y,z)->d.part(x,y,z)==Part.SECOND);
        assertEquals(179,goldOnly.grade(Ore.GOLD,cell));
        assertEquals(0,goldOnly.grade(Ore.SILVER,cell));
        assertEquals(0,silverOnly.grade(Ore.SILVER,cell));
        assertEquals(179,sources(epithermal,valid).grade(Ore.SILVER,cell));
        assertEquals(0,sources(body(Type.GOLD_LODE),valid).grade(Ore.SILVER,cell));
    }

    @Test void barrenRockAndUnrelatedGarnetNeverSupplyAKimberliteSignal() throws IOException {
        var d=blank(grid);
        for(var body:new Deposit[]{pipe(0,26),pipe(.009,148),body(Type.SCHIST_GARNET)}) {
            var t=new PlacerTransport(grid,d,c->true,sources(body,valid));
            assertEquals(0,t.strength(Ore.DIAMOND,cell));
            assertEquals(0,t.strength(Ore.GARNET,cell));
        }
        var hits=new AtomicInteger();
        var t=new PlacerTransport(grid,d,c->true,sources(pipe(.008,26),(b,x,y,z)->{
            assertEquals(Part.ORE,b.part(x,y,z));
            assertTrue(b.y-y>b.p2+3);
            hits.incrementAndGet();
            return true;
        }));
        assertTrue(t.strength(Ore.GARNET,cell)>0);
        assertEquals(t.strength(Ore.DIAMOND,cell),t.strength(Ore.GARNET,cell));
        assertEquals(1,hits.get());
    }

    @Test void promotedGuaranteeIsCountedOnlyInItsOwnCellAndOnlyWithOre() {
        var a=new Deposit[Ore.values().length];
        a[Ore.GOLD.ordinal()]=new Deposit(Type.GOLD_LODE,73,-64,-64,110,32,55,1.7,.34,
            2,15,.21,.16,true,true);
        PlacerSources.Slot noSlots=(t,tx,tz,i,j,c)->fail("unexpected tile probe");
        var found=new PlacerSources(grid,a,c->Province.CARBONATE,noSlots,valid,none);
        assertEquals(255,found.grade(Ore.GOLD,cell));
        assertEquals(0,found.grade(Ore.GOLD,cell+1));
        var checks=new AtomicInteger();
        var buried=new PlacerSources(grid,a,c->Province.CARBONATE,noSlots,(d,x,y,z)->{
            checks.incrementAndGet();
            return false;
        },none);
        assertEquals(0,buried.grade(Ore.GOLD,cell));
        assertTrue(checks.get()>0&&checks.get()<=6);
    }

    @Test void carbonateContactInAnAdjacentTileCanSupplyRubyOnlyInTheLensCell() {
        var contact=new PlacerSources(grid,new Deposit[Ore.values().length],c->Province.CARBONATE,
            (t,tx,tz,i,j,want)->null,valid,(tx,tz)->tx==0&&tz==0?body(Type.MARBLE_RUBY):null);
        assertEquals(255,contact.grade(Ore.RUBY,cell));
        assertEquals(0,contact.grade(Ore.RUBY,cell+1));
    }

    @Test void canonicalSitesAcrossLayoutsAndBoundedSearchEvenOnCustomGiantCells() {
        for(var topology:Topology.values()) {
            var g=grid(topology,32);
            for(int face=0;face<g.config.faces();face++) {
                int c=g.index(face,0,0);
                double[] p=g.block(face,0,0);
                assertTrue(PlacerSources.owns(g,c,p[0],p[1]));
                assertFalse(PlacerSources.owns(g,c,1_000_000,1_000_000));
            }
        }
        for(int side:new int[]{4096,10928,32768,1048576}) {
            var g=new PlanetGrid(new PlanetConfig(side,32,8,.7,1,.45,63,Topology.BOUNDED,true));
            var slots=new HashSet<String>();
            var s=new PlacerSources(g,new Deposit[Ore.values().length],c->Province.CRATON,(t,tx,tz,i,j,c)->{
                assertEquals(Type.GOLD_LODE,t);
                assertTrue(i>=0&&i<2&&j>=0&&j<2);
                assertTrue(slots.add((tx*2+i)+"/"+(tz*2+j)));
                return null;
            },valid,none);
            assertEquals(0,s.grade(Ore.GOLD,g.index(0,15,15)));
            assertTrue(slots.size()>0&&slots.size()<=25);
            if(side==4096) assertEquals(java.util.Set.of("-1/-1"),slots);
            if(side==32768) assertEquals(16,slots.size());
        }
    }

    @Test void everySupportedVeinAndCountryRockHasALaidOrePair() {
        assertNotNull(HostOres.id(Ore.GOLD,"minecraft:calcite"));
        assertNotNull(HostOres.id(Ore.SILVER,"minecraft:calcite"));
        assertNotNull(HostOres.id(Ore.DIAMOND,"realistic_worldgen:serpentinite"));
        assertNotNull(HostOres.id(Ore.TIN,"realistic_worldgen:greisen"));
        assertNotNull(HostOres.id(Ore.RUBY,"realistic_worldgen:marble"));
        assertNotNull(HostOres.id(Ore.SAPPHIRE,"minecraft:basalt"));
        assertNotNull(HostOres.id(Ore.PLATINUM,"realistic_worldgen:peridotite"));
        assertNotNull(HostOres.id(Ore.PLATINUM,"realistic_worldgen:serpentinite"));
    }
}
