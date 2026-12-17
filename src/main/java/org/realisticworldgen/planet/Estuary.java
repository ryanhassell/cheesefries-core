package org.realisticworldgen.planet;

/** RT-9, T21 estuary: a FLOODING rule over ground that is already there. Nothing is dug and no width law is drawn.
 *
 *  At a river mouth that lays no delta plain (a drowned steep coast, a ria), the sea reaches inland over whatever low
 *  ground the valley floor and the coast already hold. A column floods when its ground lies below {@code sea + TIDE}
 *  (TIDE 1 to 2 blocks, one number per mouth) and is 4-connected to the sea through such columns; the width of the
 *  estuary is then the width of the drowned floor and nothing else. The columns just above the tide band that touch the
 *  flooded set are the salt-marsh edge.
 *
 *  This class is the pure law over a raster of ground heights. It moves no ground: the raster is only read. What the
 *  law yields is a SUPPLY field, 0 to 1, that the wetland system reads as bay water ({@link Wetlands}): the mud flats
 *  and salt marsh are what that system makes of low ground with water at its feet, so the vertical decision (which
 *  block is tide band and which is marsh edge) is made on the finished ground there, not drawn here.
 *
 *  Honest limit: ground below the waterline is already sea (the sampler floods every column at or under sea level), so
 *  the new content of the rule is the tide band and its connected marsh edge, not extra water. */
public final class Estuary {
    private Estuary() {}
    /** The tide band's height range above the waterline, in blocks. */
    public static final double TIDE_MIN=1,TIDE_MAX=2;
    /** How far above the tide band the salt-marsh edge is looked for, in blocks. */
    public static final double MARSH_EDGE=1;
    /** Raster cell kinds. */
    public static final byte NONE=0,FLOOD=1,MARSH=2;
    /** The mean supply the marsh edge carries against a flooded flat's 1. */
    static final double MARSH_SUPPLY=.6;
    /** Ground this far under the waterline carries no mud supply: the deep sea stays sea. A flat fades in over FADE. */
    static final double DEEP=1.5,FADE=1.5;

    /** This mouth's tide, a block or two, from its own key. */
    public static double tide(long key) {return TIDE_MIN+(TIDE_MAX-TIDE_MIN)*Noise.unit(key^0x71DE5EEDL);}

    /** The labelled raster of one mouth: {@code w x h} cells of {@code step} grid cells, the seed (the mouth's own cell) at
     *  the centre. {@code ground} is the read-only height raster the labels came from. */
    public record Mask(int w,int h,double step,double tide,double[] ground,byte[] kind,float[] supply) {
        public int count(byte k) {int n=0;for(byte b:kind) if(b==k) n++;return n;}
        public boolean empty() {return count(FLOOD)==0;}
        /** The supply at a raster-fractional position, bilinear so the edge is a ramp and not a staircase of cells. */
        public double supplyAt(double fx,double fz) {
            if(fx<0||fz<0||fx>w-1||fz>h-1) return 0;
            int x=(int)Math.floor(fx),z=(int)Math.floor(fz);
            int x1=Math.min(x+1,w-1),z1=Math.min(z+1,h-1);
            double tx=fx-x,tz=fz-z;
            double a=supply[z*w+x],b=supply[z*w+x1],c=supply[z1*w+x],d=supply[z1*w+x1];
            return (a*(1-tx)+b*tx)*(1-tz)+(c*(1-tx)+d*tx)*tz;
        }
    }

    /** The law. {@code allowed[i]} says the cell is inside the search window (finite ground and within the mouth's ragged
     *  reach); a cell outside it is never flooded. The flooded set is the 4-connected component, through allowed cells
     *  with ground below {@code sea + tide}, that holds the seed. No seed under the waterline means no estuary.
     *  A stack-free scan: the frontier is an int array used as a queue. */
    public static Mask label(double[] ground,boolean[] allowed,int w,int h,double step,int sea,double tide,int seedX,int seedZ) {
        byte[] kind=new byte[w*h];float[] supply=new float[w*h];
        int seed=-1;
        // The nearest allowed cell to the seed that is under the waterline: the mouth stands in the sea, but the raster cell
        // under its exact centre may sit a hair above it on a flat coast.
        double best=Double.POSITIVE_INFINITY;
        for(int dz=-3;dz<=3;dz++) for(int dx=-3;dx<=3;dx++) {
            int x=seedX+dx,z=seedZ+dz;
            if(x<0||z<0||x>=w||z>=h) continue;
            int i=z*w+x;
            if(!allowed[i]||!(ground[i]<=sea)) continue;
            double d=dx*dx+dz*dz;
            if(d<best) {best=d;seed=i;}
        }
        if(seed<0) return new Mask(w,h,step,tide,ground,kind,supply);
        double flood=sea+tide;
        int[] queue=new int[w*h];int head=0,tail=0;
        queue[tail++]=seed;kind[seed]=FLOOD;
        while(head<tail) {
            int i=queue[head++],x=i%w,z=i/w;
            if(x>0) tail=take(ground,allowed,kind,queue,tail,i-1,flood);
            if(x<w-1) tail=take(ground,allowed,kind,queue,tail,i+1,flood);
            if(z>0) tail=take(ground,allowed,kind,queue,tail,i-w,flood);
            if(z<h-1) tail=take(ground,allowed,kind,queue,tail,i+w,flood);
        }
        // The marsh edge: allowed ground not flooded, within MARSH_EDGE above the tide band, touching the flooded set.
        double edge=flood+MARSH_EDGE;
        for(int z=0;z<h;z++) for(int x=0;x<w;x++) {
            int i=z*w+x;
            if(kind[i]==FLOOD||!allowed[i]||!(ground[i]<edge)) continue;
            if(x>0&&kind[i-1]==FLOOD||x<w-1&&kind[i+1]==FLOOD||z>0&&kind[i-w]==FLOOD||z<h-1&&kind[i+w]==FLOOD) kind[i]=MARSH;
        }
        for(int i=0;i<kind.length;i++) {
            if(kind[i]==FLOOD) supply[i]=(float)Noise.clamp((ground[i]-(sea-DEEP))/FADE,0,1);
            else if(kind[i]==MARSH) supply[i]=(float)MARSH_SUPPLY;
        }
        return new Mask(w,h,step,tide,ground,kind,supply);
    }
    private static int take(double[] ground,boolean[] allowed,byte[] kind,int[] queue,int tail,int i,double flood) {
        if(kind[i]!=NONE||!allowed[i]||!(ground[i]<flood)) return tail;
        kind[i]=FLOOD;queue[tail++]=i;return tail;
    }
}
