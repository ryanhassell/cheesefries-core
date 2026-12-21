package org.realisticworldgen.planet;

import java.util.Arrays;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LakeFootprintTests {
    private static PlanetGrid grid(PlanetConfig.Topology topology) {
        return new PlanetGrid(new PlanetConfig(4096,32,12,.70,1,.45,63,topology,true));
    }

    private static LakeGraph fill(PlanetGrid grid,float[] height) {
        height[grid.index(0,16,16)]=60;
        return new LakeGraph(grid,height,new Drainage(grid,height,new float[grid.count],63),63);
    }

    // Original five-cell-wide neighbourhood, including repeated edge and corner cells.
    private static int reference(PlanetGrid grid,LakeGraph graph,int face,double gx,double gz,double h) {
        int x=(int)Math.round(gx),z=(int)Math.round(gz),owner=-1;
        double highest=Double.NEGATIVE_INFINITY,nearest=Double.POSITIVE_INFINITY;
        for(int dz=-2;dz<=2;dz++) for(int dx=-2;dx<=2;dx++) {
            int id=graph.lake(grid.index(face,x+dx,z+dz));
            if(id<0)continue;
            double level=graph.lakes().get(id).level(),d=Math.hypot(gx-x-dx,gz-z-dz);
            if(h<level&&(float)d<1.15&&(level>highest||level==highest&&(d<nearest||d==nearest&&id<owner))) {
                highest=level;nearest=d;owner=id;
            }
        }
        return owner;
    }

    @Test void compareOwnershipAndLevelAcrossSeams() {
        for(var topology:PlanetConfig.Topology.values()) {
            PlanetGrid grid=grid(topology);
            float[] height=new float[grid.count];
            for(int i=0;i<height.length;i++) {
                int x=grid.x(i),z=grid.z(i);
                height[i]=(x%5==0||x==31)&&(z%5==0||z==31)?75:104;
            }
            LakeGraph graph=fill(grid,height);
            double[] coords={-.5,-.49,-.15,0,.15,.5,1.15,2,4.5,5,6.15,29.5,30,30.5,31,31.49};
            for(int f=0;f<grid.config.faces();f++) {
                int wet=0,dry=0;
                for(double x:coords) for(double z:coords) for(double h:new double[]{Double.NEGATIVE_INFINITY,103.99,104}) {
                    int expected=reference(grid,graph,f,x,z,h);
                    assertEquals(expected,graph.lakeAt(grid,f,x,z,h));
                    double level=expected<0?Double.NEGATIVE_INFINITY:graph.lakes().get(expected).level();
                    assertEquals(level,graph.water(grid,f,x,z,h));
                    if(expected<0)dry++;else wet++;
                }
                assertTrue(wet>0&&dry>0);
            }
        }
    }

    @Test void touchingLakesUseLevelThenDistanceThenId() {
        PlanetGrid grid=grid(PlanetConfig.Topology.BOUNDED);
        float[] height=new float[grid.count];
        Arrays.fill(height,104);
        int a=grid.index(0,7,10),b=grid.index(0,9,10);
        height[a]=height[b]=75;
        LakeGraph graph=fill(grid,height);
        assertNotEquals(graph.lake(a),graph.lake(b));
        assertEquals(graph.lake(a),graph.lakeAt(grid,0,8,10,70));
        assertEquals(graph.lake(b),graph.lakeAt(grid,0,8.1,10,70));
        float[] grades=height.clone();
        grades[a]=108;grades[b]=104;
        LakeGraph raised=graph.withHydraulicGrades(grades,height);
        assertEquals(graph.lake(a),raised.lakeAt(grid,0,8.1,10,70));
        assertEquals(104,raised.water(grid,0,8.151,10,70));
        assertEquals(108,raised.water(grid,0,8.15,10,70)); // float rounds 1.15 down
        assertEquals(-1,raised.lakeAt(grid,0,8,10,108));
        assertEquals(Double.NEGATIVE_INFINITY,raised.water(grid,0,5,10,70));
        assertTrue(raised.contain(grid,0,5,10,70)>70); // outer ring still shapes the bank
    }
}
