package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/** R204, second pass. The tidal creeks that wind through a sabkha: the channels the spring tide floods it by and drains
 *  it back through, cut into the plain and joined to the sea.
 *
 *  A creek is where water running off the flat collects, so each one is traced the way the water goes: from a head on
 *  the planed plain ({@link Sabkhas#plain}) down the steepest fall of the ground to the sea, a couple of blocks a step,
 *  carrying some of its heading from step to step and turning with a slow wander. The trace reads the ground as the
 *  sampler builds it without creeks, so no creek sees another. A head whose water never reaches the sea (a pit, a rise
 *  or a river in the way) makes no creek at all. Heads on neighbouring ground fall the same way and draw together, so
 *  creeks branch where their traces meet as tidal channels do, rather than being laid out as a pattern.
 *
 *  The bed falls the whole way from a shallow gully at the head to under a metre below the sea at the mouth, so from
 *  where it first dips under the sea to the mouth it lies under the sea all the way: every drop of water in a creek is
 *  joined to the sea along its own channel, whatever ground it crosses. The channel widens seaward, and its banks rise
 *  to the plain at about half a metre a block. Carved in the sampler ({@link #carve}), so the water, the biome and the
 *  sabkha rule all see the creek the game builds.
 *
 *  Renders rejected: a wander carried into the heading, which curled traces into spirals that stalled on the flat; heads
 *  ten to a 96-block tile, which combed VERY_LARGE's plain with dozens of parallel creeks; an uncapped flood through the
 *  water over uncreeked ground to decide where a trace met the sea, which took minutes of VERY_LARGE's census; and, with
 *  only the coarse water body to decide it, a CUBE creek running into the enclosed lake a coarse cell of sea shares.
 *
 *  Geometry is in each face's own metres, so on a cube every copy of a face in the block net carves the same creek,
 *  and a creek that would leave its face is not made. Traces are grouped in tiles and read through buckets, each built
 *  once on first use and identical whichever thread builds it. */
final class SabkhaCreeks {
    /** Blocks a side of the tile heads are drawn in, and of the bucket a column reads its creeks from. */
    static final int TILE=256,BUCKET=32;
    /** Blocks a trace steps, and the most steps before a head that has not reached the sea is given up. */
    static final double STEP=2.5;
    static final int STEPS=120;
    /** Widest a channel gets either side of its line, and the blocks its banks take to climb out onto the plain. */
    static final double HALF_WIDTH=3.2,BANK=.55,REACH=HALF_WIDTH+4.5/BANK;
    /** The plain a head must stand on, and the heights over the sea it may stand at. */
    static final double HEAD_PLAIN=.6,HEAD_LOW=.2,HEAD_HIGH=2.2;
    /** Heads tried in a tile: most stand on ground that is not the plain, or too near the water to drain far. */
    static final int HEADS=12;
    /** Blocks a head must stand from a creek already traced to start its own, and blocks from a creek edge a trace joins it. */
    static final double SPACING=36,JOIN=2.5;
    /** Lattice columns a flood from a creek's mouth walks before it takes the water for the sea: a body of water about 250
     *  blocks across. */
    static final int SEA_CAP=1<<14;
    /** A traced creek, from head to mouth: face metres, and for each point the bed height and half width. */
    record Creek(int face,float[] x,float[] z,float[] bed,float[] half,float minX,float minZ,float maxX,float maxZ) {}
    private record Segment(Creek creek,int i) {}
    private static final Segment[] NONE=new Segment[0];

    private final PlanetModel model;
    private final Sabkhas sabkhas;
    private final int sea,side;
    private final ConcurrentHashMap<Long,List<Creek>> tiles=new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long,Segment[]> buckets=new ConcurrentHashMap<>();
    SabkhaCreeks(PlanetModel model,Sabkhas sabkhas) {
        this.model=model;this.sabkhas=sabkhas;this.sea=model.config.seaLevel();this.side=model.config.side();
    }
    private static long key(int face,int x,int z) {return ((long)face<<58)^((long)(x&0x1FFFFFFF)<<29)^(z&0x1FFFFFFF);}

    /** The ground at (face, u, v) with the creeks cut into it. {@code h} is the column's planed height. */
    double carve(int face,double u,double v,double h) {
        double lx=(u+1)*.5*side,lz=(v+1)*.5*side;
        Segment[] near=bucket(face,(int)Math.floor(lx/BUCKET),(int)Math.floor(lz/BUCKET));
        double out=h;
        for(var seg:near) {
            var c=seg.creek();int i=seg.i();
            double ax=c.x()[i],az=c.z()[i],bx=c.x()[i+1],bz=c.z()[i+1];
            double dx=bx-ax,dz=bz-az,len2=dx*dx+dz*dz;
            double t=len2==0?0:Noise.clamp(((lx-ax)*dx+(lz-az)*dz)/len2,0,1);
            double px=ax+t*dx-lx,pz=az+t*dz-lz,d=Math.sqrt(px*px+pz*pz);
            double half=Noise.lerp(c.half()[i],c.half()[i+1],t);
            if(d>=half+REACH) continue;
            double bed=Noise.lerp(c.bed()[i],c.bed()[i+1],t);
            // A rounded floor across the middle of the channel and a straight bank out of it.
            double across=d<half*.6?bed:d<half?bed+.35*Noise.smooth((d-half*.6)/(half*.4)):bed+.35+(d-half)*BANK;
            out=Math.min(out,across);
        }
        return out;
    }
    /** Every creek segment whose reach touches the bucket, gathered from the tiles close enough to hold its head. */
    private Segment[] bucket(int face,int bx,int bz) {
        long k=key(face,bx,bz);
        var held=buckets.get(k);
        if(held!=null) return held;
        if(buckets.size()>1<<16) buckets.clear();
        double minX=bx*BUCKET-REACH,minZ=bz*BUCKET-REACH,maxX=(bx+1)*BUCKET+REACH,maxZ=(bz+1)*BUCKET+REACH;
        int span=(int)Math.ceil((STEPS*STEP+REACH+BUCKET)/TILE);
        int tx=Math.floorDiv(bx*BUCKET,TILE),tz=Math.floorDiv(bz*BUCKET,TILE);
        var found=new ArrayList<Segment>();
        for(int dz=-span;dz<=span;dz++) for(int dx=-span;dx<=span;dx++) {
            for(var c:tile(face,tx+dx,tz+dz)) {
                if(c.maxX()<minX||c.minX()>maxX||c.maxZ()<minZ||c.minZ()>maxZ) continue;
                for(int i=0;i+1<c.x().length;i++) {
                    double sx0=Math.min(c.x()[i],c.x()[i+1]),sx1=Math.max(c.x()[i],c.x()[i+1]);
                    double sz0=Math.min(c.z()[i],c.z()[i+1]),sz1=Math.max(c.z()[i],c.z()[i+1]);
                    if(sx1<minX||sx0>maxX||sz1<minZ||sz0>maxZ) continue;
                    found.add(new Segment(c,i));
                }
            }
        }
        var built=found.isEmpty()?NONE:found.toArray(NONE);
        var raced=buckets.putIfAbsent(k,built);
        return raced==null?built:raced;
    }
    /** The creeks whose heads lie in one tile of a face. Heads are tried from the highest ground down, so the first creeks
     *  traced are the longest; a later head that starts within {@link #SPACING} blocks of a creek already traced is not
     *  tried, and a later trace that comes within {@link #JOIN} blocks of one joins it there as a tributary. A trace that
     *  neither reaches the sea nor joins a creek that does makes nothing. */
    List<Creek> tile(int face,int tx,int tz) {
        if(tx<0||tz<0||tx*TILE>=side||tz*TILE>=side) return List.of();
        long k=key(face,tx,tz);
        var held=tiles.get(k);
        if(held!=null) return held;
        if(tiles.size()>1<<12) tiles.clear();
        var built=new ArrayList<Creek>(4);
        // The plain is a coarse field: a tile where none of nine points sees any of it grows nothing.
        boolean plain=false;
        for(int j=0;j<=2&&!plain;j++) for(int i=0;i<=2&&!plain;i++)
            plain=sabkhas.plain(face,2*(tx+i*.5)*TILE/side-1,2*(tz+j*.5)*TILE/side-1)>0;
        if(plain) {
            var heads=new ArrayList<double[]>();
            for(int n=0;n<HEADS;n++) {
                long h=Noise.mix(model.seed^0x5AB6E1L^k*31+n);
                double hx=(tx+(h&0xFFFF)/65536.0)*TILE,hz=(tz+((h>>>16)&0xFFFF)/65536.0)*TILE;
                if(hx<8||hz<8||hx>side-8||hz>side-8) continue;
                var s=raw(face,hx,hz);
                double start=s.height()-sea;
                if(start<HEAD_LOW||start>HEAD_HIGH||Double.isFinite(s.water())||s.channelDistance()<3) continue;
                if(sabkhas.plain(face,2*hx/side-1,2*hz/side-1)<HEAD_PLAIN) continue;
                heads.add(new double[]{hx,hz,s.height(),h});
            }
            heads.sort((a,b)->Double.compare(b[2],a[2]));
            for(var head:heads) {
                boolean crowded=false;
                for(var c:built) if(nearest(c,head[0],head[1])[0]<SPACING) crowded=true;
                if(crowded) continue;
                var creek=trace(face,head[0],head[1],head[2],(long)head[3],built);
                if(creek!=null) built.add(creek);
            }
        }
        List<Creek> result=List.copyOf(built);
        var raced=tiles.putIfAbsent(k,result);
        return raced==null?result:raced;
    }
    /** Blocks from (x, z) to a creek's line, and its bed and half width at the nearest point. */
    private static double[] nearest(Creek c,double x,double z) {
        double best=Double.MAX_VALUE,bed=0,half=0;
        for(int i=0;i+1<c.x().length;i++) {
            double ax=c.x()[i],az=c.z()[i],dx=c.x()[i+1]-ax,dz=c.z()[i+1]-az,len2=dx*dx+dz*dz;
            double t=len2==0?0:Noise.clamp(((x-ax)*dx+(z-az)*dz)/len2,0,1);
            double d=Math.hypot(ax+t*dx-x,az+t*dz-z);
            if(d<best) {best=d;bed=Noise.lerp(c.bed()[i],c.bed()[i+1],t);half=Noise.lerp(c.half()[i],c.half()[i+1],t);}
        }
        return new double[]{best,bed,half};
    }
    private PlanetModel.Sample raw(int face,double lx,double lz) {
        return model.sampleUncreeked(face,2*lx/side-1,2*lz/side-1);
    }
    /** One head's trace to the sea or to a creek already traced, or null. */
    private Creek trace(int face,double x,double z,double headHeight,long hash,List<Creek> built) {
        var xs=new ArrayList<double[]>();xs.add(new double[]{x,z});
        double start=headHeight-sea;
        double hx=0,hz=0,phase=(hash>>>40&0xFFF)/64.0;
        double here=start,lowest=start,endBed=sea-.85,endHalf=HALF_WIDTH,ground=headHeight;int stalled=0,beyond=-1;boolean joined=false;
        for(int step=0;step<STEPS;step++) {
            // The fall read forward from the ground already sampled here, two samples a step and not four.
            double gx=(raw(face,x+2,z).height()-ground)*.75;
            double gz=(raw(face,x,z+2).height()-ground)*.75;
            double g=Math.hypot(gx,gz);
            // Down the ground's fall, and where the flat is too level to say, toward the nearest open sea, the way the
            // water goes over a mudflat with no fall to follow.
            double sx=sabkhas.toOpenSeaFace(face,x+8,z)-sabkhas.toOpenSeaFace(face,x-8,z),sz=sabkhas.toOpenSeaFace(face,x,z+8)-sabkhas.toOpenSeaFace(face,x,z-8);
            double sl=Math.hypot(sx,sz),fall=Noise.clamp(g/.03,0,1);
            double dx=(g>1e-6?-gx/g*fall:0)+(sl>1e-6?-sx/sl*(1-fall):0),dz=(g>1e-6?-gz/g*fall:0)+(sl>1e-6?-sz/sl*(1-fall):0);
            if(hx!=0||hz!=0) {dx=.45*dx+.55*hx;dz=.45*dz+.55*hz;}
            double len=Math.hypot(dx,dz);
            if(len<1e-6) return null;
            hx=dx/len;hz=dz/len;
            // The wander: a turn of the step off the heading, never carried into it, so a creek on an even grade meanders
            // about its fall line instead of curling away from it; two lengths, so no bend repeats the one before.
            double turn=.5*Noise.value(model.seed^0x5AB6E2L,step*STEP/23.0+phase,0,phase)+.45*Noise.value(model.seed^0x5AB6E3L,step*STEP/71.0+phase,0,phase);
            double c=Math.cos(turn),s=Math.sin(turn);
            x+=(hx*c-hz*s)*STEP;z+=(hx*s+hz*c)*STEP;
            if(x<4||z<4||x>side-4||z>side-4) return null;
            var at=raw(face,x,z);ground=at.height();
            if(at.channelDistance()<1.5) return null;
            // A creek already traced: this one is its tributary, and ends at the junction on its bed.
            if(step>=2) for(var other:built) {
                double[] near=nearest(other,x,z);
                if(near[0]<JOIN+near[2]) {joined=true;endBed=Math.min(near[1],here+sea-.3);endHalf=Math.max(1.9,near[2]*.6);break;}
            }
            xs.add(new double[]{x,z});
            if(joined) break;
            here=at.height()-sea;
            // The sea: water at its level in a body of coarse water that holds open sea (an estuary or a bay joined to it), and
            // not a hollow the sampler flooded inland. Within a cell of open sea that is enough; farther off, a flood through
            // the water over the ground without creeks (the rule's own flood reads the creeks being traced) must not find it a
            // closed body: a trace on CUBE ran into the enclosed lake a few hundred blocks inland that a coarse cell of sea
            // shares. The flood is capped, and one too large to walk is taken for the sea: uncapped it took minutes of
            // VERY_LARGE's census on broad water, once for every head that reached it. The rule decides whether a creek's
            // water is sabkha.
            if(beyond<0&&at.height()<sea-.2&&Double.isFinite(at.water())&&at.water()<=sea+.01) {
                if(!sabkhas.seaBodyFace(face,x,z)) return null;
                if(sabkhas.toOpenSeaFace(face,x,z)>model.config.cellWidth()&&sea(face).closed(x,z)) return null;
                beyond=step;
            }
            if(beyond>=0&&step-beyond>=4) break;
            if(here>start+.7) return null;
            if(here<lowest-.02) {lowest=here;stalled=0;} else if(++stalled>30) return null;
            if(step==STEPS-1) return null;
        }
        // A head a few steps from the water drains straight into it: a runnel, not a creek.
        int n=xs.size();
        if(joined?n<10:beyond<12) return null;
        // Stored from the head, with the length along it for the bed and the width.
        float[] px=new float[n],pz=new float[n],bed=new float[n],half=new float[n];
        double along=0,length=(n-1)*STEP,drop=joined?length:Math.min(length,90);
        float minX=Float.MAX_VALUE,minZ=Float.MAX_VALUE,maxX=-Float.MAX_VALUE,maxZ=-Float.MAX_VALUE;
        for(int i=0;i<n;i++) {
            px[i]=(float)xs.get(i)[0];pz[i]=(float)xs.get(i)[1];
            double t=Noise.smooth(Noise.clamp(along/drop,0,1));
            bed[i]=(float)Noise.lerp(headHeight-.3,endBed,t);
            double wide=1.9+(HALF_WIDTH-1.9)*Noise.smooth(Noise.clamp(along/150,0,1));
            half[i]=(float)(joined?Math.min(wide,Noise.lerp(wide,endHalf,t)):wide);
            minX=Math.min(minX,px[i]);maxX=Math.max(maxX,px[i]);minZ=Math.min(minZ,pz[i]);maxZ=Math.max(maxZ,pz[i]);
            along+=STEP;
        }
        return new Creek(face,px,pz,bed,half,minX-(float)REACH,minZ-(float)REACH,maxX+(float)REACH,maxZ+(float)REACH);
    }

    private final RawSea[] seas=new RawSea[6];
    private RawSea sea(int face) {
        synchronized(seas) {
            if(seas[face]==null) seas[face]=new RawSea(face);
            return seas[face];
        }
    }
    /** {@link SeaFlood}'s walk over the ground the sampler builds without creeks, in a face's own metres, capped at
     *  {@link #SEA_CAP} lattice columns. */
    private final class RawSea extends LatticeWalk {
        private final int face;
        RawSea(int face) {super(2,0,SEA_CAP);this.face=face;}
        private boolean water(int x,int z) {
            if(x<0||z<0||x>=side||z>=side) return false;
            var s=raw(face,x+.5,z+.5);
            return s.height()<sea&&Double.isFinite(s.water())&&s.water()<=sea+.01;
        }
        @Override boolean passable(int x,int z) {return water(x,z);}
        @Override boolean crossing(int x0,int z0,int x1,int z1) {return water((x0+x1)/2,(z0+z1)/2);}
        @Override boolean goal(int x,int z) {return sabkhas.openSeaFace(face,x+.5,z+.5);}
        @Override double distance(int x,int z) {return sabkhas.toOpenSeaFace(face,x+.5,z+.5);}
        /** Whether the water at (x, z) is a closed body: every lattice column beside it that holds water was walked to its
         *  last column without reaching open sea. */
        boolean closed(double x,double z) {
            int lx=floor((int)Math.floor(x)),lz=floor((int)Math.floor(z));boolean any=false;
            for(int dz=0;dz<=step;dz+=step) for(int dx=0;dx<=step;dx+=step) {
                if(!passable(lx+dx,lz+dz)) continue;
                any=true;
                if(walk(lx+dx,lz+dz)!=APART) return false;
            }
            return any;
        }
    }
}
