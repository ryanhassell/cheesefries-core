package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.List;

/** VX-7 (design section 10, and 2.3's bands by depth below the old surface). Regional ash beds: the fallout of the big explosive
 *  volcanoes (stratovolcanoes and calderas) that lies as thin marker beds in the cuts of the country far from any cone: a river gorge,
 *  a sea cliff, a scarp shows a few pale layers of tephra between its ordinary rock. Pure, no Minecraft classes: a function of the
 *  sources, a position and a height; {@code VolcanoColumn.ashBed} turns a {@link Bed} into a vanilla block.
 *
 *  <p>Each source lays ONE sequence of beds (a hash of its seed): the k-th bed lies {@code start[k]} blocks under the source's old
 *  surface {@code ref(x, z)} (a plane of its region, warped by 700-block noise), 5 to 21 blocks below the one before it, 1 to 3 blocks
 *  thick. A bed is a function of height under that old surface only, so it drapes the country parallel to it and a cut shows it as a
 *  level line, the same bed on both walls of a gorge; the fine warp ({@link Volcanoes#BAND_WARP}) keeps it from being a ruled line.
 *  Fallout thins with distance: past the cone's own ground a bed is full thickness and almost every bed is there; at the far edge
 *  ({@link #FAR_BASE} radii, more for a silicic source) only one bed in seven is left and it is one block thick. The beds near the
 *  cone are coarse (gravel, tuff), the far ones fine (ash, pale calcite), and any bed older than {@link #WELD_DEPTH} blocks under the
 *  surface is welded to tuff. */
public final class AshBeds {
    /** What a bed is. */
    public enum Bed {ASH,TUFF,GRAVEL,CALCITE}

    /** A source reaches {@code radius * (FAR_BASE + FAR_SILICA * silica)} from its centre; its own ground ends at the edifice's reach. */
    public static final double FAR_BASE=5,FAR_SILICA=4;
    /** The old surface stands this many blocks over the sea at the source's centre, swinging by +-{@link #REF_SWING} over {@link #REF_LENGTH} blocks. */
    public static final int REF_RISE=220;
    public static final double REF_SWING=30,REF_LENGTH=700;
    /** Beds go this deep under the old surface; a bed is 5 to 21 blocks under the one above it, 1 to 3 blocks thick. */
    public static final int DEPTH_MAX=320,GAP_MIN=5,GAP_SPAN=17,THICK_MAX=3;
    /** Beds deeper than this under the old surface are welded to tuff. */
    public static final int WELD_DEPTH=60;
    /** The share of beds left, and of thickness kept, at the far edge. */
    public static final double FAR_PRESENT=.15,FAR_THIN=.5;
    /** The distance to a source is stretched by +-this share over {@link #RAG_LENGTH} blocks, so the line between two sources' fallout is never straight. */
    public static final double RAG=.12,RAG_LENGTH=350;

    /** One source's bed sequence. {@code start[k]} is the depth under the old surface of the top of bed k, {@code thick[k]} its full thickness,
     *  {@code present[k]} and {@code kind[k]} two draws in 0 to 1 (whether the far field still has it, and what it is made of). */
    record Sequence(int[] start,int[] thick,double[] present,double[] kind) {}
    private record Source(int face,double x,double z,double near,double far,long seed,double silica,Sequence seq) {}
    /** The fallout at a column: its source's sequence, how far out (0 at the cone's own ground to 1 at the far edge), the old surface there, and the silica. */
    public record Fall(long seed,double silica,double u,double ref,Sequence seq) {}

    private final List<Source> sources;
    private final int sea;

    public AshBeds(List<Volcanoes.Edifice> edifices,int seaLevel) {
        sea=seaLevel;
        var out=new ArrayList<Source>();
        for(var e:edifices) {
            if(e.kind()!=Volcanoes.Kind.STRATO&&e.kind()!=Volcanoes.Kind.CALDERA) continue;
            long seed=Noise.mix(e.seed()^0xA5BEDL);
            out.add(new Source(e.face(),e.x(),e.z(),e.reach(),e.radius()*(FAR_BASE+FAR_SILICA*Noise.clamp(e.silica(),0,1)),seed,e.silica(),sequence(seed)));
        }
        sources=List.copyOf(out);
    }

    /** The sequence of beds of a seed: pure in the seed. */
    static Sequence sequence(long seed) {
        var start=new ArrayList<Integer>();var thick=new ArrayList<Integer>();var present=new ArrayList<Double>();var kind=new ArrayList<Double>();
        int at=0;
        for(int k=0;k<200;k++) {
            long h=Noise.mix(seed^0xBED5L^(long)k*0x9E3779B97F4A7C15L);
            at+=GAP_MIN+(int)Math.floor(GAP_SPAN*Noise.unit(h));
            if(at>=DEPTH_MAX) break;
            int t=1+(int)Math.floor(THICK_MAX*Noise.unit(h^0x7A1L));
            start.add(at);thick.add(t);present.add(Noise.unit(h^0x93E5L));kind.add(Noise.unit(h^0x41D3L));
            at+=t;
        }
        return new Sequence(start.stream().mapToInt(Integer::intValue).toArray(),thick.stream().mapToInt(Integer::intValue).toArray(),
                present.stream().mapToDouble(Double::doubleValue).toArray(),kind.stream().mapToDouble(Double::doubleValue).toArray());
    }

    /** Whether any source can reach this planet at all (a planet with no stratovolcano or caldera lays no regional beds). */
    public boolean any() {return !sources.isEmpty();}

    /** The fallout over a block column on a face of the planet, or null where no source's fallout reaches it (inside a cone's own ground, or past the
     *  far edge of every one). The nearest source wins (by its ragged distance as a share of its own range); a source only reaches its own face. */
    public Fall fall(int face,double bx,double bz) {
        Source best=null;double bestU=2;
        for(var s:sources) {
            if(s.face!=face) continue;
            double dx=bx-s.x,dz=bz-s.z,rough=dx*dx+dz*dz;
            if(rough>=s.far*s.far*1.3) continue;
            double d=Math.sqrt(rough)*(1+RAG*Noise.value(s.seed^0x7A6L,bx/RAG_LENGTH,.2,bz/RAG_LENGTH));
            if(d<s.near||d>=s.far) continue;
            double u=(d-s.near)/(s.far-s.near);
            if(u<bestU) {bestU=u;best=s;}
        }
        if(best==null) return null;
        double ref=sea+REF_RISE+REF_SWING*Noise.value(best.seed^0x4EF1L,bx/REF_LENGTH,.1,bz/REF_LENGTH);
        return new Fall(best.seed,best.silica,bestU,ref,best.seq);
    }

    /** The bed at height {@code y} of a column with this fallout, or null where the rock is the country's own. */
    public static Bed bedAt(Fall f,int y,double bx,double bz) {return bedAt(f,y,warp(f,bx,bz));}
    /** The warp of the beds at a column, +-{@link Volcanoes#BAND_WARP} blocks of height (a noise {@link Volcanoes#BAND_WARP_LENGTH} blocks long): asked once per column. */
    public static double warp(Fall f,double bx,double bz) {
        return Volcanoes.BAND_WARP*Noise.value(f.seed^0xBEDAL,bx/Volcanoes.BAND_WARP_LENGTH,.3,bz/Volcanoes.BAND_WARP_LENGTH);
    }
    /** The bed at height {@code y} of a column whose {@link #warp} is given. */
    public static Bed bedAt(Fall f,int y,double warp) {
        double depth=f.ref-y+warp;
        if(depth<0||depth>=DEPTH_MAX) return null;
        var s=f.seq;
        int lo=0,hi=s.start.length-1,k=-1;
        while(lo<=hi) {int mid=(lo+hi)>>>1;if(s.start[mid]<=depth) {k=mid;lo=mid+1;} else hi=mid-1;}
        if(k<0) return null;
        if(s.present[k]>=1-(1-FAR_PRESENT)*f.u) return null;
        int thick=Math.max(1,(int)Math.round(s.thick[k]*(1-(1-FAR_THIN)*f.u)));
        if(depth>=s.start[k]+thick) return null;
        return kind(f,s.start[k],s.kind[k]);
    }

    /** What bed k is made of: coarse near the cone, fine far from it, welded to tuff when it is old. */
    static Bed kind(Fall f,int start,double u0) {
        double sil=Noise.clamp(f.silica/Volcanoes.RHYOLITE,0,1);
        double gravel=.28*(1-f.u)*(1-f.u),calcite=.09+.14*sil,tuff=.22;
        double u=u0;
        Bed bed;
        if((u-=gravel)<0) bed=Bed.GRAVEL;
        else if((u-=calcite)<0) bed=Bed.CALCITE;
        else if((u-=tuff)<0) bed=Bed.TUFF;
        else bed=Bed.ASH;
        return bed==Bed.ASH&&start>WELD_DEPTH?Bed.TUFF:bed;
    }
}
