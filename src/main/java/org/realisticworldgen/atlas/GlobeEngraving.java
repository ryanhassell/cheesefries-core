package org.realisticworldgen.atlas;

import static org.realisticworldgen.atlas.MapRaster.mix;
import static org.realisticworldgen.atlas.MapRaster.shade;

/** The natural globe's ink and wash, evaluated on the survey mesh itself.
 * Coordinates are in the planet chart, independent of projection, zoom and frame.
 * The nine samples are scratch for one cell, never a second map or a texture. */
final class GlobeEngraving {
    private static final int PAPER=0xfff5e4b7, PEN=0xff493e30, PINE=0xff274e41;
    private final int side,sea;
    private final MapStyle style;
    private final double nib;
    private final int[] paint=new int[9],water=new int[9],height=new int[9];
    private int gx=Integer.MIN_VALUE,gz,seed;
    private double left,top,width;
    private boolean wood,peak,ice;

    GlobeEngraving(int side,int sea,MapStyle style,double across) {
        this.side=side;
        this.sea=sea;
        this.style=style;
        nib=Math.clamp(.78/across,.016,.115);
    }

    int wash(AtlasSample s) {
        int base=MapRaster.color(s,MapRaster.Layer.RELIEF,style,sea);
        if(s.has(AtlasSample.SNOW)) return mix(base,0xffecede1,.7);
        if(s.has(AtlasSample.WATER)) {
            if(s.has(AtlasSample.RIVER)||s.has(AtlasSample.LAKE)) return mix(base,0xff438d94,.46);
            double depth=s.has(AtlasSample.DEPTH_KNOWN)?Math.clamp((s.height()-s.floor())/85.,0,1):.54;
            return mix(base,mix(0xff509eab,0xff174c70,depth),.81);
        }
        int ground=mix(base,0xffdcb971,.32);
        if(wooded(s)) ground=mix(ground,0xff5a8552,.61);
        if(s.has(AtlasSample.RIVER)) return mix(ground,style.river(),.32);
        return mix(ground,0xffad7951,Math.clamp((s.height()-sea-55)/220.,0,.72));
    }

    private static boolean wooded(AtlasSample s) {
        String id=s.biome();
        return id.contains("forest")||id.contains("taiga")||id.contains("jungle")||id.contains("grove")
                ||id.contains("woodland");
    }

    boolean bound(int x,int z) {return x==gx&&z==gz;}
    void bind(int x,int z,double blockX,double blockZ,double blocks,AtlasSample s) {
        gx=x;gz=z;
        left=(blockX/side+.5)*1024;
        top=(blockZ/side+.5)*512;
        width=blocks/side*1024;
        seed=hash(x,z);
        wood=wooded(s);
        peak=s.height()-sea>115||s.biome().contains("peak")||s.biome().contains("mountain");
        ice=s.has(AtlasSample.SNOW);
    }
    void neighbour(int i,int pigment,AtlasSample sample) {
        paint[i]=pigment;
        water[i]=sample!=null&&sample.has(AtlasSample.WATER)?1:0;
        height[i]=sample==null?0:Math.max(0,sample.height()-sea);
    }

    int ink(double u,double v,double light,boolean edge) {
        // Round the staircase only between four measured centres. Sparse margins
        // keep the exact mesh edge and cannot borrow a colour from an unknown cell.
        u=Math.clamp(u,0,1);v=Math.clamp(v,0,1);
        int a=u<.5?3:5,b=v<.5?1:7,c=a+b-4;
        double x=Math.abs(u-.5),y=Math.abs(v-.5);
        boolean known=paint[a]!=0&&paint[b]!=0&&paint[c]!=0;
        double wa=x*(1-y),wb=y*(1-x),wc=x*y,mid=(1-x)*(1-y);
        double wet=known?mid*water[4]+wa*water[a]+wb*water[b]+wc*water[c]:water[4];
        double coast=Math.abs(wet-.5);
        if(style.coastlines()&&(known?coast<nib:edge)) return style.coast();
        int ocean=wet>.5?1:wet<.5?0:water[4];
        int base=paint[4];
        if(known) {
            // Mix only on the same side of the waterline. Islands and narrow
            // channels retain their sampled centres, even with four unlike neighbours.
            double p=water[4]==ocean?mid:0,q=water[a]==ocean?wa:0;
            double r=water[b]==ocean?wb:0,t=water[c]==ocean?wc:0;
            base=blend(base,paint[a],paint[b],paint[c],p,q,r,t);
        }
        int ix=(int)Math.floor(left+u*width),iy=(int)Math.floor(top+v*width*.5);
        if(ocean==1) {
            if(coast<.115) base=mix(base,0xff153f57,.54);
            else if(coast<.235) base=mix(base,0xff87c9c2,.44);
            else if(!ice) base=waves(ix,iy,base);
        } else if(coast<.15) base=mix(base,PEN,.56);
        else if(coast<.24) base=mix(base,PAPER,.48);
        else {
            double h=known?mid*height[4]+wa*height[a]+wb*height[b]+wc*height[c]:height[4];
            if(h>26&&h%42<3) base=mix(base,0xff735130,.36);
            if(h>62&&light<.995&&((ix+2*iy)&7)==0) base=mix(base,PEN,.27);
            if((seed&3)!=0&&(peak||wood)) {
                int sx=(int)(u*16)-6-((seed>>>4)&3),sy=(int)(v*8)-3-((seed>>>6)&1);
                if(peak) base=mountain(sx,sy,base);
                else if((seed&8)!=0||Math.abs(sx)<=2) base=grove(sx,sy,base);
            }
        }
        return shade(base,1+(light-1)*.63);
    }

    static int blend(int a,int b,int c,int d,double p,double q,double r,double t) {
        double norm=1/(p+q+r+t);
        int result=0xff000000;
        for(int shift=0;shift<=16;shift+=8)
            result|=(int)((((a>>>shift)&255)*p+((b>>>shift)&255)*q+((c>>>shift)&255)*r+((d>>>shift)&255)*t)*norm+.5)<<shift;
        return result;
    }

    static int hash(int x,int z) {
        int h=x*0x9e3779b9+z*0x51ed270b;
        h=(h^(h>>>16))*0x7feb352d;
        return h^(h>>>15);
    }
    // Short broken double strokes, staggered along parallels. The run length
    // divides a full turn, so strokes continue across the back meridian.
    static int waves(int x,int y,int base) {
        int row=y>>3;
        x+=hash(0,row)&31;
        int n=hash((x>>5)&31,row);
        int dx=(x&31)-((n>>>6)&15),dy=(y&7)-2-((n>>>10)&3);
        if(dx<0||dx>7+(n&7)) return base;
        int crest=((dx+((n>>>3)&7))&7)<4?0:1;
        if(dy==crest) return mix(base,0xffa3dad2,.43);
        if(dy==crest+2&&dx>2&&dx<8) return mix(base,0xff0d3953,.55);
        return base;
    }
    static int mountain(int x,int y,int base) {
        int slope=Math.abs(x),row=y+3;
        if(row<0||row>5||slope>row) return base;
        if(slope==row) return PEN;
        if(row<=2||row==3&&x==-1) return 0xfffff3ce;
        return x<0?0xffe5bf7e:((x+row)&1)==0?0xff795335:0xffac7549;
    }
    static int grove(int x,int y,int base) {
        if(x<-2) {x+=4;y--;} else if(x>2) {x-=4;y-=2;}
        if(y==2&&x==0) return PEN;
        if(y< -3||y>1||Math.abs(x)>(y+3)/2) return base;
        return x<0?0xff79964e:PINE;
    }
}
