package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.List;

/** R386. What grows in an oasis: the date palms standing round the water, and the dense green under them, thinning to
 *  nothing at the desert's edge. Every block of it is a pure function of the oasis and of the column, so a chunk lays
 *  exactly its own part of a palm whose crown reaches over its edge, in whatever order the chunks are built.
 *
 *  THE PALMS stand thickest at the water and thin outward with the green ({@link Oases#green}): a site on a jittered
 *  five-block lattice holds a palm with the green's own density, and most sites near the water carry an OFFSHOOT too --
 *  a young palm at its foot, because a date palm suckers from its base and a stand of them is a clump, never a row. Each
 *  palm has its own height, its own lean (away from the water as often as not, as a palm leans toward light and away from
 *  its neighbours), a crown of nine to thirteen arching fronds on bearings of its own -- a packed head with a spear of
 *  young fronds standing out of it, and every frond bowing over until its tip hangs below that head -- and dates hanging
 *  under the crown on the tall ones. Trunks are built up block on block, and a lean steps sideways only through a block that stands on the
 *  one below it, so no part of a palm stands on air (R168).
 *
 *  THE GREEN under them: grass, tall grass and ferns where the palms are thick and the ground is damp, bushes at the
 *  fringe, and the bulrush -- R391's reed -- in a ring at the waterline. */
public final class OasisStand {
    /** A part of the stand. */
    public enum Part {TRUNK,FRONDS,DATES,GRASS,TALL_GRASS,FERN,BUSH,REED}
    /** One palm: its base column, how many trunk blocks it has, which way and how far it leans, its crown, and a key the
     *  rest of its shape is drawn from. */
    public record Palm(int x,int z,int height,double leanX,double leanZ,int fronds,long key,boolean dates) {}
    /** One block of a palm relative to the block over its base: {dx, dy, dz, part ordinal}. */
    public record Block(int dx,int dy,int dz,Part part) {}

    /** The lattice palms are sited on, in blocks, and how far a crown reaches from its trunk. */
    public static final int CELL=5,CROWN=6;
    /** THE HEAD: the blocks a crown packs round the top of the trunk before any frond leaves it, and the spear of young
     *  unopened fronds standing up out of the middle of them. A date palm's silhouette is a bare trunk with a BURST at
     *  the very top, and without this the crown starts as eight separate fronds leaving one block, which from the ground
     *  is not a burst but a spider. */
    static final int SPEAR=2;
    /** How far a frond's tip hangs BELOW the head, in blocks, at least and at most. This is the other half of the
     *  silhouette: a grown frond arches up out of the head and then bends over under its own weight until its tip is
     *  lower than its base. Without it every frond ends at or above the head and the crown is a PLATE -- which is what
     *  the rejected version was, read from the preview as "flat slabs of leaf blocks in two tiers". */
    static final double HANG_LEAST=1.4,HANG_MOST=2.8;
    /** How steeply a frond leaves the head, at least and at most, in blocks of rise a block out. Spread wide on purpose:
     *  at one narrow value every frond is at the same height a block out and the ring of them is a disc. */
    static final double LIFT_LEAST=.45,LIFT_MOST=1.75;
    /** The shortest and tallest trunk, in blocks. A date palm stands fifteen to twenty-five metres grown; these are the
     *  palms of an oasis in a game, where the tallest still has to be climbed past to be seen. */
    public static final int SHORT=5,TALL=13;
    private static final long SALT=0xDA7E_9A1CL;

    private final Oases oases;
    private final long seed;
    public OasisStand(Oases oases) {this.oases=oases;seed=oases.model().seed;}

    /** Every palm whose trunk or crown can reach the block box [minX, maxX] x [minZ, maxZ]. */
    public List<Palm> palms(int minX,int minZ,int maxX,int maxZ) {
        var out=new ArrayList<Palm>();
        int reach=CROWN+3;
        for(int cz=Math.floorDiv(minZ-reach,CELL);cz<=Math.floorDiv(maxZ+reach,CELL);cz++)
            for(int cx=Math.floorDiv(minX-reach,CELL);cx<=Math.floorDiv(maxX+reach,CELL);cx++) {
                long key=Noise.mix(seed^SALT^(long)cx*0x9E3779B97F4A7C15L^(long)cz*0xC2B2AE3D27D4EB4FL);
                site(key,cx*CELL+(int)(Noise.unit(key^1)*CELL),cz*CELL+(int)(Noise.unit(key^2)*CELL),false,out);
            }
        out.removeIf(p->p.x()+reach<minX||p.x()-reach>maxX||p.z()+reach<minZ||p.z()-reach>maxZ);
        return out;
    }
    /** A palm at a site, if the green there holds one, and its offshoot. */
    private void site(long key,int x,int z,boolean offshoot,List<Palm> out) {
        var place=oases.place(x,z);
        if(place==null||place.r()<1) return;
        // Not on the rim: the salt and the reeds are the water's edge, and a trunk standing in the salt crust would be
        // standing in brine.
        if(place.shore()<2.5) return;
        double green=oases.green(x,z);
        if(green<=.08) return;
        double chance=offshoot?1:Math.min(.95,.25+.85*green);
        if(Noise.unit(key^3)>chance) return;
        int height=offshoot?1+(int)(Noise.unit(key^4)*3)
                :SHORT+(int)Math.round((TALL-SHORT)*Math.pow(Noise.unit(key^4),.8)*(.55+.45*green));
        // Leaning: most of the lean away from the water, some of it any way at all.
        var o=place.oasis();
        double ax=x-o.wx(),az=z-o.wz(),al=Math.max(1e-6,Math.hypot(ax,az));
        double turn=(Noise.unit(key^5)-.5)*2.4;
        double dirX=(ax/al)*Math.cos(turn)-(az/al)*Math.sin(turn),dirZ=(ax/al)*Math.sin(turn)+(az/al)*Math.cos(turn);
        double lean=offshoot?0:Math.min(3,height*(.08+.22*Noise.unit(key^6)));
        // MORE fronds than the six to nine this used to carry. A grown date palm holds a hundred-odd leaves and what
        // reads from the ground is a dense head; eight is the fewest that reads as one rather than as a handful of arms.
        int fronds=offshoot?5+(int)(Noise.unit(key^7)*3):9+(int)(Noise.unit(key^7)*5);
        out.add(new Palm(x,z,height,dirX*lean,dirZ*lean,fronds,key,!offshoot&&height>=8&&Noise.unit(key^8)<.7));
        // An offshoot at the foot of most palms near the water, one or two blocks off the trunk.
        if(!offshoot&&green>.35&&Noise.unit(key^9)<.6) {
            int ox=x+(Noise.unit(key^10)<.5?-2:2),oz=z+(int)Math.round((Noise.unit(key^11)-.5)*3);
            site(Noise.mix(key^0x0FF5),ox,oz,true,out);
        }
    }

    /** Every block of a palm, relative to the block over its base. */
    public static List<Block> blocks(Palm p) {
        var out=new ArrayList<Block>();
        // THE TRUNK, block on block. Where the lean carries it into the next column it steps sideways at the same height
        // first, so every trunk block stands on the one under it or beside it and nothing is left on air -- and ONE step
        // a level: two at once (a lean both ways) left the first sideways block with air over it as well as under it, a
        // lone block beside the trunk (the SMALL smoke world's saved chunks found four).
        int x=0,z=0;
        for(int y=0;y<p.height();y++) {
            double share=Math.pow((y+1)/(double)p.height(),1.6);
            int wantX=(int)Math.round(p.leanX()*share),wantZ=(int)Math.round(p.leanZ()*share);
            if(y>0&&(x!=wantX||z!=wantZ)) {
                if(Math.abs(wantX-x)>=Math.abs(wantZ-z)) x+=Integer.signum(wantX-x); else z+=Integer.signum(wantZ-z);
                out.add(new Block(x,y-1,z,Part.TRUNK));
            }
            out.add(new Block(x,y,z,Part.TRUNK));
        }
        int top=p.height()-1;
        // THE CROWN. A date palm's silhouette is a bare trunk with a BURST at the very top, and it is built here in two
        // parts that the rejected version had neither of.
        //
        // THE HEAD first: the block over the trunk, its four neighbours at the same level, and a SPEAR of young
        // unopened fronds standing up out of the middle. That is the burst, and it is a solid thing rather than the
        // meeting point of a few arms.
        boolean grown=p.height()>3;
        out.add(new Block(x,top+1,z,Part.FRONDS));
        if(grown) {
            for(int[] d:new int[][]{{1,0},{-1,0},{0,1},{0,-1}}) out.add(new Block(x+d[0],top+1,z+d[1],Part.FRONDS));
            for(int s=1;s<=SPEAR;s++) out.add(new Block(x,top+1+s,z,Part.FRONDS));
        } else out.add(new Block(x,top+2,z,Part.FRONDS));
        // THEN THE FRONDS, each on its own bearing, arching up out of the head and bowing over under its own weight
        // until its TIP HANGS BELOW the head. The arch is set from its own two ends rather than from a fixed curvature:
        // pick how steeply it leaves ({@link #LIFT_LEAST}) and how far below the head it ends ({@link #HANG_LEAST}), and
        // the fall follows, so a frond always finishes where a frond finishes however long it is. Blocks are joined face
        // to face: where the height changes between one step and the next, the block that joins them is laid too, so no
        // part of a crown stands on air (R168).
        double start=Noise.unit(p.key()^21)*2*Math.PI;
        for(int k=0;k<p.fronds();k++) {
            double bearing=start+2*Math.PI*k/p.fronds()+(Noise.unit(p.key()^(31+k))-.5)*.7;
            // THREE TO FIVE blocks of frond, not four to eight. A date palm is a bare pole with a modest tuft on it;
            // at the longer reach the three palms of the preview grew into one leafy mass and read as a broadleaf tree.
            int length=(grown?3:2)+(int)(Noise.unit(p.key()^(41+k))*(grown?3:2));
            double lift=LIFT_LEAST+(LIFT_MOST-LIFT_LEAST)*Noise.unit(p.key()^(51+k));
            double hang=HANG_LEAST+(HANG_MOST-HANG_LEAST)*Noise.unit(p.key()^(61+k));
            // rise(s) = lift*s - fall*s*s, with fall chosen so that rise(length) is exactly -hang.
            double fall=(lift*length+hang)/(double)(length*length);
            int px=x,py=top+1,pz=z;
            for(int s=1;s<=length;s++) {
                int fx=x+(int)Math.round(Math.cos(bearing)*s),fz=z+(int)Math.round(Math.sin(bearing)*s);
                int fy=top+1+(int)Math.round(lift*s-fall*s*s);
                // More than one level of change in a step needs more than one joining block, and a drooping tip does
                // drop two at a time: the whole run between the two heights is laid over the column it left.
                while(py>fy+1) {py--;out.add(new Block(px,py,pz,Part.FRONDS));}
                while(py<fy-1) {py++;out.add(new Block(px,py,pz,Part.FRONDS));}
                if(fy<py) out.add(new Block(fx,py,fz,Part.FRONDS));
                else if(fy>py) out.add(new Block(px,fy,pz,Part.FRONDS));
                out.add(new Block(fx,fy,fz,Part.FRONDS));
                px=fx;py=fy;pz=fz;
            }
        }
        // THE DATES, hanging on their strands among the frond bases just under the crown, on the side the palm leans to.
        if(p.dates()) {
            for(int k=0;k<3;k++) {
                double bearing=start+2*Math.PI*k/3+.4;
                int dx=x+(int)Math.round(Math.cos(bearing)),dz=z+(int)Math.round(Math.sin(bearing));
                if(dx==x&&dz==z) continue;
                out.add(new Block(dx,top,dz,Part.DATES));
            }
        }
        return out;
    }

    /** What grows on the ground at a column of an oasis, or null: the reeds at the waterline, and under and between the
     *  palms grass, tall grass, ferns and, at the fringe, bushes, as dense as the green. */
    public Part ground(int x,int z) {
        var place=oases.place(x,z);
        if(place==null) return null;
        long key=Noise.mix(seed^SALT^0x6A7L^(long)x*0x9E3779B97F4A7C15L^(long)z*0xC2B2AE3D27D4EB4FL);
        double u=Noise.unit(key);
        // In the shallows a reed stands IN the water, where the pond is one block deep; the decoration asks the water.
        if(place.r()<1) return place.shore()>-2.5&&u<.45?Part.REED:null;
        // The reed bed: a ring at the waterline, broken where the salt has crusted the ground white.
        if(place.shore()<3.2&&!oases.salt(x,z)) return u<.55?Part.REED:null;
        double green=oases.green(x,z);
        if(green<=.03||u>green*1.1) return null;
        double kind=Noise.unit(key^1);
        if(green<.25) return kind<.6?Part.BUSH:Part.GRASS;
        if(kind<.45) return Part.GRASS;
        if(kind<.7) return Part.TALL_GRASS;
        if(kind<.9) return Part.FERN;
        return Part.BUSH;
    }
}
