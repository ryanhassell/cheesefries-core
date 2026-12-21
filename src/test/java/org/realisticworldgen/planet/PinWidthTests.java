package org.realisticworldgen.planet;

import java.util.Arrays;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PinWidthTests {
    private static RiverNetwork network(PlanetGrid grid,long seed) {
        int n=grid.count;
        float[] h=new float[n],crust=new float[n],age=new float[n],zero=new float[n],temp=new float[n];
        byte[] boundary=new byte[n];
        Arrays.fill(crust,.8f);
        Arrays.fill(age,.3f);
        Arrays.fill(temp,.2f);
        Arrays.fill(boundary,(byte)PlateSystem.Boundary.PASSIVE.ordinal());
        Arrays.fill(h,62);
        for(int j=0;j<6;j++)for(int i=0;i<6;i++)h[grid.index(0,i,j)]=105-j*4-i*2;
        var drainage=new Drainage(grid,h,zero,63);
        for(int j=0;j<6;j++)for(int i=0;i<6;i++)
            if(i%2==0||j==5)drainage.accumulation[grid.index(0,i,j)]=35+(i+j)*13;
        var lakes=new LakeGraph(grid,h,drainage,63);
        var strength=new RockStrength(seed,grid,crust,age,zero,boundary);
        var geology=new Geology(seed,grid,h,crust,age,zero,boundary,zero,temp,drainage,strength);
        return new RiverNetwork(seed,grid,drainage,lakes,geology,temp,zero,zero,age,boundary,
                (face,u,v)->grid.interpolateCubic(h,face,u,v),true,true);
    }

    private static double direct(RiverNetwork rivers,int from,double t) {
        double main=rivers.channelWidth(from,t,0),width=rivers.effectiveWidth(from,main);
        return rivers.migrated(from)?Math.max(width,main):width;
    }

    @Test void tipsAndInteriorKeepTheExactHydraulicLaw() {
        for(var topology:PlanetConfig.Topology.values()) {
            var grid=new PlanetGrid(new PlanetConfig(4096,32,8,.7,1,.45,63,topology,true));
            var rivers=network(grid,847);
            int reaches=0;
            for(int from=0;from<grid.count;from++)if(rivers.contains(from)) {
                reaches++;
                var widths=new FineErosion.PinWidths(rivers,from);
                for(double t:new double[]{0,Math.nextUp(0.),1e-8,.035,.39,.99999999,Math.nextDown(1.),1}) {
                    double expected=Math.max(direct(rivers,from,t),.72*FineErosion.CELL);
                    assertEquals(Double.doubleToRawLongBits(expected),Double.doubleToRawLongBits(widths.channel(t)));
                }
                for(int s=0;s<=16;s++) {
                    double w=direct(rivers,from,s/16.);
                    double belt=Math.max(w,.72*FineErosion.CELL)
                            +Noise.clamp(rivers.floodiness(from),0,1)*Math.min(8*w,120);
                    assertEquals(Double.doubleToRawLongBits(belt),Double.doubleToRawLongBits(widths.belts[s]));
                }
            }
            assertTrue(reaches>0,topology.name());
        }
    }
}
