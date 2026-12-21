package org.realisticworldgen.atlas;

import static org.realisticworldgen.atlas.GlobeEngraving.*;
import static org.realisticworldgen.atlas.MapRaster.*;

/** Inverse sampling of the public geographic chart at the front hit of the cube.
 * No screen-space pattern, survey access or per-pixel object allocation. */
final class GlobeChartInk {
    // One camera-independent colour grid. A replaced chart can finish drawing on
    // another worker. The geographic river field is only needed on first zoom.
    private static volatile Plate last;
    private static final class Plate {
        final GlobeChart chart;
        final MapStyle.Palette palette;
        final boolean shaded;
        final double relief;
        final byte[] land;
        final short[] height;
        final int[] paint;
        private GlobeRivers streams;

        Plate(GlobeChart chart,MapStyle style) {
            this.chart=chart;
            palette=style.palette();shaded=style.hillshade();relief=style.relief();
            land=chart.land();height=chart.height();
            int n=chart.size();
            paint=new int[n*n];
            for(int z=0;z<n;z++) for(int x=0;x<n;x++) {
                int i=z*n+x,h=height[i]-chart.sea();
                int color=pigment(land[i],h,palette);
                if(shaded) {
                    int l=x>0?i-1:chart.wrapped()?i+n-1:i,r=x+1<n?i+1:chart.wrapped()?i-n+1:i;
                    int t=z>0?i-n:i,b=z+1<n?i+n:i;
                    // Light from the north-west. Keep chart depths from throwing
                    // a cliff shadow across a flat beach.
                    int sea=chart.sea();
                    double slope=Math.max(sea,height[r])-Math.max(sea,height[l])
                            +Math.max(sea,height[b])-Math.max(sea,height[t]);
                    color=shade(color,1+Math.clamp(slope*relief/380.,-.25,.19));
                }
                paint[i]=color;
            }
        }
        synchronized GlobeRivers streams() {
            if(streams==null) streams=new GlobeRivers(chart);
            return streams;
        }
        private static int pigment(int kind,int h,MapStyle.Palette palette) {
            if(palette!=MapStyle.Palette.NATURAL) {
                if(kind==0) return ramp(-h/100.,BATHYMETRY_RAMPS[palette.ordinal()]);
                if(kind==2) return palette==MapStyle.Palette.HIGH_CONTRAST?0xff00baff:0xff378ed3;
                if(kind==5) return 0xfff5f7ff;
                return mix(0xff8a774b,0xffffeda4,Math.clamp(h/320.,0,1));
            }
            return switch(kind) {
                case 0 -> h>=-32?mix(0xff68b6b3,0xff287494,Math.clamp(-h/32.,0,1))
                        :mix(0xff287494,0xff143f66,Math.min(1,(-h-32)/106.));
                case 2 -> 0xff469ca7;
                case 3 -> mix(0xffe6c77e,0xffc08451,Math.clamp(h/205.,0,1));
                case 4 -> mix(0xff709554,0xff416d49,Math.clamp(h/145.,0,1));
                case 5 -> mix(0xffc4dadd,0xfffff6df,Math.clamp(h/135.,0,1));
                case 6 -> mix(0xffb27f52,0xffeee2c7,Math.clamp((h-120)/245.,0,1));
                default -> mix(0xffa7b863,0xffdbb374,Math.clamp(h/142.,0,1));
            };
        }
    }

    private final Plate plate;
    private final MapStyle style;
    private final int n;
    private final double nib;
    private final double[] facing;
    private final GlobeRivers streams;
    private final double detail;
    private final int channel;

    GlobeChartInk(GlobeChart chart,MapRaster.Camera camera,int size) {
        style=camera.style();n=chart.size();
        Plate p=last;
        if(p==null||p.chart!=chart||p.palette!=style.palette()||p.shaded!=style.hillshade()||p.relief!=style.relief())
            last=p=new Plate(chart,style);
        plate=p;
        double cs=Math.cos(camera.yaw()),sn=Math.sin(camera.yaw()),cp=Math.cos(camera.pitch()),sp=Math.sin(camera.pitch());
        facing=new double[]{-sn*cp,sn*cp,sp,-sp,cs*cp,-cs*cp};
        nib=Math.clamp(.38*n/(Math.PI*size*MapCamera.GLOBE_SCALE*camera.zoom()),.014,.31);
        double close=Math.clamp((camera.zoom()-1.35)/.8,0,1);
        detail=close*close*(3-2*close);
        streams=detail==0||chart.rivers().isEmpty()?null:plate.streams();
        channel=plate.palette==MapStyle.Palette.NATURAL&&style.river()==PlanetMapPalette.RIVER
                ?0xff30787c:style.river();
    }
    boolean visible(int face) {return facing[face]>1e-10;}

    private int channelWash(int base,double u,double v,double above,double coast,int kind) {
        // Keep open water, ice and the illustrated ridgelines intact. Low banks
        // broaden towards sea level and where the stem meets a mapped shore.
        if(streams==null||kind==0||kind==2||kind==5||kind==6||above>=175) return base;
        double ink=streams.sample(u,v);
        if(ink<=0) return base;
        double mouth=Math.clamp(1-above/25.,0,1)*Math.clamp((.5-coast)*4,0,1);
        double strength=detail*Math.clamp((175-above)/80.,0,1);
        double core=Math.clamp((ink-.28+.16*mouth)*1.65,0,1);
        if(plate.palette!=MapStyle.Palette.NATURAL) return mix(base,channel,strength*core);
        double bank=Math.min(1,ink*3)*(1-core);
        int paper=mix(base,style.coast(),.32*strength*bank);
        return mix(paper,channel,.72*strength*core);
    }

    private static int wet(int kind) {return kind==0||kind==2?1:0;}
    // atan2 / pi, reducing both coordinates to the first octant. The interpolation
    // error is under 7e-9 turns of pi (< .000003 chart cells). Avoid two expensive
    // inverse trig calls per visible texel during rotation.
    private static final double[] ANGLE=new double[2049];
    static {
        for(int i=0;i<ANGLE.length;i++) ANGLE[i]=Math.atan(i/2048.)/Math.PI;
    }
    private static double angle(double y,double x) {
        double a=Math.abs(y),b=Math.abs(x);
        if(a==0&&b==0) return 0;
        double f=Math.min(a,b)*2048/Math.max(a,b);
        int k=Math.min(2047,(int)f);
        double t=ANGLE[k]+(f-k)*(ANGLE[k+1]-ANGLE[k]);
        if(a>b) t=.5-t;
        if(x<0) t=1-t;
        return Math.copySign(t,y);
    }
    int paint(double x,double y,double z,int face) {
        double u=.5+angle(x,z)*.5;
        double v=.5-angle(y,Math.sqrt(x*x+z*z));
        double fx=u*n-.5,fz=v*n-.5;
        int ix=(int)Math.floor(fx),iz=(int)Math.floor(fz);
        double tx=fx-ix,tz=fz-iz;
        int x0=ix<0?plate.chart.wrapped()?n-1:0:ix,x1=ix+1<n?ix+1:plate.chart.wrapped()?0:n-1;
        int row0=Math.max(0,iz)*n,row1=Math.min(n-1,iz+1)*n;
        int a=row0+x0,b=row0+x1,c=row1+x0,d=row1+x1;
        byte[] land=plate.land;
        double p=(1-tx)*(1-tz),q=tx*(1-tz),r=(1-tx)*tz,t=tx*tz;
        int wa=wet(land[a]),wb=wet(land[b]),wc=wet(land[c]),wd=wet(land[d]);
        double water=p*wa+q*wb+r*wc+t*wd;
        double coast=Math.abs(.5-water);
        if(style.coastlines()&&coast<nib) return style.coast();
        int wet=water>=.5?1:0;
        int[] paint=plate.paint;
        int base=blend(paint[a],paint[b],paint[c],paint[d],wa==wet?p:0,wb==wet?q:0,wc==wet?r:0,wd==wet?t:0);
        int kind=land[(tz<.5?row0:row1)+(tx<.5?x0:x1)];
        int sx=(int)(u*1024),sy=(int)(v*512);
        short[] h=plate.height;
        double above=p*h[a]+q*h[b]+r*h[c]+t*h[d]-plate.chart.sea();
        if(plate.palette!=MapStyle.Palette.NATURAL)
            return wet==1?base:channelWash(base,u,v,above,coast,kind);
        if(wet==1) {
            if(style.coastlines()&&coast<nib+.09) base=mix(base,0xff164963,.63);
            else {
                if(above< -6&&(-above)%32<2&&(h[a]!=h[d]||h[b]!=h[c])) base=mix(base,0xffacd8c8,.33);
                base=waves(sx,sy,base);
            }
        } else if(style.coastlines()&&coast<nib+.09) base=mix(base,0xff6c4b2b,.68);
        else {
            if(above>22&&above%40<3&&(h[a]!=h[d]||h[b]!=h[c])) base=mix(base,0xff724626,.42);
            if(above>85&&((sx+2*sy)&7)==0) base=mix(base,0xff724626,.24);
            // Let the engraved treetops cover the banks of a channel below them.
            if(streams!=null) base=channelWash(base,u,v,above,coast,kind);
            if(kind==4||kind==6||kind==5&&above>160||kind==1&&above>175) {
                // Jitter small groups on parallels. A peak or tree must be
                // supported by the terrain under the pen, even at a coastline.
                int xx=sx+((sy>>3)&1)*8;
                int seed=hash((xx>>4)&63,sy>>3);
                int dx=(xx&15)-6-((seed>>>4)&3),dy=(sy&7)-3-((seed>>>6)&1);
                if(kind==4) base=grove(dx,dy,base);
                else base=mountain(dx,dy,base);
            }
        }
        return shade(base,.84+.17*facing[face]);
    }
}
