package org.realisticworldgen.atlas;

import static org.realisticworldgen.atlas.GlobeEngraving.blend;
import static org.realisticworldgen.atlas.MapRaster.*;

/** Inverse sampling of the public geographic chart at the front hit of the cube.
 * No screen-space pattern, survey access or per-pixel object allocation. */
final class GlobeChartInk {
    // One face spans a quarter turn, or 160 painted squares at the equator.
    // Keep these anchored to longitude and latitude while the cube turns.
    private static final int WIDTH=GlobePaint.WIDTH;
    static final double CLOSE_ZOOM=1.75;
    // A replaced chart can finish drawing on another worker. Only make the
    // larger sheet and the river field on a close inspection of this chart.
    private static volatile Plate last;
    private static final class Plate {
        final GlobeChart chart;
        final MapStyle.Palette palette;
        final boolean shaded;
        final double relief;
        final byte[] land;
        final short[] height;
        final int[] paint;
        final GlobePaint ornaments;
        private Sheet overview,close;
        private GlobeRivers streams;

        Plate(GlobeChart chart,MapStyle style) {
            this.chart=chart;
            palette=style.palette();shaded=style.hillshade();relief=style.relief();
            land=chart.land();height=chart.height();
            int n=chart.size();
            ornaments=palette==MapStyle.Palette.NATURAL?new GlobePaint(land,n):null;
            // Natural relief is painted after the geographic resample.
            // The other palettes continue to use their depth/contrast ramps.
            if(ornaments!=null) {paint=null;return;}
            paint=new int[n*n];
            for(int z=0;z<n;z++) for(int x=0;x<n;x++) {
                int i=z*n+x,h=height[i]-chart.sea();
                int color=contrast(land[i],h,palette);
                if(shaded) {
                    int l=x>0?i-1:chart.wrapped()?i+n-1:i,r=x+1<n?i+1:chart.wrapped()?i-n+1:i;
                    int t=z>0?i-n:i,b=z+1<n?i+n:i;
                    // Light from the north-west. Keep chart depths from throwing
                    // a cliff shadow across a flat beach.
                    int sea=chart.sea();
                    double slope=Math.max(sea,height[r])-Math.max(sea,height[l])
                            +Math.max(sea,height[b])-Math.max(sea,height[t]);
                    color=shade(color,1+Math.clamp(slope*relief/560.,-.16,.13));
                }
                paint[i]=color;
            }
        }
        synchronized Sheet sheet(boolean fine) {
            if(fine) {
                if(close==null) close=new Sheet(this,WIDTH*2);
                return close;
            }
            if(overview==null) overview=new Sheet(this,WIDTH);
            return overview;
        }
        synchronized GlobeRivers streams() {
            if(streams==null) streams=new GlobeRivers(chart);
            return streams;
        }
        private static int contrast(int kind,int h,MapStyle.Palette palette) {
            if(kind==0) return ramp(-h/100.,BATHYMETRY_RAMPS[palette.ordinal()]);
            if(kind==2) return palette==MapStyle.Palette.HIGH_CONTRAST?0xff00baff:0xff378ed3;
            if(kind==5) return 0xfff5f7ff;
            return mix(0xff8a774b,0xffffeda4,Math.clamp(h/320.,0,1));
        }
    }

    /** Sample the chart once per printed square. Mixing only on the same
     * side of the shore keeps green out of shallow water. The high bit of
     * the terrain kind records a one-square shore on either side. */
    private static final class Sheet {
        final int width,height;
        final byte[] kinds;
        final short[] above;
        final int[] ground;
        final boolean[] litCoast;

        Sheet(Plate plate,int width) {
            this.width=width;
            height=width/2;
            kinds=new byte[width*height];
            above=new short[kinds.length];
            ground=new int[kinds.length];
            litCoast=new boolean[kinds.length];
            int n=plate.chart.size();
            boolean wrap=plate.chart.wrapped();
            for(int y=0;y<height;y++) {
                double fy=(y+.5)*n/height-.5;
                int iy=(int)Math.floor(fy),top=Math.max(0,iy)*n,bottom=Math.min(n-1,iy+1)*n;
                for(int x=0;x<width;x++) {
                    double fx=(x+.5)*n/width-.5;
                    int ix=(int)Math.floor(fx);
                    int l=ix<0?wrap?n-1:0:ix,r=ix+1<n?ix+1:wrap?0:n-1;
                    sample(plate,y*width+x,top+l,top+r,bottom+l,bottom+r,fx-ix,fy-iy);
                }
            }
            for(int y=0;y<height;y++) for(int x=0;x<width;x++) {
                int i=y*width+x;
                int l=x>0?i-1:wrap?i+width-1:i,r=x+1<width?i+1:wrap?i-width+1:i;
                int t=y>0?i-width:i,b=y+1<height?i+width:i;
                int kind=kinds[i],water=wet(kind);
                if(wet(kinds[l])!=water||wet(kinds[r])!=water||
                        wet(kinds[t])!=water||wet(kinds[b])!=water) {
                    kinds[i]|=0x80;
                    litCoast[i]=water==0?wet(kinds[l])==1||wet(kinds[t])==1
                            :wet(kinds[r])==0||wet(kinds[b])==0;
                }
                if(plate.ornaments!=null) {
                    int relief=0;
                    if(plate.shaded&&water==0) {
                        int rise=Math.max(0,above[r])-Math.max(0,above[l])
                                +Math.max(0,above[b])-Math.max(0,above[t]);
                        double slope=rise*plate.relief*width/WIDTH;
                        double step=above[i]>=95?28:12;
                        relief=slope>step?1:slope< -step?-1:0;
                    }
                    ground[i]=GlobePaint.slope(kind,above[i],relief);
                }
            }
        }

        private void sample(Plate plate,int i,int a,int b,int c,int d,double tx,double ty) {
            byte[] land=plate.land;
            double p=(1-tx)*(1-ty),q=tx*(1-ty),r=(1-tx)*ty,t=tx*ty;
            int wa=wet(land[a]),wb=wet(land[b]),wc=wet(land[c]),wd=wet(land[d]);
            double water=p*wa+q*wb+r*wc+t*wd;
            // A 384-row chart has tied pairs of rows in the small sheet.
            // Favour an island over open sea at that longitude on such a tie.
            boolean island=ty==.5&&plate.chart.size()>height&&(tx<.5?wa+wc:wb+wd)<2;
            int wet=water>.5&&!island?1:0;
            if(wa!=wet) p=0;
            if(wb!=wet) q=0;
            if(wc!=wet) r=0;
            if(wd!=wet) t=0;
            kinds[i]=land[Math.max(p,q)>=Math.max(r,t)?p>=q?a:b:r>=t?c:d];
            short[] h=plate.height;
            above[i]=(short)Math.round((p*h[a]+q*h[b]+r*h[c]+t*h[d])/(p+q+r+t)-plate.chart.sea());
            int[] paint=plate.paint;
            if(paint!=null) ground[i]=blend(paint[a],paint[b],paint[c],paint[d],p,q,r,t);
        }
    }

    private final Plate plate;
    private final MapStyle style;
    private final Sheet sheet;
    private final double[] facing;
    private final GlobeRivers streams;
    private final double detail;
    private final int channel;

    GlobeChartInk(GlobeChart chart,MapRaster.Camera camera) {
        style=camera.style();
        Plate p=last;
        if(p==null||p.chart!=chart||p.palette!=style.palette()||p.shaded!=style.hillshade()||p.relief!=style.relief())
            last=p=new Plate(chart,style);
        plate=p;
        sheet=p.sheet(camera.zoom()>=CLOSE_ZOOM);
        double cs=Math.cos(camera.yaw()),sn=Math.sin(camera.yaw()),cp=Math.cos(camera.pitch()),sp=Math.sin(camera.pitch());
        facing=new double[]{-sn*cp,sn*cp,sp,-sp,cs*cp,-cs*cp};
        double close=Math.clamp((camera.zoom()-1.85)/.30,0,1);
        detail=close*close*(3-2*close);
        streams=detail==0||chart.rivers().isEmpty()?null:plate.streams();
        channel=plate.palette==MapStyle.Palette.NATURAL&&style.river()==PlanetMapPalette.RIVER
                ?0xff284f97:style.river();
    }

    private int channelWash(int base,double u,double v,double above,boolean coast,int kind) {
        // Keep open water, ice and the illustrated ridgelines intact. Low banks
        // broaden towards sea level and where the stem meets a mapped shore.
        if(streams==null||kind==0||kind==2||kind==5||kind==6||above>=175) return base;
        double ink=streams.sample(u,v);
        if(ink<=0) return base;
        double mouth=coast?Math.clamp(1-above/25.,0,1):0;
        double strength=detail*Math.clamp((175-above)/80.,0,1);
        double core=Math.clamp((ink-.28+.16*mouth)*1.65,0,1);
        if(plate.palette!=MapStyle.Palette.NATURAL) return mix(base,channel,strength*core);
        double bank=Math.min(1,ink*3)*(1-core);
        int paper=mix(base,0xff78a372,.24*strength*bank);
        return mix(paper,channel,.72*strength*core);
    }

    private static int wet(int kind) {kind&=127;return kind==0||kind==2?1:0;}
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
    private int faceLight(int color,int face) {
        if(facing[face]>.76) return 0xff000000|color;
        return shade(color,facing[face]>.32?.88:.76);
    }

    // Only exposed rock belongs on terrace sides. Measure courses up the
    // wall and anchor the flecks in the planet's frame, independent of yaw.
    int cliff(double x,double y,double z,int face,double level) {
        if(plate.ornaments==null) return Plate.contrast(6,(int)(95+36*level),plate.palette);
        return faceLight(GlobePaint.cliff(x,y,z,level),face);
    }

    int paint(double x,double y,double z,int face) {
        return top(x,y,z,face,0);
    }

    // Latitude / pi on one quadrant of an equatorial display face, shared by
    // all four sides and both chart resolutions. The table costs 65 KiB.
    private static final int GRID=128, STRIDE=GRID+1;
    private static final float[] LATITUDE=new float[STRIDE*STRIDE];
    static {
        double step=Math.PI/(4*GRID);
        for(int y=0;y<=GRID;y++) {
            double height=Math.tan(y*step);
            for(int x=0;x<=GRID;x++)
                LATITUDE[y*STRIDE+x]=(float)(Math.atan(height*Math.cos(x*step))/Math.PI);
        }
    }

    // Each side spans exactly a quarter of the printed longitude. Return the
    // column in the low 16 bits and the row in the high 16 bits.
    private int lookup(double x,double y,double z) {
        double ax=Math.abs(x),az=Math.abs(z);
        double d=Math.max(ax,az);
        if(Math.abs(y)>=d) return exact(x,y,z);
        double t=(ax>az?z:x)/d,h=y/d;
        double along=MapProjection.warp(t,h),vertical=MapProjection.warp(h,t);
        double u=ax>az?(x>0?.75-along*.125:.25+along*.125)
                      :(z>0?.5+along*.125:(x<0?0:1)-along*.125);
        double tx=Math.abs(along)*GRID,ty=Math.abs(vertical)*GRID;
        int i=Math.min(GRID-1,(int)tx),j=Math.min(GRID-1,(int)ty);
        tx-=i;
        ty-=j;
        int k=j*STRIDE+i;
        double a=LATITUDE[k],b=LATITUDE[k+STRIDE];
        double north=a+tx*(LATITUDE[k+1]-a),south=b+tx*(LATITUDE[k+STRIDE+1]-b);
        double v=.5-Math.copySign(north+ty*(south-north),y);
        double col=u*sheet.width,row=v*sheet.height;
        // Preserve the original integer texel at every rounding boundary.
        // For f=atan(tan(pi*y/4)*cos(pi*x/4))/pi on [0,1]^2, the sum of the
        // bounds on |fxx| and |fyy| is below 1. Bilinear error is therefore
        // <= 1/(8*GRID^2), or .00489 rows at height 640. Allow for float
        // storage and the angle table error (<.000005 texels) on both axes.
        if(Math.abs(col-Math.rint(col))<.00001||Math.abs(row-Math.rint(row))<.007)
            return exact(x,y,z);
        return ((int)row<<16)|(int)col;
    }

    private int exact(double x,double y,double z) {
        var g=MapProjection.geographic(x,y,z);
        x=g.x();y=g.y();z=g.z();
        double u=.5+angle(x,z)*.5;
        double v=.5-angle(y,Math.sqrt(x*x+z*z));
        // At a pole, equivalent turns (+pi and -pi) put the same diagonal
        // a few ulps either side of a column. Break ties in texel units.
        int sx=Math.min(sheet.width-1,(int)(u*sheet.width+1e-10));
        int sy=Math.min(sheet.height-1,(int)(v*sheet.height));
        return (sy<<16)|sx;
    }

    int top(double x,double y,double z,int face,int level) {
        int uv=lookup(x,y,z);
        int sx=uv&65535,sy=uv>>>16,i=sy*sheet.width+sx;
        int kind=sheet.kinds[i]&127,base=sheet.ground[i];
        boolean shore=sheet.kinds[i]<0,water=wet(kind)==1;
        int above=sheet.above[i];
        // A raised cap may project over a lower coast at a sampled edge.
        // No beach, wave, stream or lowland symbol can sit on that lip.
        if(level>0) {
            int h=95+(level-1)*36;
            if(plate.ornaments==null) return water?Plate.contrast(6,h,plate.palette):base;
            return faceLight(water||above<85?GlobePaint.pigment(6,h):base,face);
        }
        if(shore&&style.coastlines()) {
            if(plate.ornaments==null) return style.coast();
            base=GlobePaint.strand(water,sheet.litCoast[i],style.coast());
        }
        // A stream tints the ground under the drawing, at the same pixel
        // centres as everything else, even along an edge between cube faces.
        if(streams!=null&&!water)
            base=channelWash(base,(sx+.5)/sheet.width,(sy+.5)/sheet.height,above,shore,kind);
        if(plate.ornaments==null) return base;
        if(sheet.width!=WIDTH) {sx>>=1;sy>>=1;}
        base=plate.ornaments.decorate(base,sx,sy,water,sheet.width!=WIDTH);
        return faceLight(base,face);
    }
}
