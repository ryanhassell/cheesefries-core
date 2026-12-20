package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class HotSpringCandidateTests {
    private static final int SEA=63;
    private static final PlanetGrid MEDIUM=new PlanetGrid(PlanetConfig.Size.MEDIUM.config());

    private static PlanetModel.Sample sample(double height,double temperature,boolean wet) {
        return new PlanetModel.Sample(height,wet?height+2:Double.NaN,temperature,.6,0,0,0,0,0,0,null,
                0,0,12,Double.NaN,0,0,0,0,0,0);
    }

    // Original exhaustive scan. Only the first six sorted survivors ever reach placement.
    private static List<double[]> reference(PlanetGrid grid,Map<Integer,double[]> heat,HotSprings.Columns terrain) {
        var cells=new ArrayList<>(heat.keySet());
        cells.sort((a,b)->{
            var x=heat.get(a);var y=heat.get(b);
            int c=Double.compare(y[0]*(y[1]+.5),x[0]*(x[1]+.5));
            return c!=0?c:Integer.compare(a,b);
        });
        var all=new ArrayList<double[]>();
        for(int cell:cells.subList(0,Math.min(8,cells.size()))) {
            double[] v=heat.get(cell);
            for(int j=0;j<4;j++) for(int i=0;i<4;i++) {
                double[] b=grid.block(grid.face(cell),grid.x(cell)-.5+(i+.5)/4,grid.z(cell)-.5+(j+.5)/4);
                int x=(int)Math.floor(b[0]),z=(int)Math.floor(b[1]);
                var s=terrain.get(x,z);
                if(!HotSprings.dry(s,SEA)||s.height()<SEA+6||s.channelDistance()<3) continue;
                double dx=(terrain.get(x+3,z).height()-terrain.get(x-3,z).height())/6;
                double dz=(terrain.get(x,z+3).height()-terrain.get(x,z-3).height())/6;
                if(Math.hypot(dx,dz)>.11) continue;
                double climate=1+(s.temperature()<=-.15?.35:0)+(s.height()>=SEA+100?.15:0)
                        -Noise.clamp((s.temperature()+.15)*.4,0,.5);
                all.add(new double[]{x+.5,z+.5,v[0]*(v[1]+.5)*climate,cell,v[0],v[1],v[2]});
            }
        }
        all.sort((a,b)->a[2]!=b[2]?Double.compare(b[2],a[2]):a[0]!=b[0]?Double.compare(a[0],b[0]):Double.compare(a[1],b[1]));
        return all.subList(0,Math.min(all.size(),6));
    }

    private static List<double[]> compare(PlanetGrid grid,Map<Integer,double[]> heat,HotSprings.Columns terrain) {
        var expected=reference(grid,heat,terrain);
        var actual=HotSprings.candidates(grid,new ArrayList<>(heat.keySet()),heat,SEA,terrain);
        assertEquals(expected.size(),actual.size());
        for(int i=0;i<expected.size();i++) assertArrayEquals(expected.get(i),actual.get(i));
        return actual;
    }

    @Test void exactRankIncludesLaterCellsAndTiesAcrossLayouts() {
        for(var topology:PlanetConfig.Topology.values()) for(long seed:new long[]{0,99,847,12345}) {
            var grid=new PlanetGrid(new PlanetConfig(65536,512,48,.7,1,.45,SEA,topology,true));
            var r=new Random(seed);
            var heat=new HashMap<Integer,double[]>();
            for(int i=0;i<12;i++) heat.put(r.nextInt(grid.count),new double[]{.8+i%3*.05,.6,i%4});
            compare(grid,heat,(x,z)->{
                long h=Noise.mix(seed^HotSprings.key(x,z));
                return sample(163+(h&15)*.06,((h>>>5)&1)==0?-.15:.25,(h&64)!=0);
            });
            var flat=sample(170,-.2,false);
            assertEquals(6,compare(grid,heat,(x,z)->flat).size());
        }
    }

    @Test void laterColderCellCanWinAnExactTieAtTheCut() {
        int warm=MEDIUM.cellAt(0,0),cold=MEDIUM.cellAt(-128,0);
        var heat=Map.of(warm,new double[]{1,.5,0},cold,new double[]{.5,.5,1});
        // warm score 1 * .75, cold score .5 * 1.5. Lower x wins despite lower heat.
        var result=compare(MEDIUM,heat,(x,z)->x<0?sample(180,-.15,false):sample(85,.475,false));
        assertEquals(6,result.size());
        assertTrue(result.stream().allMatch(row->row[2]==.75&&row[3]==cold));
    }

    @Test void steepLeadersNeverHideLowerRankedSites() {
        var heat=new HashMap<Integer,double[]>();
        for(int i=0;i<8;i++) heat.put(MEDIUM.cellAt(i*128,0),new double[]{1-i*.04,.8,0});
        var result=compare(MEDIUM,heat,(x,z)->sample(x<128?180+(x%32)*.5:85,-.2,false));
        assertEquals(6,result.size());
        assertTrue(result.stream().allMatch(row->row[0]>=128));
        assertTrue(compare(MEDIUM,heat,(x,z)->sample(82,.3,true)).isEmpty());
    }

    @Test void belowCutCellsAndLosingSlopesAreNeverSampled() {
        var heat=new HashMap<Integer,double[]>();
        for(int i=0;i<8;i++) heat.put(MEDIUM.cellAt(i*128,0),new double[]{1-i*.04,.8,0});
        var flat=sample(170,-.2,false);
        int[] calls={0};
        var result=HotSprings.candidates(MEDIUM,new ArrayList<>(heat.keySet()),heat,SEA,(x,z)->{
            calls[0]++;return flat;
        });
        assertEquals(6,result.size());
        assertEquals(16+6*4,calls[0]);
    }

    @Test void eligibleFlankProbesReadHeightAndSlopeOnce() {
        var e=new Volcanoes.Edifice(0,Volcanoes.Kind.STRATO,Volcanoes.Setting.ARC,0,10,-20,256,200,50,
                1,1,0,0,0,0,0,.4,.9,0,false,0,0,0,847);
        int[] calls=new int[2];
        var sites=VolcanoSprings.candidates(e,new VolcanoSprings.Ground() {
            public boolean dry(int x,int z) {return true;}
            public double height(int x,int z) {calls[0]++;return 120;}
            public double slope(int x,int z) {calls[1]++;return .1;}
            public double temperature(int x,int z) {return .2;}
        },SEA);
        assertEquals(VolcanoSprings.BEARINGS*VolcanoSprings.STEPS,sites.size());
        assertArrayEquals(new int[]{sites.size(),sites.size()},calls);
    }
}
