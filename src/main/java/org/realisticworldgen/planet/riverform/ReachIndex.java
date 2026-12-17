package org.realisticworldgen.planet.riverform;

import org.realisticworldgen.planet.PlanetGrid;
import org.realisticworldgen.planet.RiverNetwork;

/** RIVER-REALISM 5.1 and 5.4: the candidate reaches of every coarse cell, as one CSR list instead of a 5x5 or 7x7 probe loop
 *  at every column.
 *
 *  <p>This is the LEGACY part only (RR-1): for each cell, exactly the reaches the sampler's old loop visited, in the same
 *  {@code (dz, dx)} order, with the same face filter and the same {@code contains} test, DUPLICATES INCLUDED. Duplicates are
 *  real: {@link PlanetGrid#index} clamps on a bounded plane, wraps on a wrapped one and unfolds across a cube edge, so cells
 *  at the border appear several times in a window and the sampler evaluated each occurrence (the projection is pure, so it is
 *  harmless, but the iteration is kept identical so every tie and hold list is unchanged). The overlay part (entries for the
 *  new planform, with their boxes) is {@link #withOverlay}; RR-11a adds it, RR-13 fills it.
 *
 *  <p>A query is keyed by the ROUNDED GRID POSITION {@code (cx, cz) = (round(gx), round(gz))}, not by the cell: the old loops
 *  offset the unclamped rounded position, so at the exact face edge ({@code round} can return {@code n} or {@code -1}) the
 *  window is shifted one cell against the clamped cell's. Those rare positions are computed on demand, exactly as the old
 *  loop, instead of being served a wrong list. The scan radius is {@link RiverNetwork#channelScanWide} of the cell the position
 *  clamps to, as before; that array is frozen before this index is built ({@link RiverNetwork#freezeWideScan}). */
public final class ReachIndex {
    /** A run of candidate reach cells: {@code cells[from..to)}. Shared storage; never modify. */
    public record Span(int[] cells,int from,int to) {
        public int size() {return to-from;}
    }
    /** A run of overlay entries: {@code entries[from..to)}, ascending. Shared storage; never modify. */
    public record LongSpan(long[] entries,int from,int to) {
        public int size() {return to-from;}
    }
    /** One overlay entry as the index takes it: its face, its box {@code {minGx, minGz, maxGx, maxGz}} in grid units from the
     *  entry's BUILT extent, the largest built lateral extent {@code X_e} from its axis (grid units) and its widest effective width
     *  (metres), which together give the far line of 5.4. */
    public record Overlay(long entry,int face,float minGx,float minGz,float maxGx,float maxGz,float extent,float maxWidth) {}
    private static final LongSpan NO_OVERLAY=new LongSpan(new long[0],0,0);
    private final PlanetGrid grid;private final RiverNetwork rivers;
    private final int[] legacyStart;private final int[] legacyCell;
    /** The overlay part (empty until RR-13): {@code extraStart} per cell, {@code extraEntry} ascending per cell; per entry (sorted by
     *  entry id in {@code ovEntry}) its box (4 floats), extent and widest width. */
    private int[] extraStart;private long[] extraEntry;
    private long[] ovEntry=new long[0];private float[] ovBox=new float[0],ovFar=new float[0],ovExtent=new float[0],ovWidth=new float[0];
    private ReachIndex(PlanetGrid grid,RiverNetwork rivers,int[] legacyStart,int[] legacyCell) {
        this.grid=grid;this.rivers=rivers;this.legacyStart=legacyStart;this.legacyCell=legacyCell;
    }
    /** This index's legacy lists with the overlay stamped from {@code entries}: each is listed in every cell whose square, widened by
     *  half a cell of rounding slack, meets its box (so the column's own cell list holds it), through {@code grid.index} (wraps on a
     *  wrapped plane, clamps on a bounded one) and never in another face's cell. Lists are ascending by entry id, whatever the order
     *  of {@code entries}. */
    public ReachIndex withOverlay(java.util.List<Overlay> entries) {
        var out=new ReachIndex(grid,rivers,legacyStart,legacyCell);
        var sorted=new java.util.ArrayList<>(entries);
        sorted.sort(java.util.Comparator.comparingLong(Overlay::entry));
        int m=sorted.size();
        out.ovEntry=new long[m];out.ovBox=new float[4*m];out.ovFar=new float[4*m];out.ovExtent=new float[m];out.ovWidth=new float[m];
        long[] pairs=new long[16];int np=0;
        int[] cellOf=new int[0];
        for(int i=0;i<m;i++) {
            var o=sorted.get(i);
            if(!ChannelLayer.overlay(o.entry())) throw new IllegalArgumentException("not an overlay entry: "+Long.toHexString(o.entry()));
            if(i>0&&sorted.get(i-1).entry()==o.entry()) throw new IllegalArgumentException("duplicate overlay entry "+Long.toHexString(o.entry()));
            out.ovEntry[i]=o.entry();out.ovBox[4*i]=o.minGx();out.ovBox[4*i+1]=o.minGz();out.ovBox[4*i+2]=o.maxGx();out.ovBox[4*i+3]=o.maxGz();
            out.ovExtent[i]=o.extent();out.ovWidth[i]=o.maxWidth();
            // The box a column must be in for the entry to matter: the built box widened by the far margin (OUTER + 1 effective
            // widths and 2 m), in grid units. Stamped, and tested by inBox, so no column that the far line reaches is missed.
            float margin=(float)(farMargin(o.maxWidth())/grid.config.cellWidth());
            out.ovFar[4*i]=o.minGx()-margin;out.ovFar[4*i+1]=o.minGz()-margin;out.ovFar[4*i+2]=o.maxGx()+margin;out.ovFar[4*i+3]=o.maxGz()+margin;
            int x0=(int)StrictMath.ceil(out.ovFar[4*i]-1.),x1=(int)StrictMath.floor(out.ovFar[4*i+2]+1.),z0=(int)StrictMath.ceil(out.ovFar[4*i+1]-1.),z1=(int)StrictMath.floor(out.ovFar[4*i+3]+1.);// square [c-.5,c+.5] widened by the half cell of rounding slack
            for(int cz=z0;cz<=z1;cz++) for(int cx=x0;cx<=x1;cx++) {
                int cell=grid.index(o.face(),cx,cz);
                if(grid.face(cell)!=o.face()) continue;
                if(np==pairs.length) pairs=java.util.Arrays.copyOf(pairs,np*2);
                pairs[np++]=((long)cell<<32)|i;
            }
        }
        java.util.Arrays.sort(pairs,0,np);
        int count=grid.count;int[] start=new int[count+1];long[] list=new long[np];int size=0;int lastCell=-1;long lastIdx=-1;
        int[] counts=new int[count];
        for(int k=0;k<np;k++) {
            int cell=(int)(pairs[k]>>>32);long idx=pairs[k]&0xffffffffL;
            if(cell==lastCell&&idx==lastIdx) continue;// a clamped or wrapped window stamps the same cell twice
            lastCell=cell;lastIdx=idx;list[size++]=out.ovEntry[(int)idx];counts[cell]++;
        }
        for(int c=0;c<count;c++) start[c+1]=start[c]+counts[c];
        out.extraStart=start;out.extraEntry=java.util.Arrays.copyOf(list,size);
        return out;
    }
    /** The overlay entries listed in the cell the rounded grid position {@code (cx, cz)} of {@code face} falls in, ascending. */
    public LongSpan overlay(int face,int cx,int cz) {
        if(extraStart==null) return NO_OVERLAY;
        int cell=grid.index(face,cx,cz);
        return new LongSpan(extraEntry,extraStart[cell],extraStart[cell+1]);
    }
    private int slot(long e) {
        int i=java.util.Arrays.binarySearch(ovEntry,e);
        if(i<0) throw new IllegalArgumentException("unknown overlay entry "+Long.toHexString(e));
        return i;
    }
    /** The BUILT box of an overlay entry (every built vertex of every thread, tail and cut loop is inside it), {@code {minGx, minGz, maxGx, maxGz}} (a copy). */
    public float[] box(long e) {int i=slot(e);return java.util.Arrays.copyOfRange(ovBox,4*i,4*i+4);}
    /** {@code X_e}, the largest built lateral extent of an overlay entry, in grid units. */
    public float extent(long e) {return ovExtent[slot(e)];}
    /** The widest effective width of an overlay entry, in metres. */
    public float maxWidth(long e) {return ovWidth[slot(e)];}
    /** The far margin in METRES beyond an entry's built box: {@code (OUTER + 1) effW + 2} (5.4). */
    public static double farMargin(double maxWidth) {return ChannelLayer.REPORT_CAP*maxWidth+2;}
    /** The 4-compare test of the first gate: the column is inside the built box widened by the far margin. */
    public boolean inBox(long e,double gx,double gz) {
        int i=4*slot(e);
        return gx>=ovFar[i]&&gx<=ovFar[i+2]&&gz>=ovFar[i+1]&&gz<=ovFar[i+3];
    }
    /** Grid-unit distance from a point to the entry's BUILT box (0 inside it): the second gate's cheap bound. */
    public double boxDistance(long e,double gx,double gz) {
        int i=4*slot(e);
        double dx=Math.max(Math.max(ovBox[i]-gx,gx-ovBox[i+2]),0),dz=Math.max(Math.max(ovBox[i+1]-gz,gz-ovBox[i+3]),0);
        return StrictMath.sqrt(dx*dx+dz*dz);
    }
    public int overlaySize() {return ovEntry.length;}
    public java.util.stream.LongStream overlayEntries() {return java.util.Arrays.stream(ovEntry);}
    /** Total overlay stamps (an entry counts once per cell). */
    public int overlayStamps() {return extraEntry==null?0:extraEntry.length;}
    /** The number of legacy cells (reach ids are cell ids). */
    public int reachCount() {return grid.count;}
    /** Builds the legacy lists for every cell. Reads only {@code contains} and {@code channelScanWide}, both final once the
     *  network is built and its mouths are flared. */
    public static ReachIndex buildLegacy(PlanetGrid grid,RiverNetwork rivers) {
        int count=grid.count;
        int[] start=new int[count+1];int[] cells=new int[Math.max(16,count)];int size=0;
        for(int cell=0;cell<count;cell++) {
            start[cell]=size;
            int face=grid.face(cell),cx=grid.x(cell),cz=grid.z(cell);
            int scan=rivers.channelScanRadius(cell);
            for(int dz=-scan;dz<=scan;dz++) for(int dx=-scan;dx<=scan;dx++) {
                int from=grid.index(face,cx+dx,cz+dz);
                if(!rivers.contains(from)||grid.face(from)!=face) continue;
                if(size==cells.length) cells=java.util.Arrays.copyOf(cells,size*2);
                cells[size++]=from;
            }
        }
        start[count]=size;
        return new ReachIndex(grid,rivers,start,java.util.Arrays.copyOf(cells,size));
    }
    /** The reach cells the old sampler loop visited at the rounded grid position {@code (cx, cz)} of {@code face}, in order. */
    public Span legacy(int face,int cx,int cz) {
        int n=grid.n;
        if(cx>=0&&cz>=0&&cx<n&&cz<n) {
            int cell=(face*n+cz)*n+cx;
            return new Span(legacyCell,legacyStart[cell],legacyStart[cell+1]);
        }
        int cell=grid.index(face,cx,cz);int scan=rivers.channelScanRadius(cell);
        int[] out=new int[(2*scan+1)*(2*scan+1)];int size=0;
        for(int dz=-scan;dz<=scan;dz++) for(int dx=-scan;dx<=scan;dx++) {
            int from=grid.index(face,cx+dx,cz+dz);
            if(!rivers.contains(from)||grid.face(from)!=face) continue;
            out[size++]=from;
        }
        return new Span(out,0,size);
    }
    /** Total number of stored legacy entries, duplicates included. */
    public int legacySize() {return legacyCell.length;}
    /** Number of cells indexed. */
    public int cells() {return legacyStart.length-1;}
}
