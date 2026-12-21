package org.realisticworldgen.planet;

import java.util.Arrays;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.RiverNetwork.STEPS;

class RiverProjectionOrderTests {
    private static RiverNetwork network(long seed,PlanetGrid grid,int x,int z){
        int n=grid.count;
        float[] h=new float[n],crust=new float[n],age=new float[n],zero=new float[n],temp=new float[n];
        byte[] boundary=new byte[n];
        Arrays.fill(crust,.8f); Arrays.fill(age,.3f); Arrays.fill(temp,.2f); Arrays.fill(boundary,(byte)PlateSystem.Boundary.PASSIVE.ordinal());
        Arrays.fill(h,62);
        for(int j=0;j<6;j++)for(int i=0;i<6;i++)h[grid.index(0,x+i,z+j)]=84-j*1.25f-i*.15f;
        var drainage=new Drainage(grid,h,zero,63);
        for(int j=0;j<6;j++)for(int i=0;i<6;i++) {
            int cell=grid.index(0,x+i,z+j);
            if(i%2==0||j==5)drainage.accumulation[cell]=6+(i+j)*1.1f;
        }
        var lakes=new LakeGraph(grid,h,drainage,63);
        var strength=new RockStrength(seed,grid,crust,age,zero,boundary);
        var geology=new Geology(seed,grid,h,crust,age,zero,boundary,zero,temp,drainage,strength);
        var rivers=new RiverNetwork(seed,grid,drainage,lakes,geology,temp,zero,zero,age,boundary,
                (face,u,v)->grid.interpolateCubic(h,face,u,v),true,true);
        var floors=ValleyFloors.build(new ValleyFloors.Inputs(grid,drainage,rivers,lakes,(face,u,v)->grid.interpolateCubic(h,face,u,v),crust,zero,zero,h,zero,zero),org.realisticworldgen.planet.riverform.ValleyFloorOptions.DEFAULT);
        rivers.enableSmallMeanders(new SmallMeanders.Bank(){
            public double hardness(double x,double z){return .3;}
            public double deposit(double x,double z){return .4;}
            public double moisture(double x,double z){return .65;}
            public double temperature(double x,double z){return .5;}
        },(cell,t,side)-> {
            int slot=floors.slotOf(cell);if(slot<0)return 0;
            double at=Noise.clamp(t,0,1)*(ValleyFloors.STATIONS-1);int low=Math.min(ValleyFloors.STATIONS-2,(int)at);
            return Noise.lerp(floors.f(slot,low,side),floors.f(slot,low+1,side),at-low);
        });
        return rivers;
    }

    /** Original low-to-high order with no distance rejection. Recompute the packed side
     * and station together so a different choice of segment at a vertex is observable. */
    private static long exhaustive(RiverNetwork r,int slot,SmallMeanders.Entry e,double x,double z) {
        x=RiverNetwork.unwrap(r.smGrid(),x,r.smX(slot,0));
        z=RiverNetwork.unwrap(r.smGrid(),z,r.smZ(slot,0));
        double nearest=Double.POSITIVE_INFINITY,position=0,footX=0,footZ=0,along=0;
        int segment=0;
        for(int j=0;j<STEPS;j++) {
            double ax=r.smX(slot,j),az=r.smZ(slot,j),vx=r.smX(slot,j+1)-ax,vz=r.smZ(slot,j+1)-az;
            double t=Noise.clamp(((x-ax)*vx+(z-az)*vz)/(vx*vx+vz*vz),0,1);
            double fx=ax+vx*t,fz=az+vz*t,lateral=e.lateral((j+t)/STEPS);
            if(lateral!=0) {
                double[] n=r.smNormal(slot,j,t);
                fx+=n[0]*lateral;fz+=n[1]*lateral;
            }
            double dx=x-fx,dz=z-fz,d=dx*dx+dz*dz;
            if(d<nearest) {nearest=d;position=(j+t)/STEPS;footX=fx;footZ=fz;segment=j;along=t;}
        }
        double nx=0,nz=0;
        for(int j=Math.max(0,segment-1);j<=Math.min(STEPS-1,segment+1);j++) {
            double vx=r.smX(slot,j+1)-r.smX(slot,j),vz=r.smZ(slot,j+1)-r.smZ(slot,j);
            double len=Math.max(1e-12,Math.hypot((float)vx,(float)vz));
            double weight=j==segment?1:j<segment?1-along:along;
            nx-=vz/len*weight;nz+=vx/len*weight;
        }
        double sign=(x-footX)*nx+(z-footZ)*nz<0?-1:1;
        return ((long)Float.floatToIntBits((float)(sign*nearest))<<32)|(Float.floatToIntBits((float)position)&0xffffffffL);
    }

    @Test void packedResultMatchesExhaustiveScanOnBothBanksAndAcrossSeam() {
        for(var top:new PlanetConfig.Topology[]{PlanetConfig.Topology.BOUNDED,PlanetConfig.Topology.WRAPPED}) {
            var grid=new PlanetGrid(new PlanetConfig(4096,32,8,.7,1,.45,63,top,true));
            int start=top==PlanetConfig.Topology.BOUNDED?12:0;
            var r=network(847,grid,start,start);
            var random=new SplittableRandom(847);
            int tested=0;
            for(int slot=0;slot<r.smSlots();slot++) {
                int cell=r.smCell(slot);
                var e=r.smallMeanders().entry(slot);
                if(e==SmallMeanders.NONE||r.migrated(cell)) continue;
                for(int j=0;j<=STEPS;j++) {
                    double x=r.smX(slot,j),z=r.smZ(slot,j);
                    for(int k=0;k<24;k++) {
                        double gx=k==0?x:k==1?Math.nextUp(x):k==2?Math.nextDown(x):x+random.nextDouble(-3,3);
                        double gz=k<3?z:z+random.nextDouble(-3,3);
                        if(top==PlanetConfig.Topology.WRAPPED&&k%2==1) {gx+=grid.n;gz-=grid.n;}
                        assertEquals(exhaustive(r,slot,e,gx,gz),r.project(cell,gx,gz));
                        tested++;
                    }
                }
            }
            assertTrue(tested>0,top.name());
        }
    }
}
