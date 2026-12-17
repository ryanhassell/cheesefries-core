package org.realisticworldgen.planet;

import java.util.*;

/** VC-1. The volcanic arc's RANGE as a field over the grid: where, along each convergent ocean-continent or ocean-ocean
 *  edge, the plate system's own uplift stands high above the ground either side of it. {@link Volcanoes} sites its arc cones
 *  on the high half of this range (a real arc's cones stand on the range their own intrusions built, not a fixed distance
 *  inland of the trench), and a test rebuilds the same field from a finished model, so siting and test read one thing.
 *
 *  Built from what the siting already holds: the grid, the plates, the per-cell uplift, the boundary class and the structural
 *  edge. Every cell of a convergent edge that is not a collision and runs fast enough to melt its slab, on the overriding
 *  plate's side ({@code toArc >= -.1 s}) and inside {@code toArc <= 3.5 s}, is binned by its position along strike into
 *  segments of {@link #ARC_SEGMENT} seam units (at least {@link #MIN_SEGMENT_CELLS} cells). A segment's {@code crest} is its
 *  highest uplift and its {@code foot} the larger of {@link #FOOT_FLOOR} (the metres Orogens builds no range under) and its
 *  tenth percentile; a segment whose crest stands under {@link #RANGE_MIN} metres over its foot holds no range. */
final class ArcRanges {
    /** Along-strike length of one segment, in seam units. */
    static final double ARC_SEGMENT=1.5;
    /** Fewest cells of strike one segment spans, whatever the planet's cell width. */
    static final int MIN_SEGMENT_CELLS=4;
    /** Orogens' own no-range floor, in metres of uplift. */
    static final double FOOT_FLOOR=22;
    /** Least height of a crest over its foot, in metres, for a segment to be a range at all. An island arc (ocean under ocean)
     *  stands on crust whose own floor is far lower, so the same bar would silence half its stretches: it asks only
     *  {@link #ISLAND_RANGE_MIN} (VC-1 census: the footprint of the major edifices, VolcanoSizeTests, fell below its 7% bar
     *  with 40 m on the island arcs). */
    static final double RANGE_MIN=40,ISLAND_RANGE_MIN=15;
    /** The overriding side's reach round the trench the field covers, in seam units. */
    static final double SEAWARD_LIMIT=-.1,INLAND_LIMIT=3.5;

    private final float[] share;
    private final float[] toArc;
    private final int segments,ranged;
    private final double crestSum;

    private ArcRanges(float[] share,float[] toArc,int segments,int ranged,double crestSum) {
        this.share=share;this.toArc=toArc;this.segments=segments;this.ranged=ranged;this.crestSum=crestSum;
    }

    /** Signed metres from an edge's bisector at a warped point, positive on plate a's side, as TectonicLandforms reads it. */
    static double across(PlateSystem plates,double half,Vec3 p,PlateSystem.Plate a,PlateSystem.Plate b) {
        double d=Math.sqrt(plates.distanceSquared(a.center(),b.center()));
        return (plates.distanceSquared(p,b.center())-plates.distanceSquared(p,a.center()))/(2*d)*half;
    }

    /** The plate the arc stands on for a convergent edge that is not a collision: the continental plate, else the younger
     *  of two oceanic plates (PlateSystem's own island-arc side). Null for a collision. */
    static PlateSystem.Plate overriding(PlateSystem.Plate a,PlateSystem.Plate b) {
        if(a.continental()&&b.continental()) return null;
        return a.continental()?a:b.continental()?b:a.age()<b.age()?a:b;
    }

    /** Builds the field. {@code uplift}, {@code boundary} and {@code structuralEdge} are the model's per-cell arrays. */
    static ArcRanges build(PlanetConfig config,PlanetGrid grid,PlateSystem plates,float[] uplift,byte[] boundary,short[] structuralEdge) {
        double s=plates.seamMetres(),cw=config.cellWidth(),half=config.side()/2.;
        double segLen=Math.max(ARC_SEGMENT*s,MIN_SEGMENT_CELLS*cw);
        int n=grid.count;
        float[] share=new float[n];Arrays.fill(share,-1f);
        float[] toArc=new float[n];Arrays.fill(toArc,Float.NaN);
        // Pass 1: which cells belong to which segment.
        var groups=new HashMap<Long,List<Integer>>();
        var island=new HashSet<Long>();
        for(int i=0;i<n;i++) {
            if(boundary[i]!=PlateSystem.Boundary.CONVERGENT.ordinal()) continue;
            var e=plates.edges().get(structuralEdge[i]);
            var a=plates.plates().get(e.a());var b=plates.plates().get(e.b());
            var over=overriding(a,b);
            if(over==null) continue;
            if(Math.min(1,Math.abs(e.convergence()))<Volcanoes.MIN_ACTIVITY) continue;
            int face=grid.face(i);
            Vec3 p=plates.warped(face,grid.u(i),grid.v(i));
            double x=across(plates,half,p,a,b),arc=over==a?x:-x;
            if(arc<SEAWARD_LIMIT*s||arc>INLAND_LIMIT*s) continue;
            toArc[i]=(float)arc;
            Vec3 normal=b.center().add(a.center().scale(-1)).normalized();
            double along=(-p.x()*normal.z()+p.z()*normal.x())*half;
            long segment=(long)Math.floor(along/segLen);
            long key=((long)structuralEdge[i]*8+face)*0x9E3779B97F4A7C15L+segment;
            groups.computeIfAbsent(key,k->new ArrayList<>()).add(i);
            if(!a.continental()&&!b.continental()) island.add(key);
        }
        // Pass 2: crest and foot per segment, then the share of every cell in it.
        int segments=0,ranged=0;double crestSum=0;
        for(var entry:groups.entrySet()) {
            var cells=entry.getValue();
            segments++;
            double crest=Double.NEGATIVE_INFINITY;float[] up=new float[cells.size()];
            for(int k=0;k<up.length;k++) {up[k]=uplift[cells.get(k)];crest=Math.max(crest,up[k]);}
            Arrays.sort(up);
            double foot=Math.max(FOOT_FLOOR,up[(int)Math.floor(.1*(up.length-1))]);
            if(crest-foot<(island.contains(entry.getKey())?ISLAND_RANGE_MIN:RANGE_MIN)) continue;
            ranged++;crestSum+=crest;
            for(int c:cells) share[c]=(float)Math.max(0,Math.min(1,(uplift[c]-foot)/(crest-foot)));
        }
        return new ArcRanges(share,toArc,segments,ranged,crestSum);
    }

    /** Rebuilds the field from a finished model, as a test reads it. */
    static ArcRanges of(PlanetModel model) {
        int n=model.grid.count;
        float[] uplift=new float[n];byte[] boundary=new byte[n];short[] edge=new short[n];
        for(int i=0;i<n;i++) {uplift[i]=model.uplift(i);boundary[i]=(byte)model.boundary(i);edge[i]=(short)model.structuralEdge(i);}
        return build(model.config,model.grid,model.tectonics,uplift,boundary,edge);
    }

    /** How far up its segment's range a cell stands, 0 at the foot to 1 at the crest; -1 off any range. */
    double share(int cell) {return share[cell];}
    /** Metres from the bisector toward the arc on the overriding side, NaN for a cell outside the field. */
    double toArc(int cell) {return toArc[cell];}

    /** One line: segments, segments that hold a range, their mean crest uplift. */
    String census() {
        return String.format(Locale.ROOT,"arc ranges: %d segments, %d with a range, mean crest uplift %.0f m",
                segments,ranged,ranged==0?0:crestSum/ranged);
    }
}
