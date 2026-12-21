package org.realisticworldgen.planet;

import java.util.Arrays;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CliffFaceTests {
    private static final int N=FineErosion.N,COUNT=N*N;
    private static final int[] STEP={1,-1,N,-N,N+1,1-N,N-1,-N-1};
    private static double distance(int d) {
        return d<4?FineErosion.CELL:FineErosion.CELL*Math.sqrt(2);
    }

    // Before preselection, each sweep read every original face at the current top.
    private static void reference(double[] z,double[] original,float[] material,boolean[] fixed,boolean[] held,
                                  int[] order,double[] talus) {
        for(int k:order) {
            if(fixed[k]||held[k]||k<N||k>=COUNT-N||k%N==0||k%N==N-1) continue;
            double threshold=material[k];
            for(int d=0;d<8;d++) {
                double foot=original[k+STEP[d]],drop=original[k]-foot,slope=drop/distance(d);
                if(slope<=FineErosion.CLIFF||slope<=material[k]||z[k]<=foot) continue;
                double full=(float)(slope*1.02);
                double retained=z[k]>=original[k]?full:material[k]+(full-material[k])*Noise.smooth((z[k]-foot)/drop);
                threshold=Math.max(threshold,retained);
            }
            double cap=Double.POSITIVE_INFINITY;
            int foot=-1;
            for(int d=0;d<8;d++) {
                int n=k+STEP[d];
                if(z[n]<z[k]) {
                    double limit=z[n]+threshold*distance(d);
                    if(limit<cap){cap=limit;foot=n;}
                }
            }
            if(cap<z[k]) {
                double shed=z[k]-cap;
                z[k]=cap;
                if(foot>=0&&!fixed[foot]&&!held[foot]) {
                    z[foot]+=FineErosion.TALUS*shed*.5;
                    talus[foot]+=FineErosion.TALUS*shed*.5;
                }
            }
        }
    }

    @Test void movingTopsAndTalusKeepAllEightOriginalDirections() {
        var random=new SplittableRandom(847);
        var raw=new double[COUNT];
        var material=new float[COUNT];
        var fixed=new boolean[COUNT];
        var held=new boolean[COUNT];
        int[] order=new int[COUNT];
        for(int i=0;i<COUNT;i++) {
            raw[i]=90+random.nextInt(50);
            material[i]=random.nextInt(1,9)*.125f;
            fixed[i]=i%41==0;
            held[i]=i%13==0;
            order[i]=i;
        }
        var faces=FineErosion.cliffFaces(raw,material,fixed,held);
        double[] z=raw.clone(),ref=raw.clone(),talus=new double[COUNT],expected=new double[COUNT];
        for(int pass=0;pass<16;pass++) {
            for(int i=0;i<COUNT;i++) {
                int j=random.nextInt(i+1);
                int t=order[i];order[i]=order[j];order[j]=t;
                if(!fixed[i]&&!held[i]) {
                    double change=random.nextDouble(-4,3);
                    z[i]+=change;ref[i]+=change;
                }
            }
            reference(ref,raw,material,fixed,held,order,expected);
            FineErosion.failSlopes(z,raw,material,fixed,held,order,talus,faces);
            assertArrayEquals(ref,z);
            assertArrayEquals(expected,talus);
        }
    }

    @Test void equalCapsKeepTheFirstFootIncludingWhenItCannotReceiveTalus() {
        int k=N*(N/2)+N/2;
        var raw=new double[COUNT];Arrays.fill(raw,100);
        var material=new float[COUNT];Arrays.fill(material,.5f);
        for(boolean pinned:new boolean[]{false,true}) {
            var fixed=new boolean[COUNT];fixed[k+1]=pinned;
            var z=raw.clone();var talus=new double[COUNT];
            z[k+1]=z[k-1]=40;
            FineErosion.failSlopes(z,raw,material,fixed,new boolean[COUNT],new int[]{k},talus);
            assertEquals(40+.5*FineErosion.CELL,z[k]);
            assertEquals(0.,talus[k-1]);
            assertEquals(pinned?0.:FineErosion.TALUS*(100-z[k])*.5,talus[k+1]);
        }
    }
}
