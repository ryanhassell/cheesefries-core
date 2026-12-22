package org.realisticworldgen.atlas;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import static org.junit.jupiter.api.Assertions.*;

class GlobeChartTests {
    private static GlobeChart field(int kind,boolean river) {
        byte[] land=new byte[64*64];
        short[] height=new short[land.length];
        Arrays.fill(land,(byte)kind);
        Arrays.fill(height,(short)(kind==0?25:kind==6?430:81));
        return new GlobeChart(4096,63,false,64,land,height,river
                ?List.of(new GlobeChart.River(new int[]{-384,0,384},new int[]{0,0,0},3)):List.of());
    }

    private static int[] draw(GlobeChart chart,double zoom,double yaw,MapStyle style) {
        var view=new MapRaster.Camera(false,yaw,0,zoom,0,0,4096,4096,63,
                MapRaster.Layer.RELIEF,style,2,MapProjection.bounded(4096));
        return MapRaster.renderGlobe(257,view,new MapRaster.Scene(List.of(),List.of()),null,chart);
    }

    @Test void onlyThePaintedNaturalReliefKeyUsesChartSwatches() {
        var relief=MapRaster.Layer.RELIEF;
        var natural=MapStyle.defaults();
        var survey=MapRaster.legend(relief,natural);
        var painted=MapRaster.legend(relief,natural,true);
        assertEquals(survey.stream().map(MapRaster.Legend::label).toList(),
                painted.stream().map(MapRaster.Legend::label).toList());
        assertEquals(0xff3f76a4,survey.get(1).color());
        assertEquals(GlobePaint.pigment(1,40),painted.get(0).color());
        assertEquals(GlobePaint.pigment(1,275),painted.get(4).color());
        assertEquals(GlobePaint.pigment(0,-32),painted.get(1).color());
        assertEquals(GlobePaint.pigment(0,-100),painted.get(2).color());
        assertEquals(GlobePaint.pigment(2,0),painted.get(3).color());
        assertEquals(GlobePaint.strand(false,true,natural.coast()),painted.get(5).color());
        var custom=natural.withColor("river",0xff104678).withColor("coast",0xffdd9854);
        assertEquals(custom.river(),MapRaster.legend(relief,custom,true).get(3).color());
        assertEquals(custom.coast(),MapRaster.legend(relief,custom,true).get(5).color());
        for(var palette:MapStyle.Palette.values()) for(var layer:MapRaster.Layer.values()) {
            if(layer==relief&&palette==MapStyle.Palette.NATURAL) continue;
            var style=MapStyle.defaults(palette);
            assertEquals(MapRaster.legend(layer,style),MapRaster.legend(layer,style,true));
        }
    }

    @Test void riversAreCloseInspectionDetailOnlyAndFadeWithZoom() {
        var plain=field(1,false);
        var river=field(1,true);
        var style=MapStyle.defaults();
        for(double zoom:new double[]{.6,1,1.35,1.74,1.85})
            assertArrayEquals(draw(plain,zoom,.21,style),draw(river,zoom,.21,style));
        // The centre pixel stays at the same geographic point through the zoom.
        int at=128*257+128;
        int far=draw(river,1,0,style)[at];
        int middle=draw(river,2.0,0,style)[at];
        int close=draw(river,2.2,0,style)[at];
        assertTrue((far>>16&255)>(middle>>16&255)&&(middle>>16&255)>(close>>16&255));
        assertNotEquals(style.river(),close);
        assertNotEquals(close,draw(river,2.2,0,style.withColor("river",0xffaa4455))[at]);
        assertArrayEquals(draw(plain,2.2,Math.PI,style),draw(river,2.2,Math.PI,style));
        assertArrayEquals(draw(plain,1,0,style),draw(river,1,0,style));
    }

    @Test void tributariesStayOffTheGlobeButMajorRiversAreStillVisibleAtFullZoom() {
        var plain=field(1,false);
        var style=MapStyle.defaults();
        var reference=draw(plain,2.2,0,style);
        for(int weight=1;weight<=3;weight++) {
            var path=new GlobeChart.River(new int[]{-384,0,384},new int[]{0,0,0},weight);
            var chart=new GlobeChart(4096,63,false,64,plain.land(),plain.height(),List.of(path));
            assertEquals(weight==1,Arrays.equals(reference,draw(chart,2.2,0,style)));
        }
    }

    @Test void treesAndWavesWaitForTheDetailedSheet() {
        for(int kind:new int[]{0,4}) {
            var chart=field(kind,false);
            for(double zoom:new double[]{1,1.7499,1.75,2.2,1}) {
                var ink=pen(chart,zoom,MapStyle.defaults());
                int base=GlobePaint.pigment(kind,kind==0?-38:18);
                int marks=0;
                for(int y=112;y<208;y++) for(int x=266;x<374;x++)
                    if(texel(ink,(x+.5)/640,(y+.5)/320)!=base) marks++;
                if(zoom<1.75) assertEquals(0,marks);
                else assertTrue(marks>25,"Missing close marks in field "+kind);
            }
        }
    }

    @Test void channelsInWoodlandLeaveTreeInkIntact() {
        // Sweep a channel under every square of this flat, front-facing
        // woodland. A single centre line might miss the drawn trees entirely.
        var plain=field(4,false);
        var paths=new java.util.ArrayList<GlobeChart.River>();
        for(int z=-512;z<=512;z+=4) paths.add(new GlobeChart.River(new int[]{-640,640},new int[]{z,z},3));
        var flooded=new GlobeChart(4096,63,false,64,plain.land(),plain.height(),paths);
        var forest=draw(plain,2.2,0,MapStyle.defaults());
        var stream=draw(flooded,2.2,0,MapStyle.defaults());
        int ground=GlobePaint.pigment(4,18);
        int trees=0,banks=0;
        for(int y=64;y<=192;y++) for(int x=64;x<=192;x++) {
            int index=y*257+x;
            if(forest[index]!=ground) {
                assertEquals(forest[index],stream[index]);
                trees++;
            } else if(forest[index]!=stream[index]) banks++;
        }
        assertTrue(trees>0 && banks>0,"trees="+trees+", banks="+banks);
    }

    private static GlobeChartInk pen(GlobeChart chart,double zoom,MapStyle style) {
        var view=new MapRaster.Camera(false,0,0,zoom,0,0,4096,4096,63,
                MapRaster.Layer.RELIEF,style,2,chart.wrapped()?MapProjection.wrapped(4096):MapProjection.bounded(4096));
        return new GlobeChartInk(chart,view);
    }

    private static int texel(GlobeChartInk ink,double u,double v) {
        var ray=MapProjection.direction((u-.5)*4096,(v-.5)*4096,4096);
        return ink.paint(ray.x(),ray.y(),ray.z(),4);
    }

    @Test void cliffFlecksStayOnTheSameRayAsReliefChangesAtFolds() {
        var ink=pen(field(6,false),2.2,MapStyle.defaults());
        for(int row=0;row<12;row++) for(int sign:new int[]{-1,1}) for(double y:new double[]{-.98,0,.98,1}) {
            double h=(row+.5)*.5;
            for(double x:new double[]{sign*.9375,sign*.996,sign}) {
                int color=ink.cliff(x,y,1,4,h);
                for(double r:new double[]{1.0025,1.015,1.0475,1.09,1.17}) {
                    assertEquals(color,ink.cliff(x*r,y*r,r,4,h));
                }
            }
        }
    }

    @Test void rockFacesNeverSampleProjectedWaterAndLowlandMarks() {
        for(double zoom:new double[]{1,2.2}) {
            var style=MapStyle.defaults();
            var sea=pen(field(0,false),zoom,style);
            var grove=pen(field(4,true),zoom,style);
            var snow=pen(field(6,false),zoom,style);
            for(int row=0;row<12;row++) {
                double h=(row+.5)*.5;
                for(int x=-10;x<=10;x++) {
                    double wx=x*.01;
                    int rock=GlobePaint.cliff(wx,0,1,h);
                    assertEquals(rock,sea.cliff(wx,0,1,4,h));
                    assertEquals(rock,grove.cliff(wx,0,1,4,h));
                    assertEquals(rock,snow.cliff(wx,0,1,4,h));
                }
            }
            assertNotEquals(sea.paint(0,0,1,4),sea.top(0,0,1,4,3));
            assertEquals(GlobePaint.pigment(6,167),sea.top(0,0,1,4,3));
            assertNotEquals(sea.cliff(0,0,1,4,.4),sea.cliff(0,0,1,4,5.8));
        }
    }

    @Test void naturalPigmentsStayDiscreteAcrossADeepWaterGradient() {
        var sea=field(0,false);
        for(int i=0;i<sea.height().length;i++) sea.height()[i]=(short)(63-3*(i%64));
        var ink=pen(sea,1,MapStyle.defaults());
        var colors=new java.util.HashSet<Integer>();
        // Near the cap there are no wave ornaments. A continuous ocean
        // depth ramp should produce exactly the six sea pigments.
        for(int x=0;x<GlobePaint.WIDTH;x++) colors.add(texel(ink,(x+.5)/GlobePaint.WIDTH,.07));
        assertEquals(6,colors.size());
        for(int color:colors) {
            int r=color>>16&255,g=color>>8&255,b=color&255;
            assertTrue(b>g && g>r,"Overworld blue should dominate every sea band");
        }
        int previous=256;
        for(int h:new int[]{-4,-15,-32,-60,-100,-150}) {
            int blue=GlobePaint.pigment(0,h)&255;
            assertTrue(blue<previous,"Deep water must darken");
            previous=blue;
        }
    }

    @Test void coastlineCanBeRecoloredOrHiddenWithoutChangingTheTerrain() {
        var chart=field(0,false);
        for(int z=0;z<64;z++) Arrays.fill(chart.land(),64*z+32,64*z+64,(byte)1);
        var custom=MapStyle.defaults().withColor("coast",0xff9f64ca);
        double land=320.5/640;
        assertEquals(0xff9f64ca,texel(pen(chart,1,custom),land,.06));
        assertNotEquals(0xff9f64ca,texel(pen(chart,1,custom.withOverlays(true,false,false)),land,.06));
        int strand=texel(pen(chart,1,MapStyle.defaults()),land,.06);
        assertTrue((strand>>16&255)>(strand>>8&255)&&(strand>>8&255)>(strand&255));
    }

    @Test void ordinaryZoomHoldsTheSamePaintedSquaresUntilCloseInspection() {
        byte[] land=new byte[384*384];
        short[] heights=new short[land.length];
        Arrays.fill(land,(byte)1);
        for(int i=0;i<land.length;i++) heights[i]=(short)(i%384<192?64:363);
        var chart=new GlobeChart(4096,63,false,384,land,heights,List.of());
        var style=MapStyle.defaults(MapStyle.Palette.HIGH_CONTRAST).withOverlays(false,false,false);
        double left=320.25/640,right=320.75/640;
        int square=texel(pen(chart,1,style),left,.5);
        for(double zoom:new double[]{.6,1,1.35,1.55,1.74}) {
            var ink=pen(chart,zoom,style);
            assertEquals(square,texel(ink,left,.5));
            assertEquals(square,texel(ink,right,.5));
        }
        var close=pen(chart,1.75,style);
        int a=texel(close,left,.5),b=texel(close,right,.5);
        assertNotEquals(a,b);
        var max=pen(chart,2.2,style);
        assertEquals(a,texel(max,left,.5));
        assertEquals(b,texel(max,right,.5));
        assertEquals(square,texel(pen(chart,1,style),right,.5));
    }

    @Test void tinyIslandsFromBothRowsSharingOneLatitudeStayVisible() {
        byte[] land=new byte[384*384];
        short[] heights=new short[land.length];
        for(int z=194;z<=195;z++) {
            int i=z*384+(z==194?188:196);
            land[i]=1;heights[i]=90;
        }
        var chart=new GlobeChart(4096,63,false,384,land,heights,List.of());
        var style=MapStyle.defaults(MapStyle.Palette.HIGH_CONTRAST).withOverlays(false,false,false);
        for(double zoom:new double[]{1,2.2}) {
            var ink=pen(chart,zoom,style);
            int ocean=texel(ink,.5,.5);
            for(int z=194;z<=195;z++) {
                double x=z==194?188.5:196.5;
                int island=texel(ink,x/384,(z+.5)/384);
                assertNotEquals(ocean,island);
                assertTrue((island>>16&255)>(island&255),"expected dry pigment");
            }
        }
    }

    @Test void shorelineInkCrossesTheBackMeridianOnlyOnWrappedPlanets() {
        var field=field(0,false);
        for(int z=0;z<64;z++) Arrays.fill(field.land(),64*z+32,64*z+64,(byte)1);
        var style=MapStyle.defaults(MapStyle.Palette.HIGH_CONTRAST).withColor("coast",0xffad3cb9);
        for(boolean wrap:new boolean[]{true,false}) {
            var chart=new GlobeChart(4096,63,wrap,64,field.land(),field.height(),List.of());
            for(double zoom:new double[]{1,2.2}) {
                var ink=pen(chart,zoom,style);
                for(double u:new double[]{.25/640,1-.25/640}) {
                    assertEquals(wrap,texel(ink,u,.5)==style.coast());
                    assertNotEquals(style.coast(),texel(pen(chart,zoom,
                            style.withOverlays(true,false,false)),u,.5));
                }
            }
        }
    }

    @Test void evenAMappedSegmentCannotDrawOverOceanLakeIceOrPeaks() {
        for(int kind:new int[]{0,2,5,6})
            assertArrayEquals(draw(field(kind,false),2.2,0,MapStyle.defaults()),
                    draw(field(kind,true),2.2,0,MapStyle.defaults()));
    }

    @Test void chartUsesActualPixelCentresAndTheFinalClimateAndHydrology() {
        // A 32x32 model keeps this independent of saved planets, chunk generation and atlas observations.
        var config=new PlanetConfig(4096,32,16,.50,1,.45,63,PlanetConfig.Topology.BOUNDED,true,4,.75);
        var model=new PlanetModel(847,config);
        var chart=GlobeChart.from(model);
        assertEquals(config.side(),chart.side());
        assertEquals(config.seaLevel(),chart.sea());
        assertFalse(chart.wrapped());
        assertEquals(384,chart.size());
        assertEquals(384*384,chart.land().length);
        assertEquals(chart.land().length,chart.height().length);
        int dry=0,sea=0;
        for(int z:new int[]{0,31,69,159,213,297,383}) for(int x=0;x<384;x+=11) {
            double bx=(x+.5)*4096/384-2048,bz=(z+.5)*4096/384-2048;
            var p=model.overview(bx,bz);
            int i=z*384+x;
            assertEquals(Math.round(p.height()),chart.height()[i]);
            double water=model.lakes.water(model.grid,0,(x+.5)*32/384-.5,(z+.5)*32/384-.5,p.height());
            if(water>63&&water>p.height()) assertEquals(2,chart.land()[i]);
            else if(p.height()<=63) {assertEquals(0,chart.land()[i]);sea++;}
            else {assertTrue(chart.land()[i]>=1&&chart.land()[i]<=6&&chart.land()[i]!=2);dry++;}
        }
        assertTrue(dry>0&&sea>0);
        assertFalse(chart.rivers().isEmpty());
        assertTrue(chart.rivers().size()<=2048);
        int vertices=0;
        for(var path:chart.rivers()) {
            assertEquals(path.x().length,path.z().length);
            assertTrue(path.x().length>=2&&path.weight()>=1&&path.weight()<=3);
            vertices+=path.x().length;
            for(int i=0;i<path.x().length;i++) {
                assertTrue(path.x()[i]>=-2048&&path.x()[i]<2048);
                assertTrue(path.z()[i]>=-2048&&path.z()[i]<2048);
            }
        }
        assertTrue(vertices<=24000);
    }

    @Test void coverIsDryOnlyAndFrostWinsOverPeaks() {
        assertEquals(1,GlobeChart.cover(12,.20,.40));
        assertEquals(3,GlobeChart.cover(12,.30,.08));
        assertEquals(4,GlobeChart.cover(12,.30,.80));
        assertEquals(5,GlobeChart.cover(190,-.68,.80));
        assertEquals(6,GlobeChart.cover(190,.20,.40));
        assertEquals(-GlobeChart.center(0,16384,384),GlobeChart.center(383,16384,384),1e-9);
    }

    @Test void bothWrappedAxesSplitAtEdgesWithoutWorldSpanningChords() {
        for(int dx:new int[]{-1,0,1}) for(int dz:new int[]{-1,0,1}) {
            if(dx==0&&dz==0) continue;
            var out=new GlobeChart.Lines(4096,true);
            for(int t:new int[]{2010,2030,2060,2080}) out.add(t*dx,t*dz,3);
            out.finish(3);
            assertEquals(2,out.paths.size());
            for(var p:out.paths) for(int i=1;i<p.x().length;i++) {
                assertTrue(Math.abs(p.x()[i]-p.x()[i-1])<32);
                assertTrue(Math.abs(p.z()[i]-p.z()[i-1])<32);
            }
        }
        var bounded=new GlobeChart.Lines(4096,false);
        bounded.add(2044,0,1);bounded.add(2051,0,1);bounded.finish(1);
        assertArrayEquals(new int[]{2044,2047},bounded.paths.getFirst().x());
    }

    @Test void riverEntersWaterAndRestartsOnTheFarBank() {
        for(byte water:new byte[]{0,2}) {
            var out=new GlobeChart.Lines(4096,false);
            byte[] land=new byte[64];Arrays.fill(land,(byte)1);
            land[3]=land[4]=water;
            for(int i=0;i<8;i++) out.trace(i*512-1792,-1792,2,land,8);
            out.finish(2);
            assertEquals(2,out.paths.size());
            assertArrayEquals(new int[]{-1792,-1280,-768,-256},out.paths.getFirst().x());
            assertArrayEquals(new int[]{768,1280,1792},out.paths.getLast().x());
        }
    }

    @Test void capsApplyToTheWholeChartIncludingSplitPaths() {
        var out=new GlobeChart.Lines(4096,false);
        for(int i=0;i<3000;i++) {out.add(-100,0,3);out.add(100,0,3);out.finish(3);}
        assertEquals(2048,out.paths.size());
        var many=new GlobeChart.Lines(1048576,true);
        for(int i=0;i<30000;i++) many.add(i,0,2);
        many.finish(2);
        assertEquals(24000,many.paths.stream().mapToInt(r->r.x().length).sum());
        for(int i=1;i<many.paths.size();i++) {
            var prior=many.paths.get(i-1);
            assertEquals(prior.x()[prior.x().length-1],many.paths.get(i).x()[0]);
        }
    }
}
