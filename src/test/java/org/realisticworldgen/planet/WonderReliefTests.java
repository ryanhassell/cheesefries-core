package org.realisticworldgen.planet;

import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.Wonders.Kind;
import org.realisticworldgen.planet.Wonders.Wonder;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.Wonders.Kind.*;

class WonderReliefTests {
    private static Wonder sample(Kind kind,int site) {
        boolean longForm=kind==FJORD||kind==RIFT_VALLEY;
        return new Wonder(kind,site,longForm?30:14,longForm?3:14,0,kind==TEPUI?0:80,140);
    }

    private static double at(Wonder w,double x,double z) {
        return Wonders.displacement(w,x*w.halfLength(),z*w.halfWidth());
    }

    @Test void legacyReconstructionUsesTheOriginalProfileExactly() {
        for(var kind:Kind.values()) {
            var w=new Wonder(kind,1444,15,kind==RIFT_VALLEY||kind==FJORD?2:15,.731,80,140);
            double cos=Math.cos(w.bearing()),sin=Math.sin(w.bearing());
            for(int x=-20;x<=20;x++) for(int z=-20;z<=20;z++) {
                double r=Math.hypot(x,z);
                double expected=Wonders.profile(w,(x*cos+z*sin)/w.halfLength(),(-x*sin+z*cos)/w.halfWidth(),
                        r/w.halfWidth(),r<1e-9?0:(x*cos+z*sin)/r);
                assertEquals(expected,Wonders.displacement(w,x,z,false));
            }
        }
    }

    @Test void reportedReliefMatchesTheActualCoarseTerrainInBothModes() {
        var g=new PlanetGrid(PlanetConfig.Size.SMALL.config());
        for(boolean current:new boolean[]{false,true}) {
            float[] height=new float[g.count],uplift=new float[g.count],zero=new float[g.count];
            Arrays.fill(height,100);
            int site=g.index(0,80,100);
            height[site]=height[site+50]=250;
            uplift[site]=60;
            var before=height.clone();
            var placed=Wonders.carve(847,g,height,zero,uplift,zero,zero,current);
            assertEquals(2,placed.size());
            for(int i=0;i<g.count;i++) {
                double expected=before[i];
                for(var w:placed) expected+=Wonders.displacement(w,g.x(i)-g.x(w.cell()),g.z(i)-g.z(w.cell()),current);
                assertEquals((float)expected,height[i]);
            }
        }
    }

    @Test void reliefDependsOnSiteAndFadesContinuouslyInsidePlacementBounds() {
        for(var kind:new Kind[]{RIFT_VALLEY,FJORD,AMPHITHEATER,RING_BASIN,TEPUI}) {
            var first=sample(kind,45);
            var second=sample(kind,777);
            int changed=0;
            for(int i=-31;i<=31;i++) for(int j=-51;j<=51;j++) {
                double x=i*.05,z=j*.05;
                double h=at(first,x,z);
                assertTrue(h>=-first.drop()&&h<=first.rise());
                if(Math.abs(h-at(second,x,z))>2) changed++;
                if(kind==RIFT_VALLEY||kind==FJORD) {
                    if(Math.abs(x)>=1||Math.abs(z)>=2.5) assertEquals(0,h);
                } else if(Math.hypot(x,z)>=1.28) assertEquals(0,h);
                assertEquals(h,at(first,x+1e-7,z-1e-7),.01);
            }
            assertTrue(changed>40,kind+" repeats a fixed footprint");
        }
    }

    @Test void aFjordCanFloodAtTheMouthAndARiftHasTwoRaisedShoulders() {
        var fjord=sample(FJORD,9124);
        for(int i=-18;i<=2;i++) for(int j=-22;j<=22;j++)
            assertTrue(at(fjord,i*.01,j*.1)<=0,"Dam at the coast");
        var rift=sample(RIFT_VALLEY,9132);
        for(var w:new Wonder[]{fjord,rift}) {
            assertEquals(-w.drop(),at(w,0,0));
            for(int step=2;step<7;step++) {
                double bed=0,left=0,right=0;
                for(int j=-50;j<=50;j++) {
                    double h=at(w,step*.1,j*.05);
                    bed=Math.min(bed,h);
                    if(j<0) left=Math.max(left,h);
                    if(j>0) right=Math.max(right,h);
                }
                assertTrue(bed<-w.drop()*.5&&left>0&&right>0);
            }
        }
    }

    @Test void theBasinHasADivideTheCirqueAnExitAndTheTepuiASummit() {
        var basin=sample(RING_BASIN,545);
        var cirque=sample(AMPHITHEATER,567);
        var table=sample(TEPUI,600);
        for(int i=0;i<32;i++) {
            double a=Math.PI*i/16,peak=0;
            for(int j=0;j<=125;j++) {
                double distance=j*.01;
                peak=Math.max(peak,at(basin,distance*Math.cos(a),distance*Math.sin(a)));
                assertTrue(at(cirque,distance,0)<=0);
            }
            assertTrue(peak>0);
            assertEquals(table.rise(),at(table,.2*Math.cos(a),.2*Math.sin(a)),1e-8);
        }
        assertTrue(at(cirque,-.8,0)>0);
    }

    @Test void theAmphitheatreOpensDownslope() {
        var grid=new PlanetGrid(PlanetConfig.Size.SMALL.config());
        float[] height=new float[grid.count];
        for(int i=0;i<height.length;i++) height[i]=400-grid.x(i);
        var w=new Wonder(AMPHITHEATER,grid.index(0,80,100),16,16,Math.PI/2,50,160);
        assertTrue(Math.cos(WonderRelief.align(w,grid,height).bearing())>.9);
    }
}
