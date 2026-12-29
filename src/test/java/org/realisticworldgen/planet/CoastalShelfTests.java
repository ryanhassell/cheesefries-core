package org.realisticworldgen.planet;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CoastalShelfTests {
    private static final int SEA=63;
    // A 48-cell patch at the LARGE preset's exact cell width. Inland to the west,
    // open sea to the east. Only these input fields are prescribed.
    private static class Coast {
        final PlanetConfig config=new PlanetConfig(16384,48,8,.7,1,.45,SEA,PlanetConfig.Topology.BOUNDED,true);
        final PlanetGrid grid=new PlanetGrid(config);
        final float[] h=new float[grid.count];
        final OceanFloor floor;
        final ShoreForms forms;
        final SedimentTransport transport;
        final Coasts coasts;
        Coast(long seed,double slope) {
            this(seed,slope,true);
        }
        Coast(long seed,double slope,boolean exposed) {
            this(seed,slope,exposed,23.3);
        }
        Coast(long seed,double slope,boolean exposed,double line) {
            this(seed,slope,exposed,line,false);
        }
        Coast(long seed,double slope,boolean exposed,double line,boolean coldVolcanic) {
            int n=grid.count;
            float[] crust=new float[n],age=new float[n],zero=new float[n],temperature=new float[n];
            byte[] boundary=new byte[n];
            Arrays.fill(crust,coldVolcanic?.2f:.8f);
            Arrays.fill(age,.3f);
            Arrays.fill(temperature,coldVolcanic?-.2f:.2f);
            Arrays.fill(boundary,(byte)PlateSystem.Boundary.PASSIVE.ordinal());
            for(int i=0;i<n;i++)h[i]=(float)Math.clamp(SEA+(line-grid.x(i))*slope,-100,145);
            var plates=new PlateSystem(seed,config);
            var currents=new OceanCirculation(seed,grid,h);
            var drainage=new Drainage(grid,h,zero,SEA);
            var lakes=new LakeGraph(grid,h,drainage,SEA);
            var strength=new RockStrength(seed,grid,crust,age,zero,boundary);
            var geology=new Geology(seed,grid,h,crust,age,zero,boundary,zero,temperature,drainage,strength);
            var rivers=new RiverNetwork(seed,grid,drainage,lakes,geology,temperature,zero,zero,age,boundary,
                    (f,u,v)->grid.interpolateCubic(h,f,u,v));
            floor=new OceanFloor(seed,grid,plates,h,crust,age,boundary,temperature,currents,drainage,rivers,zero);
            var deltas=new Deltas(seed,grid,drainage,rivers,lakes,h,this::surface);
            var landmarks=new Landmarks(seed,grid,drainage,lakes,geology,rivers,floor,h,zero,zero,crust,age,zero,null);
            float[] exposure=exposed?Coasts.exposure(grid,h):zero;
            forms=new ShoreForms(seed,grid,plates,h,exposure,temperature,currents,geology,drainage,
                    rivers,deltas,floor,landmarks);
            transport=new SedimentTransport(grid,drainage,geology,h,zero,temperature,currents,floor,exposure,forms,deltas);
            coasts=new Coasts(seed,grid,h,exposure,temperature,zero,geology,drainage,rivers,deltas,transport,forms,floor);
        }
        double surface(int face,double u,double v) {
            double macro=grid.interpolateCubic(h,face,u,v);
            return macro+floor.relief(face,u,v,macro);
        }
        double bed(double x,double z) {
            return surface(0,2*(x+.5)/grid.n-1,2*(z+.5)/grid.n-1);
        }
    }

    @Test void aStraightShorePropagatesAcrossTheShelfAtLargeCellWidth() {
        var c=new Coast(847,32);
        var g=c.grid;
        assertEquals(PlanetConfig.Size.LARGE.config().cellWidth(),c.config.cellWidth());
        // The waterline is 0.3 cells past x=23. Bisection resolves it within 1/1024 cell.
        for(int x=24;x<=33;x++) {
            int i=g.index(0,x,24);
            assertEquals((x-23.3)*c.config.cellWidth(),c.floor.offshoreBlocks(0,g.u(i),g.v(i)),
                    c.config.cellWidth()/1024,"shore distance at x="+x);
        }
        assertTrue(SEA-c.bed(23.3+300/c.config.cellWidth(),24)<14);
    }

    @Test void barriersUseTheShallowShelfUnderTheCrestAndLeaveAChannelBehind() {
        var c=new Coast(847,32);
        var g=c.grid;
        // The first 200 m of sea would be 18.75 m deep on the unshaped slope.
        double x=23.3+200/c.config.cellWidth();
        assertTrue(SEA-g.interpolateCubic(c.h,0,2*(x+.5)/g.n-1,g.v(g.index(0,23,24)))>14);
        assertTrue(SEA-c.bed(x,24)<14);
        var barriers=c.forms.forms().stream().filter(f->f.kind()==ShoreForms.Kind.BARRIER_ISLAND).toList();
        assertFalse(barriers.isEmpty(),c.forms.siting::toString);
        for(var f:barriers) {
            double gx=(f.ax()+f.bx())*.5,gz=(f.az()+f.bz())*.5;
            double bed=c.bed(gx,gz);
            assertTrue(SEA-bed>=.8&&SEA-bed<=14);
            assertTrue(c.forms.surface(0,gx,gz,bed,SEA)>SEA);
            double behind=f.reach()*.5/c.config.cellWidth();
            double bx=gx-f.nx()*behind,bz=gz-f.nz()*behind;
            assertTrue(c.forms.surface(0,bx,bz,c.bed(bx,bz),SEA)<SEA);
            assertTrue(Math.hypot(f.ax()-f.bx(),f.az()-f.bz())*c.config.cellWidth()>=1500);
        }
    }

    @Test void theShelfAloneCannotBuildBarsWithoutWaves() {
        var c=new Coast(847,32,false);
        assertTrue(c.forms.forms().stream().noneMatch(f->f.kind()==ShoreForms.Kind.BARRIER_ISLAND
                ||f.kind()==ShoreForms.Kind.SPIT));
        for(int i=0;i<c.grid.count;i++) assertNotEquals(Coasts.Kind.BARRIER,c.coasts.kind(i));
    }

    @Test void dryBarrierBetweenCellCentersStillFrontsTheShore() {
        var c=new Coast(847,32,true,23.8);
        var f=c.forms.forms().stream().filter(s->s.kind()==ShoreForms.Kind.BARRIER_ISLAND)
                .findFirst().orElseThrow();
        double x=(f.ax()+f.bx())*.5,z=(f.az()+f.bz())*.5;
        assertTrue(c.forms.surface(0,x,z,c.bed(x,z),SEA)>SEA);
        int row=(int)Math.round(z);
        for(int col=23;col<=27;col++)
            assertNotEquals(ShoreForms.Cover.BAR,c.forms.cover(c.grid.index(0,col,row)));
        assertEquals(Coasts.Kind.BARRIER,c.coasts.kind(c.grid.index(0,23,row)));
    }

    @Test void aSpitCanFollowTheShelfPastTheRawSlopesDepthLimit() {
        var c=new Coast(847,32);
        var spit=c.forms.forms().stream().filter(f->f.kind()==ShoreForms.Kind.SPIT).findFirst().orElseThrow();
        double x=spit.bx(),z=spit.bz();
        double raw=c.grid.interpolateCubic(c.h,0,2*(x+.5)/c.grid.n-1,2*(z+.5)/c.grid.n-1);
        assertTrue(SEA-raw>14);
        assertTrue(SEA-c.bed(x,z)<=14);
    }

    @Test void aDeepContinentalSlopeDoesNotSortAsSurfOnAShallowInputPlane() {
        var c=new Coast(847,1);
        int deep=0,mud=0,surfSand=0;
        for(int i=0;i<c.grid.count;i++) {
            if(c.floor.zone(i)!=OceanFloor.Province.SLOPE||SEA-c.h[i]>=6) continue;
            if(SEA-c.bed(c.grid.x(i),c.grid.z(i))<=20) continue;
            deep++;
            var kind=c.transport.sediment(i);
            if(kind==Sediment.SILT||kind==Sediment.CLAY) mud++;
            if(kind==Sediment.SAND) surfSand++;
        }
        assertTrue(deep>0);
        assertEquals(0,surfSand);
        assertTrue(mud>=.60*deep);
        assertEquals(c.transport.production,c.transport.totalDeposition,1e-7);
    }

    @Test void outerSkerriesCannotGrowSeaStacksBeyondTheShallowPlatform() {
        // Medium 847 at -9195,-10735 has a bed near Y6 under a cluster anchored
        // in shallow water. Replay both depths on the same natural knob profiles.
        var c=new Coast(847,8,true,23.3,true);
        var f=c.forms.forms().stream().filter(s->s.kind()==ShoreForms.Kind.SKERRIES).findFirst().orElseThrow();
        double cell=c.config.cellWidth();
        int dry=0,open=0;
        for(int dx=0;dx<=f.reach();dx+=10) for(int dz=-200;dz<=200;dz+=10) {
            double x=f.ax()+dx/cell,z=f.az()+dz/cell;
            double shallow=c.forms.surface(0,x,z,SEA-14,SEA);
            double deep=c.forms.surface(0,x,z,6,SEA);
            if(shallow>SEA) dry++;
            if(shallow==SEA-14) {
                assertEquals(6,deep);
                open++;
            }
            assertTrue(deep>=6&&deep<=6+14+3.2,"offshore skerry tower at "+x+","+z);
            if(shallow>SEA) assertEquals(shallow-(SEA-14),deep-6,1e-10);
            assertEquals(SEA+4,c.forms.surface(0,x,z,SEA+4,SEA));
        }
        assertTrue(dry>0&&open>0);
    }

    @Test void deepSeafloorCannotBeRaisedToAnExposedMudPlain() {
        // A steep macro profile entering a broad shelf, as on seed -8017371772679740918 near
        // 17584,10480. The last relief terms can erase the shallow profile before shore forms run.
        var c=new Coast(847,111);
        var g=c.grid;
        int checked=0;
        for(int row=4;row<44;row+=2) {
            double v=g.v(g.index(0,23,row));
            for(int d=0;d<=420;d+=4) {
                double x=23.3+d/c.config.cellWidth(),u=2*(x+.5)/g.n-1;
                double raw=g.interpolateCubic(c.h,0,u,v);
                if(raw>SEA-8) continue;
                double bed=c.surface(0,u,v);
                assertTrue(Math.round(bed)<SEA,"dry seafloor at "+x+","+row);
                if(raw<SEA-45) assertTrue(SEA-bed>=3,"level shelf at "+x+","+row);
                checked++;
            }
            for(int h=SEA;h<=SEA+3;h++) assertEquals(0,c.floor.relief(0,0,v,h));
        }
        assertTrue(checked>1500);
    }
}
