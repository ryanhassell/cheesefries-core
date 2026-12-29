package org.realisticworldgen.planet;

import java.io.IOException;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class ShelfFrontTests {
    @Test void onlyBoundedSmallAndMediumGridsCanUseTheNewFront() {
        for(var size:PlanetConfig.Size.values()) {
            var c=size.config();
            assertEquals(size==PlanetConfig.Size.SMALL||size==PlanetConfig.Size.MEDIUM,
                    IceShelves.supportsBoundedFront(c));
        }
        for(var topology:PlanetConfig.Topology.values()) {
            var c=new PlanetConfig(65536,512,48,.70,1,.45,63,topology,true);
            assertEquals(topology==PlanetConfig.Topology.BOUNDED,IceShelves.supportsBoundedFront(c));
        }
        assertFalse(IceShelves.supportsBoundedFront(new PlanetConfig(65536,256,48,.70,1,.45,63,
                PlanetConfig.Topology.BOUNDED,true)));
    }

    @Test void onlyExplicitNewGeneratorsBoundSaturatedCoastNodes(@TempDir Path dir) throws IOException {
        var config=PlanetConfig.Size.SMALL.config();
        var original=new PlanetModel(99,config,s->{},true);
        var snapshot=dir.resolve("shelf.model");
        PlanetSnapshot.write(snapshot,original);
        var oldIce=IceShelves.of(original);
        var old=oldIce.layout(oldIce.shelves().get(4));
        assertTrue(old.valid);
        assertEquals(4000,old.frontRaw(6900,5532));
        assertEquals(75,oldIce.at(5417,5854).top());
        IceShelves.configureFront(original,false);
        assertThrows(IllegalStateException.class,()->IceShelves.configureFront(original,true));

        // Same coarse fields. The generator alone chooses the front, even after a reload.
        var restored=PlanetSnapshot.read(snapshot,99,config,true);
        assertEquals(original.fingerprint(),restored.fingerprint());
        IceShelves.configureFront(restored,true);
        var ice=IceShelves.of(restored);
        var bounded=ice.layout(ice.shelves().get(4));
        assertEquals(old.summary,bounded.summary);
        assertEquals(old.lakes,bounded.lakes);
        assertEquals(old.bergs,bounded.bergs);
        // Keep the near-shore seed intact. An open face loses its grid-aligned lip.
        assertEquals(4000,bounded.frontRaw(6900,5532));
        assertEquals(4000,old.frontRaw(6864,5544));
        assertEquals(bounded.step*.5,bounded.frontRaw(6864,5544));
        for(int at=0;at<old.front.length;at++) {
            if(old.front[at]==bounded.front[at]) continue;
            assertEquals(4000,old.front[at]);
            assertEquals(0,old.cost[at]);
            boolean open=false;
            for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                int next=at+dx+dz*old.w;
                if(old.kind[next]!=2||old.front[next]>=0) continue;
                assertTrue(old.ground[next]<=config.seaLevel()-1);
                if(dx==0||dz==0) open=true;
            }
            assertTrue(open);
        }
        assertNull(ice.at(5417,5854));
        assertEquals(74,ice.at(1320,6792).top());
        assertEquals(original.column(5417,5854),restored.column(5417,5854));
        assertThrows(IllegalStateException.class,()->IceShelves.configureFront(restored,false));
        assertEquals(75,oldIce.at(5417,5854).top());

        // A connected zero-depth shoal must still carry the shelf.
        assertEquals(63,restored.column(5088,6720).height());
        assertEquals(IceShelves.Part.SHELF,ice.at(5088,6720).part());
        checkTidalPost(oldIce,old,false);
        checkTidalPost(ice,bounded,true);
        // Separate queries and layouts so no memoized answer survives a fixture change.
        checkTidalPair(new IceShelves(restored),true,true);
        checkTidalPair(oldIce,false,true);
        checkTidalPair(ice,false,false);
    }

    @Test void aClosedTidalWellFillsWithoutBlockingTheInlet() {
        var m=new PlanetModel(5,PlanetConfig.Size.SMALL.config(),s->{},true,true,true,true);
        IceShelves.configureFront(m,true);
        SodaLakes.configureInletBeds(m,true);
        Deposits.configureRareBeds(m,true);
        var ice=IceShelves.of(m);
        // The first walk and the one-cell seam close the rim but leave a 2 by 3
        // shaft with only one or two walls visible from each of its columns.
        for(int z=-6058;z<=-6056;z++) for(int x=3974;x<=3975;x++) {
            assertEquals(63,m.column(x,z).top(63));
            var a=ice.at(x,z);
            assertNotNull(a);
            assertEquals(IceShelves.Part.SHELF,a.part());
            assertTrue(ice.claims(x,74,z));
            for(int y=64;y<=74;y++) {
                var material=ice.layout(a.shelf()).code(a,x,y,z,63);
                assertTrue(material==IceShelves.Material.BLUE_ICE||material==IceShelves.Material.PACKED_ICE
                        ||material==IceShelves.Material.FIRN);
            }
        }
        assertNull(ice.at(-4933,-6492)); // same grade with a passage to deeper water
        assertNull(ice.at(3970,-6058)); // the next gap reaches dry land
        assertNull(ice.at(-3739,-6250)); // dry land inside a different rim
    }

    private static void checkTidalPair(IceShelves ice,boolean connected,boolean keep) {
        // Medium 1 (-20479,-28060) and its east neighbour, on Small 99's natural
        // two-cell hollow. Only the local front and landward apron are staged.
        int x=5073,z=6804,sea=63;
        var layout=ice.layout(ice.shelves().get(4));
        int i=(x-layout.ox)/layout.step,j=(z-layout.oz)/layout.step;
        for(int v=j-1;v<=j+1;v++) for(int u=i;u<=i+1;u++) {
            // Keep the hinge away from the six dry neighbours. In the positive
            // control the front crosses the pair, so a real tip supports both.
            layout.hinge[v*layout.w+u]=Float.NaN;
            layout.front[v*layout.w+u]=connected?20*(layout.ox+u*layout.step-x-1):-8;
        }
        for(int bx=x;bx<=x+1;bx++) {
            var bed=ice.model().column(bx,z);
            assertEquals(sea,bed.height());
            assertEquals(sea,bed.water());
            for(int[] d:new int[][]{{-1,0},{1,0},{0,-1},{0,1}}) {
                int nx=bx+d[0],nz=z+d[1];
                if(nz==z&&(nx==x||nx==x+1)) continue;
                var rim=ice.model().column(nx,nz);
                assertTrue(rim.height()>sea&&rim.top(sea)==sea);
                assertNull(ice.at(nx,nz));
            }
            assertEquals(connected&&bx==x+1,layout.shelfSea(bx,z));
            var raw=layout.at(bx,z);
            assertEquals(IceShelves.Part.SHELF,raw.part());
            assertTrue(raw.top()>sea&&!raw.crack()&&raw.lake()==null);
            if(!layout.shelfSea(bx,z)) assertEquals(.5,raw.front());
            if(keep) assertEquals(raw,ice.at(bx,z));
            else assertNull(ice.at(bx,z),"two dry-rim posts cannot support each other");
            assertEquals(keep,ice.claims(bx,raw.top(),z));
        }
    }

    private static void checkTidalPost(IceShelves ice,IceShelves.Layout layout,boolean bounded) {
        // Reproduce Medium 1 (-20481,-28050) on Small 99's own tidal flat.
        // West and north are just above sea, east and south exactly at sea.
        // Only move the front and hinge in this unused cell of the disposable layout.
        int x=1637,z=5642,sea=63;
        var m=ice.model();
        assertEquals(sea,m.column(x,z).height());
        assertEquals(sea,m.column(x,z).water());
        assertTrue(m.column(x-1,z).height()>sea&&m.column(x,z-1).height()>sea);
        assertEquals(sea,m.column(x+1,z).height());
        assertEquals(sea,m.column(x,z+1).height());
        int i=(x-layout.ox)/layout.step,j=(z-layout.oz)/layout.step;
        for(int v=j;v<=j+1;v++) for(int u=i;u<=i+1;u++) {
            int dx=layout.ox+u*layout.step-x,dz=layout.oz+v*layout.step-z;
            layout.front[v*layout.w+u]=32*(1.5f-dx-dz);
            layout.hinge[v*layout.w+u]=Float.NaN;
        }
        var post=layout.at(x,z);
        assertEquals(IceShelves.Part.SHELF,post.part());
        assertTrue(post.top()>sea);
        for(int[] d:new int[][]{{-1,0},{1,0},{0,-1},{0,1}}) {
            assertEquals(sea,m.column(x+d[0],z+d[1]).top(sea));
            assertNull(ice.at(x+d[0],z+d[1]));
        }
        if(bounded) assertNull(ice.at(x,z));
        else assertEquals(post,ice.at(x,z));
        assertEquals(!bounded,ice.claims(x,sea+1,z));
    }
}
