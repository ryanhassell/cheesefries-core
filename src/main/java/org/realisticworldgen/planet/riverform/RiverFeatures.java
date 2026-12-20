package org.realisticworldgen.planet.riverform;

import org.realisticworldgen.planet.PlanetGrid;
import org.realisticworldgen.planet.RiverNetwork;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.IntStream;

/** RIVER-REALISM 5.1, 5.2 step 6, 5.4 (RR-8a): the STAMPED water and cut features of the river form: rills, spring and karst
 *  pools, seeps, snow hollows, aprons, oxbows and relicts. Stamped in the {@code Deltas} pattern ({@code Deltas.java:200-224}):
 *  a per-cell CSR of feature ids, ascending, so the sampler finds a column's features by one array read, never by scanning.
 *
 *  <p>This class owns the PLUMBING the feature kinds ride on, not the kinds: a {@link Source} (RR-8b {@code Headwaters}, RR-17
 *  oxbows) offers {@link Feature candidates}, the one ordered global {@link #rework rework} (5.2 step 6) drops the ones that
 *  conflict, the survivors are stamped, and the sampler asks {@link #features} for the {@link Fx} of one column. A feature's
 *  geometry is never stored: its {@link Shape} recomputes it on demand from its source (a head, a bend).
 *
 *  <p>With no feature stamped {@link #features} is one null check and returns {@link Fx#NONE}, so a planet without rills costs the
 *  sampler nothing. Pure and deterministic: the rework is ordered by the feature id and never iterates a hash map; everything
 *  uses {@code StrictMath}.
 *
 *  <h2>The profile guard (3.4)</h2>
 *  A traced profile (a rill's line and level, built on {@code PlanetModel.groundForProfile}) cannot recursively build another
 *  profile on its own river network. Independent planets can be sampled on the same worker. */
public final class RiverFeatures {
    /** The kinds, in id order (3.2, 3.7, 4.3). The ordinal is the stored byte. */
    public enum Kind { RILL, POOL, KARST_POOL, SEEP, SEEP_MEADOW, SNOW_HOLLOW, APRON, OXBOW, RELICT,
        /** RR-9, appended: the 1 to 2 block scarp at the top of a runoff rill (3.7 RUNOFF_UPLAND). */
        HEADCUT;
        public byte code() {return (byte)ordinal();}
    }
    /** Bit 62 of an OVERLAY-flagged owner slot marks a rill FEATURE key (3.9), not a reach-index entry; the low 32 bits are the head reach. */
    public static final long RILL_BIT=1L<<62;
    /** The rework's clearance between two features, in blocks (5.2 step 6b). */
    public static final double GAP_BLOCKS=2;
    /** The rounding slack of the cell lookup, in cells ({@code Deltas.java:206-211}): {@code .5 + sqrt(2)/2}. */
    public static final double SLACK=.5+StrictMath.sqrt(2)/2;
    /** No features: the layer's state with the switches off, and before stage 2. */
    public static final RiverFeatures EMPTY=new RiverFeatures(List.of(),null,null,0,0);

    /** What a feature does to one column (5.4). Every field has a NEUTRAL value, so {@link #merge} is a plain min/max. */
    public record Fx(double rillRatio,double rillBed,double rillWater,double rillFlow,double rillBank,long rillKey,
                     double scroll,double cut,double rim,double level,double bay) {
        /** No feature touches the column. The one instance the sampler tests by identity. */
        public static final Fx NONE=new Fx(Double.POSITIVE_INFINITY,Double.POSITIVE_INFINITY,Double.NEGATIVE_INFINITY,0,
                Double.NEGATIVE_INFINITY,ChannelLayer.NO_OWNER,Double.NEGATIVE_INFINITY,Double.POSITIVE_INFINITY,
                Double.NEGATIVE_INFINITY,Double.NEGATIVE_INFINITY,0);
        /** A rill column: the line, its bed, water and flow, with the owner key. */
        public static Fx rill(double ratio,double bed,double water,double flow,double bank,int head) {
            return new Fx(ratio,bed,water,flow,bank,RiverFeatures.rillKey(head),NONE.scroll,NONE.cut,NONE.rim,NONE.level,0);
        }
        /** Standing water (a pool, an oxbow): cut the ground to {@code cut}, raise a rim to {@code rim}, fill to {@code level}. */
        public static Fx standing(double cut,double rim,double level,double bay) {
            return new Fx(NONE.rillRatio,NONE.rillBed,NONE.rillWater,0,NONE.rillBank,NONE.rillKey,NONE.scroll,cut,rim,level,bay);
        }
        /** A quantised scroll ridge (4.4): raise the ground to {@code ridge}. */
        public static Fx scrollRidge(double ridge) {
            return new Fx(NONE.rillRatio,NONE.rillBed,NONE.rillWater,0,NONE.rillBank,NONE.rillKey,ridge,NONE.cut,NONE.rim,NONE.level,0);
        }
        /** Both features' effects: the nearer rill wins whole; the ground terms combine as the sampler applies them (min, max). */
        public Fx merge(Fx o) {
            if(o==NONE) return this;
            if(this==NONE) return o;
            boolean mine=rillRatio<=o.rillRatio;
            return new Fx(mine?rillRatio:o.rillRatio,mine?rillBed:o.rillBed,mine?rillWater:o.rillWater,mine?rillFlow:o.rillFlow,
                    mine?rillBank:o.rillBank,mine?rillKey:o.rillKey,Math.max(scroll,o.scroll),Math.min(cut,o.cut),
                    Math.max(rim,o.rim),Math.max(level,o.level),Math.max(bay,o.bay));
        }
    }

    /** A feature's geometry, recomputed from its source on demand. Pure. */
    public interface Shape {
        /** The effect on the column at grid position {@code (gx, gz)} of {@code face}: {@code nearest} is the reach scan's ratio there
         *  (a rill takes only {@code >= 1}), {@code h} the ground after the channels and holds, {@code uncarved} the ground before them. */
        Fx at(Feature feature,int face,double gx,double gz,double nearest,double h,double uncarved);
    }
    /** One candidate or stamped feature. The box is in grid (cell) units on {@code face} and already holds the feature's whole
     *  influence (the corridor, the pool radius, the rim and 2); {@code host} is the head reach or the bend's reach; {@code serial}
     *  orders features of one kind and host. The id is the position in the sorted list: kind, host, serial. */
    public record Feature(Kind kind,int stage,int host,int serial,int face,float minGx,float minGz,float maxGx,float maxGz,
                          float levelRef,Shape shape,double[] tube,double tubeRadius) {
        public Feature {
            if(!(minGx<=maxGx&&minGz<=maxGz)) throw new IllegalArgumentException("empty box for "+kind+" host "+host);
        }
        /** A feature known by its box alone: the rework takes the box as its whole extent. */
        public Feature(Kind kind,int stage,int host,int serial,int face,float minGx,float minGz,float maxGx,float maxGz,
                       float levelRef,Shape shape) {
            this(kind,stage,host,serial,face,minGx,minGz,maxGx,maxGz,levelRef,shape,null,0);
        }
    }
    /** The offer of candidates. RR-8b registers {@code Headwaters}, RR-17 the oxbows and relicts. */
    public interface Source { void candidates(Context context,Consumer<Feature> out); }
    /** What a source needs at stage 2: the grid, the network, and the uncarved ground at face coordinates {@code (u, v)}. */
    public record Context(PlanetGrid grid,RiverNetwork rivers,double cellWidth,Ground uncarved) {}
    @FunctionalInterface public interface Ground { double at(int face,double u,double v); }
    /** Rework step (a): whether a candidate keeps clear of every channel (the runtime geometry, {@code ChannelLayer.project}). */
    @FunctionalInterface public interface Clearance { boolean clear(Feature feature); }
    /** What the rework did, for the reports and tests. */
    public record Report(int candidates,int droppedByChannels,int droppedByNeighbour,int stamped) {}

    private final List<Feature> features;
    private final int[] start,ids;
    private final Report report;
    private final int cells,stampedEntries;
    private RiverFeatures(List<Feature> features,int[] start,int[] ids,int cells,int stampedEntries) {
        this(features,start,ids,cells,stampedEntries,new Report(features.size(),0,0,features.size()));
    }
    private RiverFeatures(List<Feature> features,int[] start,int[] ids,int cells,int stampedEntries,Report report) {
        this.features=features;this.start=start;this.ids=ids;this.cells=cells;this.stampedEntries=stampedEntries;this.report=report;
    }

    // --- the owner-slot rill tag (3.9) ------------------------------------------------------------------------------
    /** The owner slot of a rill column: an overlay-flagged key with {@link #RILL_BIT} and the head reach in the low 32 bits. */
    public static long rillKey(int head) {return ChannelLayer.OVERLAY|RILL_BIT|(head&0xFFFFFFFFL);}
    /** Whether an owner slot is a rill key (the biome source's {@code wet} test). The NO_OWNER value and reach-index entries are not. */
    public static boolean isRill(long slot) {return slot<0&&(slot&RILL_BIT)!=0;}
    public static int rillHead(long key) {return (int)key;}

    // --- the profile recursion guard (3.4) --------------------------------------------------------------------------
    private record Active(RiverNetwork network,Active previous) {}
    private static final ThreadLocal<Active> PROFILING=new ThreadLocal<>();
    /** Whether this thread is building a profile. */
    public static boolean profiling() {return PROFILING.get()!=null;}
    /** Callers without a known river network retain the strict per-thread recursion guard. */
    public static <T> T profile(Supplier<T> build) {
        return profile(null,build);
    }
    /** Guard the whole active chain, including A -> B -> A, by network identity rather than seed or head number. */
    static <T> T profile(RiverNetwork network,Supplier<T> build) {
        var previous=PROFILING.get();
        for(var p=previous;p!=null;p=p.previous)
            if(network==null||p.network==null||network==p.network)
                throw new IllegalStateException("nested river profile: a profile was requested while another is being built on this thread");
        PROFILING.set(new Active(network,previous));
        try {return build.get();}
        finally {
            if(previous==null) PROFILING.remove();
            else PROFILING.set(previous);
        }
    }

    // --- the build: candidates, the ordered global rework, stamping ------------------------------------------------------
    /** Stage 2. Collects the sources' candidates, reworks them against the channels and stamps the survivors. */
    public static RiverFeatures build(PlanetGrid grid,double cellWidth,List<Feature> candidates,Clearance clearance) {
        var sorted=new ArrayList<>(candidates);
        sorted.sort((a,b)->{
            int c=Integer.compare(a.kind.ordinal(),b.kind.ordinal());if(c!=0) return c;
            c=Integer.compare(a.host,b.host);if(c!=0) return c;
            c=Integer.compare(a.serial,b.serial);if(c!=0) return c;
            c=Integer.compare(a.face,b.face);if(c!=0) return c;
            c=Float.compare(a.minGx,b.minGx);return c!=0?c:Float.compare(a.minGz,b.minGz);
        });
        int n=sorted.size();
        if(n==0) return EMPTY;
        // (a) in parallel per feature: against every channel. Each task writes only its own slot.
        boolean[] blocked=new boolean[n];
        IntStream.range(0,n).parallel().forEach(i->blocked[i]=!clearance.clear(sorted.get(i)));
        // (b) sequentially in ascending id: drop a feature within GAP_BLOCKS of ANY earlier candidate, survivor or not, so the
        // rule is not recursive. Buckets are only looked up (never iterated), each list in ascending id.
        double gap=GAP_BLOCKS/cellWidth;
        boolean[] crowded=new boolean[n];
        var buckets=new HashMap<Long,ArrayList<Integer>>();
        for(int i=0;i<n;i++) {
            var f=sorted.get(i);
            int bx0=bucket(f.minGx-gap),bx1=bucket(f.maxGx+gap),bz0=bucket(f.minGz-gap),bz1=bucket(f.maxGz+gap);
            for(int bz=bz0;bz<=bz1&&!crowded[i];bz++) for(int bx=bx0;bx<=bx1&&!crowded[i];bx++) {
                var list=buckets.get(key(f.face,bx,bz));
                if(list==null) continue;
                for(int j:list) {
                    var g=sorted.get(j);
                    // RR-9: the features of ONE head (its rill, its pool, its meadow) overlap by design and are never rivals
                    if(g.host==f.host&&headFeature(g.kind)&&headFeature(f.kind)) continue;
                    if(g.face==f.face&&f.minGx-gap<=g.maxGx&&g.minGx-gap<=f.maxGx&&f.minGz-gap<=g.maxGz&&g.minGz-gap<=f.maxGz&&near(f,g,gap)) {crowded[i]=true;break;}
                }
            }
            // register once per bucket, whatever the verdict
            for(int bz=bz0;bz<=bz1;bz++) for(int bx=bx0;bx<=bx1;bx++) buckets.computeIfAbsent(key(f.face,bx,bz),k->new ArrayList<>()).add(i);
        }
        var survivors=new ArrayList<Feature>();
        int byChannels=0,byNeighbour=0;
        for(int i=0;i<n;i++) {
            if(blocked[i]) byChannels++;
            else if(crowded[i]) byNeighbour++;
            else survivors.add(sorted.get(i));
        }
        return stamp(grid,survivors,new Report(n,byChannels,byNeighbour,survivors.size()));
    }
    /** The kinds a head offers (3.7): they share the head cell as host. */
    static boolean headFeature(Kind k) {return k.ordinal()<Kind.OXBOW.ordinal()||k==Kind.HEADCUT;}
    /** Whether two features with overlapping boxes are within the gap. A feature that carries a TUBE (segments {@code x0,z0,x1,z1,...}
     *  in grid units and the radius all its influence stays within) is compared by the distance between the tubes, so two rills whose
     *  bounding boxes overlap but whose lines run apart are both kept (RR-8b: the box of a long diagonal rill holds most of its
     *  neighbours). Without two tubes the boxes decide. */
    static boolean near(Feature f,Feature g,double gap) {
        if(f.tube==null||g.tube==null) return true;
        double limit=f.tubeRadius+g.tubeRadius+gap;
        for(int i=0;i+3<f.tube.length;i+=4) for(int j=0;j+3<g.tube.length;j+=4) {
            if(segmentGap(f.tube,i,g.tube,j)<=limit) return true;
        }
        return false;
    }
    private static double segmentGap(double[] a,int i,double[] b,int j) {
        double ax=a[i],az=a[i+1],bx=a[i+2],bz=a[i+3],cx=b[j],cz=b[j+1],dx=b[j+2],dz=b[j+3];
        double d1=cross(cx,cz,dx,dz,ax,az),d2=cross(cx,cz,dx,dz,bx,bz),d3=cross(ax,az,bx,bz,cx,cz),d4=cross(ax,az,bx,bz,dx,dz);
        if(((d1>0&&d2<0)||(d1<0&&d2>0))&&((d3>0&&d4<0)||(d3<0&&d4>0))) return 0;
        return Math.min(Math.min(pointSegment(ax,az,cx,cz,dx,dz),pointSegment(bx,bz,cx,cz,dx,dz)),
                Math.min(pointSegment(cx,cz,ax,az,bx,bz),pointSegment(dx,dz,ax,az,bx,bz)));
    }
    private static double cross(double ax,double az,double bx,double bz,double px,double pz) {return (bx-ax)*(pz-az)-(bz-az)*(px-ax);}
    private static double pointSegment(double px,double pz,double ax,double az,double bx,double bz) {
        double dx=bx-ax,dz=bz-az,l2=dx*dx+dz*dz;
        double t=l2<1e-18?0:Math.max(0,Math.min(1,((px-ax)*dx+(pz-az)*dz)/l2));
        return StrictMath.hypot(ax+dx*t-px,az+dz*t-pz);
    }
    private static int bucket(double g) {return (int)StrictMath.floor(g/BUCKET);}
    private static final double BUCKET=4;
    private static long key(int face,int bx,int bz) {return ((long)face<<56)^((long)(bx&0xFFFFFFF)<<28)^(bz&0xFFFFFFFL);}

    /** (c) Stamps survivors, ascending, into every cell they can reach: the cells whose centre lies within the box widened by the
     *  rounding slack. Counted, then filled, so no list is built per cell. */
    private static RiverFeatures stamp(PlanetGrid grid,List<Feature> survivors,Report report) {
        if(survivors.isEmpty()) return new RiverFeatures(List.of(),null,null,0,0,report);
        int[] start=new int[grid.count+1];
        for(int pass=0;pass<2;pass++) {
            int[] at=pass==0?null:Arrays.copyOf(start,grid.count);
            int[] ids=pass==0?null:new int[start[grid.count]];
            for(int id=0;id<survivors.size();id++) {
                var f=survivors.get(id);
                int x0=(int)StrictMath.floor(f.minGx-SLACK),x1=(int)StrictMath.ceil(f.maxGx+SLACK);
                int z0=(int)StrictMath.floor(f.minGz-SLACK),z1=(int)StrictMath.ceil(f.maxGz+SLACK);
                if((long)(x1-x0+1)*(z1-z0+1)>1_000_000L) throw new IllegalStateException("feature "+f.kind+" host "+f.host+" stamps over a million cells");
                for(int z=z0;z<=z1;z++) for(int x=x0;x<=x1;x++) {
                    int cell=grid.index(f.face,x,z);
                    if(pass==0) start[cell+1]++;
                    else ids[at[cell]++]=id;
                }
            }
            if(pass==0) {for(int c=0;c<grid.count;c++) start[c+1]+=start[c];}
            else return new RiverFeatures(List.copyOf(survivors),start,ids,grid.count,ids.length,report);
        }
        throw new AssertionError();
    }

    // --- the per-column query (5.4) ---------------------------------------------------------------------------------------
    /** The effect of the stamped features on one column, {@link Fx#NONE} where none reaches it. {@code cell} is the rounded-cell index
     *  of {@code (gx, gz)}; the cost with nothing stamped is one null check. */
    public Fx features(int face,double gx,double gz,int cell,double nearest,double h,double uncarved) {
        if(start==null) return Fx.NONE;
        int lo=start[cell],hi=start[cell+1];
        if(lo==hi) return Fx.NONE;
        Fx out=Fx.NONE;
        for(int k=lo;k<hi;k++) {
            var f=features.get(ids[k]);
            if(f.face!=face||gx<f.minGx||gx>f.maxGx||gz<f.minGz||gz>f.maxGz) continue;
            out=out.merge(f.shape.at(f,face,gx,gz,nearest,h,uncarved));
        }
        return out;
    }

    // --- reports and tests -------------------------------------------------------------------------------------------------
    public boolean isEmpty() {return start==null;}
    public int count() {return features.size();}
    public Feature feature(int id) {return features.get(id);}
    public Report report() {return report;}
    /** The ids stamped in {@code cell}, ascending. */
    public int[] idsAt(int cell) {return start==null?new int[0]:Arrays.copyOfRange(ids,start[cell],start[cell+1]);}
    /** Total stamped (cell, feature) pairs. */
    public int stampedEntries() {return stampedEntries;}
    /** Cells covered by the index (0 when empty). */
    public int cells() {return cells;}
}
