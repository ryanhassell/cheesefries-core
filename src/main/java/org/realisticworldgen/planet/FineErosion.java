package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/** R418. The valleys are cut by erosion at the scale a player walks, not drawn round the rivers.
 *
 *  WHY IT EXISTS. {@link FluvialErosion} runs on the coarse grid, 64 m cells on SMALL and a kilometre on VERY_LARGE, and
 *  everything finer -- the regional relief, the massifs, the creases, every sub-grid landform -- is laid on after it and was
 *  never eroded. The rivers were then cut through that relief by a radial envelope, and however the envelope was shaped it
 *  was a tube bored through mountains the erosion never saw: the same wall a fixed distance off the channel, no side
 *  valleys, bare rock at one slope all the way round. Erosion makes rivers; here the ground the rivers run through is
 *  eroded toward them, and the valleys, their tributaries, the spurs between those and the heads above them come out of it.
 *
 *  THE DOMAIN. Tiles of {@link #TILE} face-local blocks, computed lazily, once, and cached; each is eroded over a grid of
 *  {@link #CELL}-block cells (eight: four cost twice as much a tile for valleys no reader could tell apart at SMALL X6272
 *  Z6784, 355 against 195 ms) reaching {@link #MARGIN} blocks past its edges, so what a tile's edge does to the drainage is
 *  far from anything the tile is used for. The eroded ground is kept as the change it made to the uncarved ground
 *  ({@link PlanetModel#uncarved}), and the sampler adds that change, interpolated, to its own uncarved column: every
 *  block-scale detail of the ground stays where it was, and only what the erosion did is at the grid's resolution.
 *
 *  THE BASE LEVELS. Every traced river is held at its grade, a block over its water, across its channel and the belt its
 *  floodplain has been laid across (the river's own lateral work, which a few hundred metres of ground cannot show);
 *  the sea and the lakes hold their surface. The tile's own edge is open (see erode), lowered where a river beyond it has
 *  cut the hillside it crosses (boundaryCones).
 *
 *  THE PROCESS. Sixteen passes of: a priority flood from the base levels, which gives every cell its receiver (steepest
 *  descent, or across a closed hollow to its spill point) and an ordering from the outlets up; drainage area over that
 *  tree and runoff accumulated from the stored climate; stream-power incision, dh/dt = -K Q^m S, solved implicitly down
 *  the tree (Braun and Willett 2013) with K from the rock's hardness; linear creep, which rounds the crests; and a threshold on every slope at the critical angle the rock
 *  holds, steeper in harder rock, the material shed gathering as talus at the foot. The measured incision supply settles
 *  into closed hollows up to their spill or floodplain ceiling; material the tile cannot retain is exported. This local
 *  sediment budget excludes prescribed river floors, creep and failure, and does not exchange material between tiles.
 *  A tributary valley is where the water that gathers on a slope has cut,
 *  and its spurs are the ground between.
 *
 *  CONTINUITY. A column near a tile's edge is read from both tiles and blended by a smooth partition of unity over
 *  {@link #BLEND} blocks either side of the edge, weights summing to one; inside a tile the change is interpolated
 *  bicubically. Every tile is a pure function of its position, so the same column has the same height whichever tile is
 *  computed first, on any thread. */
public final class FineErosion {
    /** Cell size in blocks, the tile's core in blocks, the margin eroded past each edge, and the half-width of the blend. */
    static final int CELL=Integer.getInteger("rwg.fineCell",8),TILE=512,MARGIN=Integer.getInteger("rwg.fineMargin",256),BLEND=64;
    /** Cells across a tile's eroded grid. */
    static final int N=(TILE+2*MARGIN)/CELL;
    /** Erosion passes, and over them the stream-power coefficient (K T, metres per metre of square-root area) and the creep
     *  (D T, square metres): what one river-free tile of mountain country is taken through. */
    static final int PASSES=Integer.getInteger("rwg.finePasses",16);
    static final double STREAM=Double.parseDouble(System.getProperty("rwg.fineStream","1.5")),CREEP=Double.parseDouble(System.getProperty("rwg.fineCreep","60")),AREA_EXPONENT=.5;
    /** Square metres of drainage a hollow needs before running water, rather than creep and slope failure, is what shapes
     *  it: the channel head. Below it stream power does nothing, so a hillside is not cut into a channel on every cell. */
    static final double HEAD_AREA=Double.parseDouble(System.getProperty("rwg.fineHead","1500"));
    /** The old coefficient represented a uniformly rainy landscape. Keep that erosion time scale
     *  at humid temperate precipitation (.8, temperature 0), while routing each cell's own runoff.
     *  This is a reference unit, not extra rain: dry catchments erode less (see {@link #RUNOFF_RESPONSE}). River water and grade are unchanged. */
    static final double REFERENCE_RUNOFF=FluvialErosion.runoff(.8,0);
    /** How steeply a cell's water follows its mean runoff. Below 1 on purpose: erosion in a drier catchment is carried by
     *  fewer, flashier floods, so it falls off more slowly than the mean runoff does (effective-discharge reasoning,
     *  Lague et al. 2005 and Molnar et al. 2006). Procedural calibration, NOT a measured exponent. At 1 the driest ground
     *  (runoff floor .05) cut a fifteenth of the former scale and the tableland escarpments of LARGE/847 lost their
     *  benches (21 of 71 transects with two or more, against 24 before the climate routing; 25 at this value). */
    static final double RUNOFF_RESPONSE=.25;
    /** Water a fine cell contributes, from its stored runoff: the former uniform CELL*CELL at the humid reference. */
    static double localWater(double runoff) {
        return CELL*(double)CELL*Math.pow(runoff/REFERENCE_RUNOFF,RUNOFF_RESPONSE);
    }
    /** Original faces steeper than this may retain their slope while that face remains exposed. */
    static final double CLIFF=Double.parseDouble(System.getProperty("rwg.fineCliff","0"));
    static final boolean NO_THRESHOLD=Boolean.getBoolean("rwg.fineNoThreshold");
    /** R440: whether a volcano's edifice is held at the form it was given. Off only to measure what the erosion does to
     *  one (-Drwg.volcanoHold=false). */
    /** The flood's queue: buckets over a small heap (the default) or the single binary heap it replaced (-Drwg.fineFlood=heap); and whether the steepest-descent
     *  scan compares pairs in parallel (-Drwg.fineDescendSkip=false for the sequential scan). Both pairs of paths give bit-identical tiles (TileDigestMain);
     *  the switches exist so a speed measurement can run the old and the new in one build. */
    static final boolean BUCKET_FLOOD=!"heap".equals(System.getProperty("rwg.fineFlood"));
    static final boolean DESCEND_SKIP=!"false".equals(System.getProperty("rwg.fineDescendSkip"));
    static final boolean VOLCANO_HOLD=!"false".equals(System.getProperty("rwg.volcanoHold"));
    /** The share of what a slope sheds past its critical angle that stays at its foot as talus; the rest the water carries. */
    static final double TALUS=.5;
    /** The window of a tile's grid any read can reach, and its side. A column is read from the tile whose core holds it and,
     *  within BLEND of the core's edge, from the neighbour across it, so a read lands between MARGIN-BLEND and
     *  MARGIN+TILE+BLEND blocks from the grid's corner -- cells 23.5 to 103.5 at eight-block cells -- and the cubic
     *  B-spline reaches a cell further down and two further up: cells KEEP to KEEP+SIDE-1. Only that window is kept, which
     *  is 43% of the grid; the margin beyond it is eroded, since it shapes what the window drains to, and never read. */
    static final int KEEP=(int)Math.floor((MARGIN-BLEND)/(double)CELL-.5)-1,SIDE=(int)Math.floor((MARGIN+TILE+BLEND)/(double)CELL-.5)+2-KEEP+1;
    /** Bytes of tiles kept: a twelfth of the heap (170 MB at 2 GB) up to 256 MB, and never under 256 of the heaviest. World creation
     *  reads four thousand tiles scattered over a MEDIUM planet, siting every lazily built landform, and a cache of 256
     *  tiles recomputed more than half of them after evicting them. A tile is its dense change and its sparse deposit and
     *  talus, about 37 KB, so the budget holds some 4,600. */
    static final long BUDGET=Long.getLong("rwg.fineTileBytes",Math.max(256L*(3L*4*SIDE*SIDE+64),Math.min(256L<<20,Runtime.getRuntime().maxMemory()/12)));
    /** For reports: the heaviest a tile can be, and so the fewest the budget holds. */
    static final int CAPACITY=(int)Math.min(Integer.MAX_VALUE,BUDGET/(3L*4*SIDE*SIDE+64));

    private final PlanetModel model;
    private final int side,sea;
    private final boolean wrapped,cube;
    private final int tilesAcross;
    private final ConcurrentHashMap<Long,Entry> cache=new ConcurrentHashMap<>();
    private final AtomicLong clock=new AtomicLong();
    private final Object evictLock=new Object();
    // A callback may sample another planet on this worker. Only active models must skip
    // their own erosion, including the outer model in an A -> B -> A callback.
    private record Active(PlanetModel model,Active previous) {}
    private static final ThreadLocal<Active> COMPUTING=new ThreadLocal<>();
    /** Tiles this thread has computed, for the builders' cost report (PlanetModel.timed). */
    static final ThreadLocal<long[]> OWN=ThreadLocal.withInitial(()->new long[1]);
    /** Every tile key ever computed, to tell a first computation from a recomputation after eviction. */
    private final java.util.Set<Long> ever=ConcurrentHashMap.newKeySet();
    private final AtomicLong recomputed=new AtomicLong();
    public long tilesRecomputed() {return recomputed.get();}
    /** Tiles computed, and the milliseconds they took, for the cost report. */
    private final AtomicLong computed=new AtomicLong(),computeNanos=new AtomicLong(),sampleNanos=new AtomicLong(),pinNanos=new AtomicLong();

    /** The disk cache of tiles, or null (the default) where it is off; tiles it served, which tilesComputed does not count. */
    private final FineTileStore store;
    private final AtomicLong loaded=new AtomicLong();
    public long tilesLoaded() {return loaded.get();}
    /** For the exactness test: the tile at this place and its store, whichever served it. */
    FineTileStore store() {return store;}
    FineErosion(PlanetModel model) {
        this.model=model;store=FineTileStore.of(model);side=model.config.side();sea=model.config.seaLevel();
        wrapped=model.config.topology()==PlanetConfig.Topology.WRAPPED;
        cube=model.config.topology()==PlanetConfig.Topology.CUBE;
        tilesAcross=Math.max(1,(side+TILE-1)/TILE);
    }
    /** Whether this thread is computing any tile (diagnostics). */
    static boolean computing() {return COMPUTING.get()!=null;}
    static boolean computing(PlanetModel model) {
        for(var active=COMPUTING.get();active!=null;active=active.previous)
            if(active.model==model) return true;
        return false;
    }

    /** One tile: the change erosion made to the uncarved ground, the sediment it laid in closed hollows, and the talus at
     *  the foot of slopes at their critical angle, each on the N by N grid whose first cell centre is at the tile's corner
     *  less the margin plus half a cell. VF-3: and the metres a valley floor's planation lowered the cell (at least one; zero
     *  elsewhere), the mark the sampler's surface painter reads to lay alluvium. */
    record Tile(float[] change,Sparse deposit,Sparse talus,Sparse planed) {}
    /** A grid of the window that is mostly zero -- the sediment in filled hollows and the talus at slope feet, a sixth and
     *  a fourteenth of a tile's cells -- kept as a bitmap of the cells that hold a value and the values in order: a fifth of
     *  the dense grid, and every read the same float the dense grid holds (a zero, positive, for every cell not marked). */
    static final class Sparse {
        final long[] marked;final int[] before;final float[] values;
        Sparse(long[] marked,int[] before,float[] values) {this.marked=marked;this.before=before;this.values=values;}
        /** The window of a grid, or null where every value in it is a positive zero. */
        static Sparse of(float[] grid) {
            int words=(SIDE*SIDE+63)>>6;long[] marked=new long[words];int n=0;
            for(int j=0;j<SIDE;j++) for(int i=0;i<SIDE;i++) {
                float value=grid[(KEEP+j)*N+KEEP+i];
                if(Float.floatToRawIntBits(value)!=0) {int k=j*SIDE+i;marked[k>>6]|=1L<<(k&63);n++;}
            }
            if(n==0) return null;
            int[] before=new int[words];float[] values=new float[n];int at=0;
            for(int w=0;w<words;w++) {
                before[w]=at;
                for(long bits=marked[w];bits!=0;bits&=bits-1) {
                    int k=(w<<6)+Long.numberOfTrailingZeros(bits);
                    values[at++]=grid[(KEEP+k/SIDE)*N+KEEP+k%SIDE];
                }
            }
            return new Sparse(marked,before,values);
        }
        float get(int k) {
            long word=marked[k>>6],bit=1L<<(k&63);
            if((word&bit)==0) return 0f;
            return values[before[k>>6]+Long.bitCount(word&(bit-1))];
        }
        long bytes() {return 48+8L*marked.length+4L*before.length+4L*values.length;}
        /** The disk cache's form (FineTileStore): the bitmap and the values, raw bits, in order; {@code before} is derived. */
        void write(java.io.DataOutputStream out) throws java.io.IOException {
            out.writeInt(marked.length);out.writeInt(values.length);
            for(long w:marked) out.writeLong(w);
            for(float v:values) out.writeInt(Float.floatToRawIntBits(v));
        }
        static Sparse read(java.io.DataInputStream in) throws java.io.IOException {
            int words=in.readInt(),n=in.readInt();
            if(words!=(SIDE*SIDE+63)>>6||n<=0||n>SIDE*SIDE) throw new java.io.IOException("sparse size");
            long[] marked=new long[words];int[] before=new int[words];float[] values=new float[n];
            int at=0;
            for(int w=0;w<words;w++) {marked[w]=in.readLong();before[w]=at;at+=Long.bitCount(marked[w]);}
            if(at!=n) throw new java.io.IOException("sparse count");
            for(int i=0;i<n;i++) values[i]=Float.intBitsToFloat(in.readInt());
            return new Sparse(marked,before,values);
        }
    }
    /** The kept window of one of a tile's grids (see KEEP), or null where every value in it is zero, which every read of
     *  it then answers exactly as the zeros would. */
    private static float[] window(float[] grid) {
        float[] kept=new float[SIDE*SIDE];boolean any=false;
        for(int j=0;j<SIDE;j++) for(int i=0;i<SIDE;i++) {
            float value=grid[(KEEP+j)*N+KEEP+i];kept[j*SIDE+i]=value;
            if(value!=0||Float.floatToRawIntBits(value)!=0) any=true;
        }
        return any?kept:null;
    }
    private static final class Entry {
        final CompletableFuture<Tile> future=new CompletableFuture<>();
        volatile long used;
        volatile long bytes;
    }
    private static long bytes(Tile t) {
        long n=64;
        if(t.change()!=null) n+=16+4L*t.change().length;
        if(t.deposit()!=null) n+=t.deposit().bytes();
        if(t.talus()!=null) n+=t.talus().bytes();
        if(t.planed()!=null) n+=t.planed().bytes();
        return n;
    }
    private final AtomicLong held=new AtomicLong();
    /** For reports and the bench: one tile, computed or cached. */
    Tile tileAt(int face,int tx,int tz) {return tile(face,tx,tz);}
    /** Bytes the cached tiles hold now, for reports. */
    public long tileBytes() {return held.get();}

    // ---------------------------------------------------------------- reading

    /** The column's ground: the uncarved height with the erosion's change added, retaining its base level.
     *  The grid's dry cells stay above sea level, but adding their interpolated change to the column's
     *  finer relief can dip below it between cells. Keep that floor continuously at query resolution.
     *  Already submerged ground keeps its original bed; river beds are cut by the sampler afterward. */
    double surface(int face,double u,double v,double uncarved) {
        return Math.max(Math.min(uncarved,sea),uncarved+field(face,u,v,0));
    }
    /** R418, for R411's surfaces: metres of sediment the erosion laid here in a closed hollow. */
    public double deposit(int face,double u,double v) {return Math.max(0,field(face,u,v,1));}
    /** R418, for R411's surfaces: metres of talus shed onto this column from slopes above it at their critical angle. */
    public double talus(int face,double u,double v) {return Math.max(0,field(face,u,v,2));}
    /** VF-3, for the surface painter: metres a valley floor's planation took off this column's ground (interpolated; zero off a floor). */
    public double planed(int face,double u,double v) {return Math.max(0,field(face,u,v,3));}
    /** Tiles computed so far and their mean cost in milliseconds, for reports. */
    public long tilesComputed() {return computed.get();}
    public double meanTileMillis() {long n=computed.get();return n==0?0:computeNanos.get()/1e6/n;}
    /** Of which reading the uncarved ground, and holding the rivers and the tile's edge. */
    public double meanSampleMillis() {long n=computed.get();return n==0?0:sampleNanos.get()/1e6/n;}
    public double meanPinMillis() {long n=computed.get();return n==0?0:pinNanos.get()/1e6/n;}

    private double field(int face,double u,double v,int which) {
        double lx=(u+1)*side*.5,lz=(v+1)*side*.5;
        if(cube&&(lx<BLEND||lz<BLEND||lx>side-BLEND||lz>side-BLEND)) return cubeField(face,u,v,which);
        return faceField(face,lx,lz,which);
    }
    /** Near a cube's edge: every face whose own tiles reach the column, each read in its own frame, weighted by a partition
     *  of unity of the physical point -- a smooth hand-over across the edge that the column computes the same way from
     *  either face, so the two faces' erosions meet without a seam. At a corner, three faces. */
    private double cubeField(int face,double u,double v,int which) {
        Vec3 p=CubeProjection.direction(face,u,v);
        double total=0,weights=0;
        for(int g=0;g<6;g++) {
            if(!CubeProjection.facing(g,p)) continue;
            double[] uv=CubeProjection.onFace(g,p);
            double gx=(uv[0]+1)*side*.5,gz=(uv[1]+1)*side*.5;
            double w=inside(gx)*inside(side-gx)*inside(gz)*inside(side-gz);
            if(w<=0) continue;
            total+=w*faceField(g,gx,gz,which);weights+=w;
        }
        return weights>0?total/weights:faceField(face,(u+1)*side*.5,(v+1)*side*.5,which);
    }
    /** How far a face's tiles hold at a distance in blocks inside one of its edges (negative past it): one from BLEND in,
     *  a half on the edge, none BLEND beyond. */
    private static double inside(double d) {return Noise.smooth(Noise.clamp((d+BLEND)/(2.*BLEND),0,1));}
    private double faceField(int face,double lx,double lz,int which) {
        int ix=(int)Math.floor(lx/TILE),iz=(int)Math.floor(lz/TILE);
        // One-dimensional weights either way: tile i alone in its core, and a smooth hand-over to its neighbour over BLEND
        // blocks either side of each edge, the two weights summing to one.
        int[] tx=new int[2],tz=new int[2];double[] wx=new double[2],wz=new double[2];
        int nx=hand(lx-ix*TILE,ix,tx,wx),nz=hand(lz-iz*TILE,iz,tz,wz);
        double total=0;
        for(int b=0;b<nz;b++) for(int a=0;a<nx;a++) {
            double w=wx[a]*wz[b];if(w<=0) continue;
            total+=w*interpolate(tile(face,tx[a],tz[b]),which,lx-(tx[a]*TILE-MARGIN),lz-(tz[b]*TILE-MARGIN));
        }
        return total;
    }
    /** For the seam report: how far apart the tiles a column is blended from would put it -- the largest difference between
     *  any two of their changes, zero in a tile's core. */
    public String explain(double blockX,double blockZ) {
        var p=model.grid.facePoint(blockX,blockZ);double u=p.u(),v=p.v();int face=p.face();
        double lx=(u+1)*side*.5,lz=(v+1)*side*.5;
        int ix=(int)Math.floor(lx/TILE),iz=(int)Math.floor(lz/TILE);
        int[] tx=new int[2],tz=new int[2];double[] wx=new double[2],wz=new double[2];
        int nx=hand(lx-ix*TILE,ix,tx,wx),nz=hand(lz-iz*TILE,iz,tz,wz);
        var sb=new StringBuilder();
        for(int b=0;b<nz;b++) for(int a=0;a<nx;a++) {
            var t=tile(face,tx[a],tz[b]);double ox=lx-(tx[a]*TILE-MARGIN),oz=lz-(tz[b]*TILE-MARGIN);
            sb.append(String.format(java.util.Locale.ROOT," | tile %d,%d w %.2f change %.2f deposit %.2f (cell %d,%d)",tx[a],tz[b],wx[a]*wz[b],
                    interpolate(t,0,ox,oz),interpolate(t,1,ox,oz),(int)(ox/CELL),(int)(oz/CELL)));
        }
        return sb.toString();
    }
    public double disagreement(double blockX,double blockZ) {
        var p=model.grid.facePoint(blockX,blockZ);double u=p.u(),v=p.v();int face=p.face();
        if(model.config.topology()==PlanetConfig.Topology.CUBE) {var q=CubeProjection.canonical(face,u,v);face=q.face();u=q.u();v=q.v();}
        else if(wrapped) {u-=2*Math.floor((u+1)/2);v-=2*Math.floor((v+1)/2);}
        double lx=(u+1)*side*.5,lz=(v+1)*side*.5;
        int ix=(int)Math.floor(lx/TILE),iz=(int)Math.floor(lz/TILE);
        int[] tx=new int[2],tz=new int[2];double[] wx=new double[2],wz=new double[2];
        int nx=hand(lx-ix*TILE,ix,tx,wx),nz=hand(lz-iz*TILE,iz,tz,wz);
        double lo=Double.POSITIVE_INFINITY,hi=Double.NEGATIVE_INFINITY;
        for(int b=0;b<nz;b++) for(int a=0;a<nx;a++) {
            double c=interpolate(tile(face,tx[a],tz[b]),0,lx-(tx[a]*TILE-MARGIN),lz-(tz[b]*TILE-MARGIN));
            lo=Math.min(lo,c);hi=Math.max(hi,c);
        }
        return hi-lo;
    }
    /** The tiles along one axis a column at offset f into tile i is read from, and their weights; how many. */
    private static int hand(double f,int i,int[] tiles,double[] weights) {
        if(f<BLEND) {double s=Noise.smooth((f+BLEND)/(2.*BLEND));tiles[0]=i-1;weights[0]=1-s;tiles[1]=i;weights[1]=s;return 2;}
        if(f>TILE-BLEND) {double s=Noise.smooth((f-(TILE-BLEND))/(2.*BLEND));tiles[0]=i;weights[0]=1-s;tiles[1]=i+1;weights[1]=s;return 2;}
        tiles[0]=i;weights[0]=1;return 1;
    }
    /** Cubic B-spline interpolation of one of a tile's grids at a point in blocks from the grid's corner: a convex
     *  combination of the sixteen cells round it, so it never overshoots -- an interpolating cubic rang a pit and a bump
     *  beside every sharp change the erosion made, a channel's bank above all -- and continuous with its slope and
     *  curvature across every cell. It rounds what it reads by about a cell, eight blocks by default. */
    private static double interpolate(Tile tile,int which,double x,double z) {
        float[] g=which==0?tile.change:null;Sparse sparse=which==1?tile.deposit:which==2?tile.talus:which==3?tile.planed:null;
        if(g==null&&sparse==null) return 0;
        double cx=x/CELL-.5,cz=z/CELL-.5;
        int x0=(int)Math.floor(cx),z0=(int)Math.floor(cz);
        double tx=cx-x0,tz=cz-z0;
        double[] wx=weights(tx),wz=weights(tz);
        double sum=0;
        for(int j=0;j<4;j++) {
            int row=(Math.min(KEEP+SIDE-1,Math.max(KEEP,Math.min(N-1,Math.max(0,z0-1+j))))-KEEP)*SIDE;double line=0;
            for(int i=0;i<4;i++) {
                int k=row+Math.min(KEEP+SIDE-1,Math.max(KEEP,Math.min(N-1,Math.max(0,x0-1+i))))-KEEP;
                line+=wx[i]*(g!=null?g[k]:sparse.get(k));
            }
            sum+=wz[j]*line;
        }
        return sum;
    }
    private static double[] weights(double t) {
        double t2=t*t,t3=t2*t,s=1-t;
        return new double[]{s*s*s/6,(3*t3-6*t2+4)/6,(-3*t3+3*t2+3*t+1)/6,t3/6};
    }

    // ---------------------------------------------------------------- the cache

    private Tile tile(int face,int tx,int tz) {
        if(wrapped) {tx=Math.floorMod(tx,tilesAcross);tz=Math.floorMod(tz,tilesAcross);}
        long key=((long)face<<48)^(((long)tx&0xFFFFFF)<<24)^((long)tz&0xFFFFFF);
        Entry entry=cache.get(key);
        if(entry==null) {
            Entry fresh=new Entry();
            entry=cache.putIfAbsent(key,fresh);
            if(entry==null) {
                Tile tile;boolean fromDisk;
                long start=System.nanoTime();
                try {
                    // The disk cache (FineTileStore, off unless -Drwg.tileCache names a directory): the same tile, read instead of computed.
                    // (not while a FloorPlaning test knob changes the terrain: the store's key is the code, not that static)
                    var disk=FloorPlaning.knobSet()?null:store;
                    tile=disk==null?null:disk.load(face,tx,tz);
                    fromDisk=tile!=null;
                    if(!fromDisk) {
                        tile=compute(face,tx,tz);
                        if(disk!=null) disk.save(face,tx,tz,tile);
                    }
                    fresh.bytes=bytes(tile);
                } catch(RuntimeException|Error failure) {
                    // An awakened reader may immediately retry this key.
                    cache.remove(key,fresh);fresh.future.completeExceptionally(failure);throw failure;
                }
                // Eviction can see the entry as soon as the future completes. A zero
                // stamp would make the newest tile the first victim under pressure.
                held.addAndGet(fresh.bytes);
                fresh.used=clock.incrementAndGet();
                fresh.future.complete(tile);
                // Reporting cannot roll back a tile already visible to readers and eviction.
                long n=0;
                if(fromDisk) {
                    loaded.incrementAndGet();ever.add(key);
                } else {
                    computeNanos.addAndGet(System.nanoTime()-start);n=computed.incrementAndGet();
                    OWN.get()[0]++;if(!ever.add(key)) recomputed.incrementAndGet();
                }
                evict();
                if(!fromDisk&&n%256==0) PlanetModel.diagnostics.accept(String.format(java.util.Locale.ROOT,"[planet] fine erosion: %d tiles (%d recomputed), mean %.1f ms (sampling %.1f, pins %.1f)",
                        n,recomputed.get(),meanTileMillis(),meanSampleMillis(),meanPinMillis()));
                return tile;
            }
        }
        entry.used=clock.incrementAndGet();
        return CacheWait.join(entry.future);
    }
    /** Bounded: a tile is a pure function of its position, so eviction costs a recomputation and never a different answer.
     *  The least recently read go first, and never one still being computed. */
    private record Stamped(Long key,Entry entry,long used) {}
    private void evict() {
        if(held.get()<=BUDGET) return;
        synchronized(evictLock) {
            if(held.get()<=BUDGET) return;
            // Each entry's last read is SNAPSHOT before the sort: another thread reading a tile moves its stamp while
            // this sorts, and a sort whose keys move under it throws ("Comparison method violates its general
            // contract", from a worker generating a chunk, which hung a dedicated server).
            var done=new ArrayList<Stamped>();
            for(var e:cache.entrySet()) if(e.getValue().future.isDone()) done.add(new Stamped(e.getKey(),e.getValue(),e.getValue().used));
            done.sort((a,b)->Long.compare(a.used(),b.used()));
            // Down to three quarters of the budget, the least recently read first.
            for(int k=0;k<done.size()&&held.get()>BUDGET*3/4;k++)
                if(cache.remove(done.get(k).key(),done.get(k).entry())) held.addAndGet(-done.get(k).entry().bytes);
        }
    }

    // ---------------------------------------------------------------- the uncarved ground a tile erodes

    /** Cells along a block of the uncarved ground (a tile's core), and whether a tile's grid is exactly two blocks either
     *  way, which it is whenever the margin is half the tile. */
    static final int B=TILE/CELL;
    static final boolean BLOCKED=2*MARGIN==TILE&&TILE%CELL==0;
    /** Blocks kept: a fortieth of the heap and at most 64 MB, 32 KB each at eight-block cells. */
    static final int BLOCKS=Integer.getInteger("rwg.fineBlocks",(int)Math.max(64,Math.min(2048,Runtime.getRuntime().maxMemory()/40/(8L*B*B+64))));
    private final ConcurrentHashMap<Long,Block> blocks=new ConcurrentHashMap<>();
    private final Object blockEvictLock=new Object();
    private final AtomicLong blocksComputed=new AtomicLong();
    public long blocksComputed() {return blocksComputed.get();}
    private static final class Block {
        final CompletableFuture<double[]> future=new CompletableFuture<>();
        volatile long used;
    }
    /** The uncarved ground under a tile's whole grid, every cell's centre. The grids of neighbouring tiles overlap by half:
     *  tile i's grid starts MARGIN blocks before its core and runs MARGIN past it, which with the margin half a tile is the
     *  cores of tiles i and i+1 shifted back by half a tile. So the ground is sampled a block of B by B cells at a time --
     *  block b is the grid of tile b's first half -- each block cached and shared by the four tiles whose grids hold it.
     *  A cell of block b is at exactly the face-local point the tile's own grid puts it at (whole blocks plus four, which a
     *  double holds exactly), so every sample is the value the tile would have computed for itself. */
    private double[] samples(int face,int tx,int tz,double x0,double z0) {
        double[] out=new double[N*N];
        if(!BLOCKED) {
            // Row by row across the common pool: each sample is a pure function of its position, so the order cannot matter.
            java.util.stream.IntStream.range(0,N).parallel().forEach(j->{
                for(int i=0;i<N;i++) out[j*N+i]=model.uncarvedLocal(face,x0+i*CELL,z0+j*CELL);
            });
            return out;
        }
        for(int b=0;b<2;b++) for(int a=0;a<2;a++) {
            double[] block=block(face,tx+a,tz+b);
            for(int j=0;j<B;j++) System.arraycopy(block,j*B,out,(b*B+j)*N+a*B,B);
        }
        return out;
    }
    private double[] block(int face,int bx,int bz) {
        long key=((long)face<<48)^(((long)bx&0xFFFFFF)<<24)^((long)bz&0xFFFFFF);
        Block entry=blocks.get(key);
        if(entry==null) {
            Block fresh=new Block();
            entry=blocks.putIfAbsent(key,fresh);
            if(entry==null) {
                double[] values;
                try {
                    double x0=bx*TILE-MARGIN+CELL*.5,z0=bz*TILE-MARGIN+CELL*.5;
                    values=new double[B*B];
                    java.util.stream.IntStream.range(0,B).parallel().forEach(j->{
                        for(int i=0;i<B;i++) values[j*B+i]=model.uncarvedLocal(face,x0+i*CELL,z0+j*CELL);
                    });
                } catch(RuntimeException|Error failure) {
                    blocks.remove(key,fresh);fresh.future.completeExceptionally(failure);throw failure;
                }
                // As for tiles, publish the recency stamp before the completed block.
                fresh.used=clock.incrementAndGet();
                fresh.future.complete(values);blocksComputed.incrementAndGet();
                evictBlocks();
                return values;
            }
        }
        entry.used=clock.incrementAndGet();
        return CacheWait.join(entry.future);
    }
    private record StampedBlock(Long key,Block block,long used) {}
    private void evictBlocks() {
        if(blocks.size()<=BLOCKS) return;
        synchronized(blockEvictLock) {
            if(blocks.size()<=BLOCKS) return;
            var done=new ArrayList<StampedBlock>();
            for(var e:blocks.entrySet()) if(e.getValue().future.isDone()) done.add(new StampedBlock(e.getKey(),e.getValue(),e.getValue().used));
            done.sort((a,b)->Long.compare(a.used(),b.used()));
            int remove=blocks.size()-BLOCKS*3/4;
            for(int k=0;k<remove&&k<done.size();k++) blocks.remove(done.get(k).key(),done.get(k).block());
        }
    }

    // ---------------------------------------------------------------- one tile

    private static final int[] DX={1,-1,0,0,1,1,-1,-1},DZ={0,0,1,-1,1,-1,1,-1};
    private static final double[] DIST={CELL,CELL,CELL,CELL,CELL*Math.sqrt(2),CELL*Math.sqrt(2),CELL*Math.sqrt(2),CELL*Math.sqrt(2)};
    /** The eight neighbours as index offsets, in DX/DZ's order, and the diagonal's length (the same double DIST holds). */
    private static final int[] OFF={DZ[0]*N+DX[0],DZ[1]*N+DX[1],DZ[2]*N+DX[2],DZ[3]*N+DX[3],DZ[4]*N+DX[4],DZ[5]*N+DX[5],DZ[6]*N+DX[6],DZ[7]*N+DX[7]};
    private static final double DIAG=CELL*Math.sqrt(2);

    private Tile compute(int face,int tx,int tz) {
        if(open(face,tx,tz)) return EMPTY;
        var previous=COMPUTING.get();
        COMPUTING.set(new Active(model,previous));
        try {return erode(face,tx,tz);}
        finally {
            if(previous==null) COMPUTING.remove();
            else COMPUTING.set(previous);
        }
    }
    private static final Tile EMPTY=new Tile(null,null,null,null);
    /** Whether a tile's whole domain is open sea: every coarse cell in it and two beyond stands two metres or more under the
     *  sea. Nothing there is eroded, so the tile is the zero change without reading a column of it -- which is most of what a
     *  scattered sample of a planet lands in. A reef or an atoll raised out of such a sea keeps the form it was built with. */
    private boolean open(int face,int tx,int tz) {
        var grid=model.grid;double cw=model.config.cellWidth();
        int gx0=(int)Math.floor((tx*TILE-MARGIN)/cw)-2,gx1=(int)Math.ceil(((tx+1)*TILE+MARGIN)/cw)+2;
        int gz0=(int)Math.floor((tz*TILE-MARGIN)/cw)-2,gz1=(int)Math.ceil(((tz+1)*TILE+MARGIN)/cw)+2;
        for(int gz=gz0;gz<=gz1;gz++) for(int gx=gx0;gx<=gx1;gx++)
            if(model.height(grid.index(face,gx,gz))>sea-2) return false;
        return true;
    }
    private static boolean isEdge(int k) {int i=k%N,j=k/N;return i==0||j==0||i==N-1||j==N-1;}
    private Tile erode(int face,int tx,int tz) {
        int count=N*N;
        double x0=tx*TILE-MARGIN+CELL*.5,z0=tz*TILE-MARGIN+CELL*.5;
        double[] z=new double[count];
        long t0=System.nanoTime();
        double[] uncarved=samples(face,tx,tz,x0,z0);
        sampleNanos.addAndGet(System.nanoTime()-t0);
        // Until the floor pass finishes, z can hold its lift. The row tasks
        // below sample uncarved directly. Nothing here escapes the tile.
        Routing work=new Routing(count);
        // Base levels: -1 free, otherwise held at pin[k].
        double[] pin=new double[count];Arrays.fill(pin,Double.NaN);
        double[] floor=new double[count];Arrays.fill(floor,Double.NEGATIVE_INFINITY);
        double[] ceiling=new double[count];Arrays.fill(ceiling,Double.POSITIVE_INFINITY);
        var grid=model.grid;
        float[] critical=new float[count],erodible=new float[count];
        double[] localWater=new double[count];
        // Dry ground inside a lake's footprint may be worn down to a block over the lake and no further: the lake would
        // stand in any hollow cut below its surface there, a puddle of it cut off from the rest.
        double[] shore=new double[count];Arrays.fill(shore,Double.NEGATIVE_INFINITY);
        boolean[] water=new boolean[count],given=new boolean[count];
        // R440. The cells a volcano's edifice holds: eroded by nothing here, and shedding nothing (see held).
        boolean[] held=new boolean[count];
        // Every cell's own: each writes only its own index from pure functions of its position, so the rows may run in any
        // order on any thread.
        java.util.stream.IntStream.range(0,N).parallel().forEach(j->{
            for(int i=0;i<N;i++) {
                int k=j*N+i;double lx=x0+i*CELL,lz=z0+j*CELL;
                double u=lx*2/side-1,v=lz*2/side-1;int f=face;
                if(model.config.topology()==PlanetConfig.Topology.CUBE) {var p=CubeProjection.canonical(face,u,v);f=p.face();u=p.u();v=p.v();}
                else if(wrapped) {u-=2*Math.floor((u+1)/2);v-=2*Math.floor((v+1)/2);}
                // Standing water is a base level at its SURFACE: held at its bed, the sea floor and a lake's bed pulled every
                // slope round them down by the depth of the water, and a mountain beside a MEDIUM lake was worn to the lake's
                // level over its whole footprint. The water's own ground is left as it is (water).
                // BASE LEVEL: a lake's surface before the sea's, where the ground is under both -- the lake standing in ground under
                // the waterline inland, which the sampler floods to the lake's level (a hollow the open sea does not reach holds a
                // lake at its own spill level, Drainage); held at the sea's, the slopes round such a lake were worn to the sea.
                // Unchanged elsewhere: no other ground under the waterline has a lake's water over it.
                double gx=(u+1)*grid.n*.5-.5,gz=(v+1)*grid.n*.5-.5;
                double lake=model.lakes.water(grid,f,gx,gz,Double.NEGATIVE_INFINITY);
                if(Double.isFinite(lake)&&lake>=uncarved[k]) {water[k]=true;pin[k]=lake;}
                // The sea stands only where the open sea reaches: ground under the waterline inland, off every lake, is a hollow
                // like any other, filled at the end as sediment fills one, not a pool of the sea held at its level -- which is
                // how a dip in the regional relief far inland came out as sea water at 63 (up to a million columns a MEDIUM
                // planet, BaseLevelReportMain).
                else if(uncarved[k]<=sea&&openSea(f,gx,gz)) {water[k]=true;pin[k]=sea;}
                else if(Double.isFinite(lake)) shore[k]=Math.min(uncarved[k],lake+1);
                // A LANDFORM THE GROUND WAS GIVEN STANDS. A tepui's summit and wall are held at the form Tepuis gave them, fixed
                // cells like the base levels: nothing erodes them, and they shed nothing. Held only by the cliff rule below, the
                // flat cap was worn down from its lip inward -- stream power retreating a knickpoint across it, pass after pass
                // -- and every summit on MEDIUM at seed 847 came out a median 101 blocks under its cap (the worst 144), terrain
                // at 170 where the tepui stands at 290: the ground the model, the atlas and every height-reading rule see. The
                // talus at the foot is ground the wall shed and stays erodible. Held over the rivers' and the tile edge's pins
                // too (below): a traced reach is sited clear of a tepui, and a tile's edge must not wear one either.
                if(!water[k]) {
                    int cell=grid.index(f,(int)Math.round(gx),(int)Math.round(gz));
                    if(model.tepuis.reaches(cell)) {
                        double[] block=grid.block(f,gx,gz);
                        var tepui=model.tepuis.at(cell,block[0],block[1]);
                        if(tepui!=null) {
                            var band=model.tepuis.place(tepui,block[0],block[1]).band();
                            given[k]=band==Tepuis.Band.SUMMIT||band==Tepuis.Band.WALL;
                        }
                    }
                }
                // R440. A VOLCANO IS HELD AT THE FORM IT ERUPTED. An edifice is younger than the land it stands on and is
                // built up, not worn down: its concave upper cone stands far over the angle this erosion's threshold holds
                // rock at, its crater and its caldera are closed hollows the fill at the end would fill flat (with the
                // lake in them), and the barrancos, gullies and lobes on its flanks are the form's own -- already deeper
                // the older and wetter the volcano is. Eroded here as ordinary ground it came out a stump: the same thing
                // the fine erosion did to the tepui caps, which took a hundred metres off every summit.
                // NOT a base level, unlike a pinned river or the tepui's cap: a held cell keeps its own height but still
                // routes water, so what falls on the cone gathers down the flank and cuts the apron and the country at its
                // foot, where the barrancos come out. The apron and everything past it stay erodible, so a volcano sits in
                // country whose valleys were cut to it.
                if(VOLCANO_HOLD&&!water[k]) {
                    int cell=grid.index(f,(int)Math.round(gx),(int)Math.round(gz));
                    if(model.volcanoes.reaches(cell)) {
                        double[] block=grid.block(f,gx,gz);
                        held[k]=model.volcanoes.holds(cell,block[0],block[1]);
                    }
                }
                // The rock: its hardness sets how readily running water cuts it and the angle a slope of it stands at.
                double hardness=grid.interpolate(model.geology.hardnessField(),f,u,v);
                double resistance=Noise.clamp((hardness-.2)/.74,0,1);
                erodible[k]=(float)Math.exp(Math.log(6)*(.5-resistance));
                localWater[k]=localWater(model.erosionRunoff(f,u,v));
                double joints=Noise.value(model.seed^0x51A7E5L,lx/97.,0,lz/97.)*.12+Noise.value(model.seed^0x2C09L,lx/31.,0,lz/31.)*.06;
                critical[k]=(float)(Math.tan(Math.toRadians(30+14*resistance))*(1+joints));
            }
        });
        long t1=System.nanoTime();
        float[] gorge=new float[count];
        var prepared=riverPins(face,x0,z0,pin,floor,ceiling,critical,gorge,uncarved);
        // VF-3 (design 3.3): the valley floors the tables hold are written into the tile as a planed START surface. The cells stay FREE
        // (the passes erode and deposit on them); only the channel keeps the fixed pins above, which always win.
        double[] start=null,profile=null,supply=null;
        if(model.valleyFloors!=null) {
            start=new double[count];Arrays.fill(start,Double.POSITIVE_INFINITY);
            // VF-4: the profile P and the supply Phi that hold each planed cell, which the end-of-erosion fill reads
            profile=new double[count];Arrays.fill(profile,Double.NEGATIVE_INFINITY);supply=new double[count];
            boolean[] skip=work.seen; // overwritten by the first flood
            for(int k=0;k<count;k++) skip[k]=water[k]||held[k]||given[k];
            planeFloors(face,x0,z0,uncarved,pin,floor,ceiling,skip,start,profile,supply,z,work.scratch);
        }
        // A canyon is a river entrenched in rock strong enough to stand in walls: beside one the rock holds far steeper than
        // its open slopes, fading out over the canyon's own width.
        for(int k=0;k<count;k++) if(gorge[k]>0) critical[k]*=(float)(1+CANYON*gorge[k]);
        boundaryCones(face,x0,z0,pin,uncarved,critical,start,prepared);
        if(start!=null) {

            for(int k=0;k<count;k++) if(Double.isFinite(start[k])&&(FloorPlaning.revertProofPinToHeld||isEdge(k))&&(Double.isNaN(pin[k])||start[k]<pin[k])) pin[k]=start[k];
        }
        for(int k=0;k<count;k++) if(given[k]) pin[k]=uncarved[k];
        pinNanos.addAndGet(System.nanoTime()-t1);
        // The floor a river keeps beside it never stands over a wall rising from any other river's bank: a river below a
        // fall, or a tributary below the river it joins, is not buried by the higher one's floor. Beside a fall the upper
        // river keeps its banks and the ground drops to the pool below in a wall standing off the lower river -- the
        // fall's own cliff -- rather than at the upper river's bank, where it left the river running along a cliff's lip.
        for(int k=0;k<count;k++) floor[k]=Math.min(floor[k],ceiling[k]);
        for(int k=0;k<count;k++) floor[k]=Math.max(floor[k],shore[k]);
        // BASE LEVEL. Nothing running water does wears dry ground under the sea: the sea is the lowest base level there is, and
        // land drains to it rather than being cut below it. Only a tile's open edge could take ground under -- it is cut down
        // at the slope a channel arrives with, and nothing held it -- and the ground behind followed it, into hollows under
        // the waterline far inland that the sampler then flooded with the sea (up to 218 samples a MEDIUM planet). The
        // channels keep their own beds (the sampler cuts them after this), and ground already under water is held at it.
        for(int k=0;k<count;k++) if(!water[k]) floor[k]=Math.max(floor[k],sea);
        System.arraycopy(uncarved,0,z,0,count);
        for(int k=0;k<count;k++) if(!Double.isNaN(pin[k])) z[k]=pin[k];
        // VF-3: the planed floor cells START on their profile and stay free (not fixed): the passes erode and deposit on them.
        if(start!=null) for(int k=0;k<count;k++) if(Double.isNaN(pin[k])&&Double.isFinite(start[k])) z[k]=start[k];
        boolean[] fixed=new boolean[count];for(int k=0;k<count;k++) fixed[k]=!Double.isNaN(pin[k]);
        byte[] cliffs=NO_THRESHOLD?null:cliffFaces(uncarved,critical,fixed,held);
        // The tile's edge is open: water leaves across it, and a channel crossing it goes on cutting as though its bed ran
        // on at the slope it arrives with, so the tile's edge is not a sill every stream crossing it is held up at.
        boolean[] outlet=new boolean[count],seed=new boolean[count];
        // R440: a held cell is neither a base level nor an outlet -- water runs across it to whatever is below it.
        for(int k=0;k<count;k++) {int i=k%N,j=k/N;outlet[k]=!fixed[k]&&!held[k]&&(i==0||j==0||i==N-1||j==N-1);seed[k]=fixed[k]||outlet[k];}
        // Flood heap keys, geometric area and creep copy are sequential. Each
        // initializes everything it reads. Water area survives the final flood.
        double[] filled=new double[count],area=work.scratch,waterArea=new double[count];
        int[] order=new int[count],receiver=new int[count];
        double[] talus=new double[count],lowest=shore,incisionSupply=new double[count];
        System.arraycopy(z,0,lowest,0,count);
        double geometricFill=0;
        for(int k=0;k<count;k++)if(!water[k]&&!held[k])geometricFill+=Math.max(0,z[k]-uncarved[k]);
        double kdt=STREAM/PASSES,creep=CREEP/PASSES/(CELL*CELL);
        int creepSteps=Math.max(1,(int)Math.ceil(creep/.2));double c=creep/creepSteps;
        double[] scratch=work.scratch;
        for(int pass=0;pass<PASSES;pass++) {
            // The full flood every fourth pass, which is what finds a way out of a closed hollow; between, steepest descent on
            // the ground as it stands and an order from the outlets up by the donor tree, which is linear rather than a heap.
            if(pass%4==0) route(z,seed,filled,order,receiver,work);
            else descend(z,seed,order,receiver,work);
            // Geometry still sets the channel-head area; climate sets the water routed through it.
            // Both follow this pass's receiver tree, so wet headwaters can cut a dry lower slope.
            accumulateRunoff(order,receiver,localWater,area,waterArea);
            geometricFill+=incise(z,fixed,held,outlet,area,waterArea,order,receiver,erodible,kdt,floor,incisionSupply);
            // Creep.
            for(int s=0;s<creepSteps;s++) {
                System.arraycopy(z,0,scratch,0,count);
                for(int j=1;j<N-1;j++) for(int i=1;i<N-1;i++) {
                    int k=j*N+i;if(fixed[k]||held[k]) continue;
                    z[k]=scratch[k]+c*(scratch[k-1]+scratch[k+1]+scratch[k-N]+scratch[k+N]-4*scratch[k]);
                }
            }
            for(int k=0;k<count;k++) lowest[k]=Math.min(lowest[k],z[k]);
            // No ground beside a river lower than the river leaves it: what would drain round it the river would spill into
            // and fill (riverPins), so the river is the bottom of its valley.
            geometricFill+=enforceFloors(z,floor,fixed,held);
            // The threshold, from the outlets up so a lowered foot is felt by the slope above it in the same pass.
            if(!NO_THRESHOLD) failSlopes(z,uncarved,critical,fixed,held,order,talus,cliffs);
        }
        // Mandatory river/sea constraints are geometry, not an unlimited source of sediment.
        // Repair them BEFORE routing, including any slope-failure lowering from the last pass.
        for(int k=0;k<count;k++)lowest[k]=Math.min(lowest[k],z[k]);
        geometricFill+=enforceFloors(z,floor,fixed,held);
        route(z,seed,filled,order,receiver,work);
        // The old fill targets remain ceilings. Only the local incision supply can fill to them;
        // Phi describes the floor's shape, not a volume to manufacture in an unsupplied hollow.
        for(int k=0;k<count;k++)if(start!=null&&Double.isFinite(start[k]))
            filled[k]=FloorPlaning.endTop(z[k],filled[k],profile[k],supply[k]);
        var settlingObserver=settlingProbe;
        boolean observeSettling=settlingObserver!=null&&settlingObserver.wants(face,tx,tz);
        double[] beforeSettling=observeSettling?z.clone():null;
        var sedimentBudget=LocalSediment.settle(z,filled,incisionSupply,order,receiver,fixed,held,outlet,
                CELL*(double)CELL,waterArea);
        if(observeSettling)settlingObserver.accept(new SettlingTrace(face,tx,tz,beforeSettling,z.clone(),filled.clone(),incisionSupply.clone(),
                waterArea.clone(),order.clone(),receiver.clone(),fixed.clone(),held.clone(),outlet.clone(),sedimentBudget));
        // Material strengths and gorge weights are dead after erosion. Rewrite
        // every slot, including positive zero for water and held ground (R440).
        float[] change=critical,deposit=erodible,shed=gorge;
        for(int k=0;k<count;k++) {
            if(water[k]||held[k]) {change[k]=deposit[k]=shed[k]=0f;continue;}
            change[k]=(float)(z[k]-uncarved[k]);deposit[k]=(float)Math.max(0,z[k]-lowest[k]);shed[k]=(float)talus[k];
        }
        Sparse packedShed=Sparse.of(shed);
        float[] planedMark=null;
        if(start!=null) {
            planedMark=shed; // Sparse.of copied the retained values.
            Arrays.fill(planedMark,0f);
            for(int k=0;k<count;k++) {
                if(water[k]||held[k]||Double.isInfinite(start[k])) continue;
                double lowered=uncarved[k]-start[k];
                // Every column the planation claimed is floor, however the passes have cut it since (a tributary's gully across the floor is still
                // the floor's): the mark is the metres lowered, at least one.
                planedMark[k]=(float)Math.max(1,lowered);
            }
        }
        var watcher=probe;
        if(watcher!=null) {
            boolean[] protectedGround=new boolean[count];
            for(int k=0;k<count;k++) protectedGround[k]=water[k]||held[k]||given[k];
            watcher.accept(new Probe(face,tx,tz,uncarved.clone(),start==null?null:start.clone(),fixed,change.clone(),floor.clone(),ceiling.clone(),protectedGround,
                    sedimentBudget,geometricFill*CELL*CELL,pin.clone()));
        }
        return new Tile(window(change),Sparse.of(deposit),packedShed,planedMark==null?null:Sparse.of(planedMark));
    }
    /** Eligibility depends only on the original face and the final material threshold.
     *  Keep one bit per direction for this tile. How much of the face survives still
     *  depends on the current top, including talus received earlier in the same pass. */
    static byte[] cliffFaces(double[] uncarved,float[] critical,boolean[] fixed,boolean[] held) {
        byte[] faces=new byte[uncarved.length];
        for(int k=0;k<faces.length;k++) if(!fixed[k]&&!held[k]&&!isEdge(k))
            faces[k]=(byte)cliffFaces(uncarved,k,critical[k]);
        return faces;
    }
    private static int cliffFaces(double[] uncarved,int k,float material) {
        int mask=0;
        for(int d=0;d<8;d++) {
            double slope=(uncarved[k]-uncarved[k+OFF[d]])/DIST[d];
            if(slope<=CLIFF||slope<=material) continue;
            mask|=1<<d;
        }
        return mask;
    }
    /** An inherited cliff is the original exposed face, not a permanently stronger rock column.
     *  Keep its exact old allowance when intact, then lose only that extra as its top is removed
     *  toward its original foot. Once erosion cuts below every original foot, geology and canyon
     *  support alone remain. Taking all eight faces avoids selecting a different foot abruptly
     *  when two original slopes tie. No new depth scale is needed: each face supplies its own.
     *  This is used only by failure, after the material thresholds have set pins and boundaries. */
    static double inheritedCritical(double[] uncarved,int k,double top,float material) {
        return inheritedCritical(uncarved,k,top,material,cliffFaces(uncarved,k,material));
    }
    private static double inheritedCritical(double[] uncarved,int k,double top,float material,int mask) {
        double threshold=material,original=uncarved[k];
        for(;mask!=0;mask&=mask-1) {
            int d=Integer.numberOfTrailingZeros(mask);
            double foot=uncarved[k+OFF[d]],drop=original-foot,slope=drop/DIST[d];
            if(top<=foot) continue;
            // Preserve the former float rounding exactly on every intact original face.
            double full=(float)(slope*1.02);
            double retained=top>=original?full:material+(full-material)*Noise.smooth((top-foot)/drop);
            threshold=Math.max(threshold,retained);
        }
        return threshold;
    }
    /** One outlet-first slope-failure sweep; fixed river/water pins and held landforms do not
     *  fail or receive talus. Package access lets tests exercise the production sweep directly. */
    static void failSlopes(double[] z,double[] uncarved,float[] critical,boolean[] fixed,boolean[] held,
                           int[] order,double[] talus) {
        failSlopes(z,uncarved,critical,fixed,held,order,talus,cliffFaces(uncarved,critical,fixed,held));
    }
    static void failSlopes(double[] z,double[] uncarved,float[] critical,boolean[] fixed,boolean[] held,
                           int[] order,double[] talus,byte[] cliffs) {
        for(int k:order) {
            if(fixed[k]||held[k]||isEdge(k)) continue;
            double top=z[k];
            double threshold=cliffs[k]==0?critical[k]:inheritedCritical(uncarved,k,top,critical[k],cliffs[k]&255);
            // Only a strictly lower cap can cause failure. Keep the first foot on ties.
            double cap=top;int foot=-1;
            for(int d=0;d<8;d++) {
                int n=k+OFF[d];
                double limit=z[n]+threshold*DIST[d];
                if(limit<cap&&z[n]<top) {cap=limit;foot=n;}
            }
            if(cap<z[k]) {
                double shed=z[k]-cap;z[k]=cap;
                if(foot>=0&&!fixed[foot]&&!held[foot]) {z[foot]+=TALUS*shed*.5;talus[foot]+=TALUS*shed*.5;}
            }
        }
    }
    /** Conserve geometric area and runoff separately over an outlet-first receiver ordering. */
    static void accumulateRunoff(int[] order,int[] receiver,double[] localWater,double[] area,double[] waterArea) {
        Arrays.fill(area,CELL*(double)CELL);
        System.arraycopy(localWater,0,waterArea,0,localWater.length);
        for(int q=order.length-1;q>=0;q--) {
            int k=order[q],r=receiver[k];
            if(r>=0&&r!=k) {area[r]+=area[k];waterArea[r]+=waterArea[k];}
        }
    }
    /** One implicit stream-power sweep. The head threshold stays geometric, as before; above it
     *  the effective water is (A - head) times the catchment's mean runoff. Fixed river/water pins
     *  and held landforms cannot move, regardless of climate. Package access exercises the actual
     *  production sweep on small equal-relief catchments without constructing a whole planet. */
    static void incise(double[] z,boolean[] fixed,boolean[] held,boolean[] outlet,double[] area,double[] waterArea,
                       int[] order,int[] receiver,float[] erodible,double kdt) {
        incise(z,fixed,held,outlet,area,waterArea,order,receiver,erodible,kdt,null,null);
    }
    /** Retain only cuts above the mandatory floor as mobile supply. The floor's own positive
     *  corrections are returned separately, never recycled into this incision ledger. */
    static double incise(double[] z,boolean[] fixed,boolean[] held,boolean[] outlet,double[] area,double[] waterArea,
                         int[] order,int[] receiver,float[] erodible,double kdt,double[] floor,double[] source) {
        double geometricFill=0;
        for(int q=0;q<order.length;q++) {
            int k=order[q];if(fixed[k]||held[k]||area[k]<=HEAD_AREA) continue;
            double wetArea=(area[k]-HEAD_AREA)*(waterArea[k]/area[k]);
            double before=z[k],next;
            if(outlet[k]) {
                int i=k%N,j=k/N,in=(Math.min(N-2,Math.max(1,j)))*N+Math.min(N-2,Math.max(1,i));
                double beyond=z[k]-Math.max(0,z[in]-z[k])/distance(k,in)*CELL;
                double f=kdt*erodible[k]*Math.sqrt(wetArea)/CELL;
                next=(z[k]+f*beyond)/(1+f);
            } else {
                int r=receiver[k];
                if(r<0||r==k||z[k]<=z[r]) continue;
                double f=kdt*erodible[k]*Math.sqrt(wetArea)/distance(k,r);
                next=(z[k]+f*z[r])/(1+f);
            }
            if(floor!=null)next=Math.max(next,floor[k]);
            z[k]=next;
            if(next>before)geometricFill+=next-before;
            else if(source!=null)source[k]+=before-next;
        }
        return geometricFill;
    }
    /** The compulsory height repair is not optional deposition and does not spend or mint load. */
    static double enforceFloors(double[] z,double[] floor,boolean[] fixed,boolean[] held) {
        double raised=0;
        for(int k=0;k<z.length;k++)if(!fixed[k]&&!held[k]&&z[k]<floor[k]) {
            raised+=floor[k]-z[k];z[k]=floor[k];
        }
        return raised;
    }
    /** Test only: what a tile's erosion started from and held, over the whole {@code N x N} grid (row major): the ground, the planed start
     *  surface (+infinity off a floor), which cells were FIXED (pinned), the change the passes left, and the lower bound ({@code floor}) and the
     *  upper bound ({@code ceiling}, another river's hold) the passes kept each free cell between. */
    record Probe(int face,int tx,int tz,double[] uncarved,double[] start,boolean[] fixed,float[] change,double[] floor,double[] ceiling,boolean[] protectedGround,
                 LocalSediment.Budget sediment,double geometricFillVolume,double[] pin) {}
    static volatile java.util.function.Consumer<Probe> probe;
    /** Optional exact settling trace, captured only for selected tiles. Arrays are detached
     *  from generation. A callback must collect only: sampling inside tile construction can recurse. */
    record SettlingTrace(int face,int tx,int tz,double[] before,double[] after,double[] cap,double[] source,double[] arrived,
                         int[] order,int[] receiver,boolean[] fixed,boolean[] held,boolean[] outlet,LocalSediment.Budget budget) {}
    interface SettlingObserver {
        boolean wants(int face,int tx,int tz);
        void accept(SettlingTrace trace);
    }
    static volatile SettlingObserver settlingProbe;
    /** BASE LEVEL: whether the open sea reaches a face grid point -- one of the coarse cells round it is the drainage's
     *  outlet, which only the open sea is (Drainage). */
    private boolean openSea(int face,double gx,double gz) {
        var grid=model.grid;int x=(int)Math.round(gx),z=(int)Math.round(gz);
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) if(model.drainage.downstream(grid.index(face,x+dx,z+dz))<0) return true;
        return false;
    }
    private static double distance(int a,int b) {
        int d=Math.abs(a-b);return d==1||d==N?CELL:DIAG;
    }
    /** Private to one tile. The flood, donor walk and creep never overlap. Only their
     * outputs survive a pass, so the bucket links can borrow the donor arrays, and
     * the heap can borrow the walk stack and the creep copy. */
    static final class Routing {
        final int[] donors,first,stack;
        final double[] scratch;
        final boolean[] seen;
        Routing(int count) {
            donors=new int[count];first=new int[Math.max(count+1,Frontier.BUCKETS)];stack=new int[count];
            scratch=new double[count];seen=new boolean[count];
        }
    }
    /** The priority flood (Barnes, Lehman and Mulla 2014) from every held cell: the filled surface, the order cells leave the
     *  queue in (outlets first, which is an order every receiver precedes its donors in), and each cell's receiver -- the
     *  steepest descent on the filled surface, or across a closed hollow the cell it was reached from. Ties break on the
     *  cell index, so the answer never depends on anything but the heights. */
    static void route(double[] z,boolean[] seeds,double[] filled,int[] order,int[] receiver,Routing work) {
        int count=z.length;
        var heap=new Frontier(z,filled,work);
        boolean[] seen=work.seen;
        System.arraycopy(seeds,0,seen,0,count);
        for(int k=0;k<count;k++) {
            receiver[k]=-1;
            if(seeds[k]) {filled[k]=z[k];receiver[k]=k;heap.push(k,filled[k]);}
        }
        int popped=0;
        while(heap.size>0) {
            int k=heap.pop();order[popped++]=k;
            int i=k%N,j=k/N;boolean inner=i>0&&j>0&&i<N-1&&j<N-1;
            for(int d=0;d<8;d++) {
                int n;
                if(inner) n=k+OFF[d];
                else {
                    int ni=i+DX[d],nj=j+DZ[d];
                    if(ni<0||nj<0||ni>=N||nj>=N) continue;
                    n=nj*N+ni;
                }
                if(seen[n]) continue;seen[n]=true;
                if(z[n]<=filled[k]+1e-4) {filled[n]=filled[k]+1e-4;receiver[n]=k;}
                else filled[n]=z[n];
                heap.push(n,filled[n]);
            }
        }
        // The flood reaches the whole connected grid from any seed. Receivers
        // now read only the completed surface, so visit contiguous rows without
        // changing the flood order used by runoff and incision.
        if(popped==0) return;
        for(int k=0;k<count;k++) {
            if(receiver[k]>=0) continue;
            int i=k%N,j=k/N;double best=0,here=filled[k];int to=-1;
            if(i>0&&j>0&&i<N-1&&j<N-1) {
                // Ascending neighbor index makes the first strictly best slope win
                // the original tie. Use the same divisions, including diagonals.
                int n;double slope;
                n=k-N-1;slope=(here-filled[n])/DIAG;if(slope>best) {best=slope;to=n;}
                n=k-N;slope=(here-filled[n])/CELL;if(slope>best) {best=slope;to=n;}
                n=k-N+1;slope=(here-filled[n])/DIAG;if(slope>best) {best=slope;to=n;}
                n=k-1;slope=(here-filled[n])/CELL;if(slope>best) {best=slope;to=n;}
                n=k+1;slope=(here-filled[n])/CELL;if(slope>best) {best=slope;to=n;}
                n=k+N-1;slope=(here-filled[n])/DIAG;if(slope>best) {best=slope;to=n;}
                n=k+N;slope=(here-filled[n])/CELL;if(slope>best) {best=slope;to=n;}
                n=k+N+1;slope=(here-filled[n])/DIAG;if(slope>best) {best=slope;to=n;}
            } else for(int d=0;d<8;d++) {
                int ni=i+DX[d],nj=j+DZ[d];
                if(ni<0||nj<0||ni>=N||nj>=N) continue;
                int n=nj*N+ni;double s=(filled[k]-filled[n])/DIST[d];
                if(s>best||s==best&&to>=0&&n<to) {if(s>0) {best=s;to=n;}}
            }
            receiver[k]=to;
        }
    }
    /** Steepest descent on the ground as it stands, every seed its own outlet and a cell with no lower neighbour a closed
     *  hollow that keeps its water, then the cells in an order every receiver precedes its donors in (a walk of the donor
     *  tree from each outlet). */
    static void descend(double[] z,boolean[] seeds,int[] order,int[] receiver,Routing work) {
        int count=z.length;
        int[] next=work.donors,first=work.first,stack=work.stack;
        // Each cell reads only z and seeds. Visit high indices first so prepending
        // donors preserves ascending push order and the exact outlet walk.
        Arrays.fill(first,0,count,-1);
        int top=0;
        for(int j=N-1;j>=0;j--) for(int i=N-1;i>=0;i--) {
            int k=j*N+i;
            if(seeds[k]) {receiver[k]=k;stack[top++]=k;continue;}
            double best=0,here=z[k];int to=k;
            if(i>0&&j>0&&i<N-1&&j<N-1) {
                // Independent pairs avoid a chain of eight dependent branches. Compare
                // the rounded slopes, not heights: even distinct drops can divide to
                // the same double. The left side always comes first in OFF order.
                if(DESCEND_SKIP) {
                    double east=(here-z[k+1])/CELL,west=(here-z[k-1])/CELL;
                    double south=(here-z[k+N])/CELL,north=(here-z[k-N])/CELL;
                    double se=(here-z[k+N+1])/DIAG,ne=(here-z[k-N+1])/DIAG;
                    double sw=(here-z[k+N-1])/DIAG,nw=(here-z[k-N-1])/DIAG;
                    int x=east>=west?k+1:k-1,y=south>=north?k+N:k-N;
                    int right=se>=ne?k+N+1:k-N+1,left=sw>=nw?k+N-1:k-N-1;
                    double sx=Math.max(east,west),sy=Math.max(south,north);
                    double sr=Math.max(se,ne),sl=Math.max(sw,nw);
                    int axial=sx>=sy?x:y,diagonal=sr>=sl?right:left;
                    double a=Math.max(sx,sy),b=Math.max(sr,sl);
                    best=Math.max(a,b);
                    if(best>0) to=a>=b?axial:diagonal;
                }
                // The reference scan ignores individual NaNs instead of propagating them.
                if(!DESCEND_SKIP||Double.isNaN(best)) {
                    best=0;
                    for(int d=0;d<8;d++) {
                        int n=k+OFF[d];double s=(here-z[n])/DIST[d];
                        if(s>best) {best=s;to=n;}
                    }
                }
            } else for(int d=0;d<8;d++) {
                int ni=i+DX[d],nj=j+DZ[d];
                if(ni<0||nj<0||ni>=N||nj>=N) continue;
                int n=nj*N+ni;double s=(here-z[n])/DIST[d];
                if(s>best) {best=s;to=n;}
            }
            receiver[k]=to;
            if(to==k) stack[top++]=k;
            else {next[k]=first[to];first[to]=k;}
        }
        // The stack holds outlets in reverse order. Each donor is pushed once
        // when its receiver leaves, so the stack never exceeds the tile size.
        int placed=0;
        while(top>0) {
            int c=stack[--top];order[placed++]=c;
            for(int q=first[c];q>=0;q=next[q]) stack[top++]=q;
        }
    }
    /** THE PRIORITY FLOOD'S QUEUE, as a bucket queue over a small heap: the same cells out in the same order as one {@link Heap}, at a fraction
     *  of its comparisons.
     *
     *  Why the same order. A cell is pushed with a key that is never under the key of the cell being popped (a neighbour is pushed at
     *  max(its own height, the popped key + 1e-4)), so the keys leave in a non-decreasing sweep. Keys are dealt into buckets by
     *  {@code (key-lo)*scale}, which is monotone in the key, so every key in a lower bucket is no greater than every key in a higher one. The
     *  lowest bucket normally goes into a binary heap ordered by key then cell index. A single cell can leave immediately. An equal-height
     *  bucket already in descending index order can instead be reversed into a sorted run. Arrivals in the active bucket always go into the
     *  heap. Taking the lesser of its root and the head of the run preserves the same (key, index) order even when new ties arrive. */
    private static final class Frontier {
        private static final int BUCKETS=8192;
        final double[] filled;final int[] head,next;final double lo,scale;
        final Heap small;int current=-1;int size;
        /** True for the plain binary heap alone (-Drwg.fineFlood=heap), the structure this replaced, kept to measure against. */
        private final boolean plain=!BUCKET_FLOOD;
        Frontier(double[] z,double[] filled,Routing work) {
            this.filled=filled;int count=z.length;
            double min=Double.POSITIVE_INFINITY,max=Double.NEGATIVE_INFINITY;
            for(double v:z) {if(v<min) min=v;if(v>max) max=v;}
            // Keys run from the lowest height to the highest plus the flood's 1e-4 steps (at most one per cell, more than any chain can add).
            double top=max+1e-4*count+1e-3;
            lo=min;scale=(BUCKETS-1)/Math.max(top-min,1e-9);
            head=work.first;next=work.donors;
            if(!plain) Arrays.fill(head,0,BUCKETS,-1);
            small=new Heap(work.stack,work.scratch);
        }
        private int bucket(double key) {
            double b=(key-lo)*scale;
            return b<=0?0:b>=BUCKETS-1?BUCKETS-1:(int)b;
        }
        void push(int k,double key) {
            size++;
            if(plain) {small.push(k,key);return;}
            int b=bucket(key);
            if(b==current) {small.push(k,key);return;}
            next[k]=head[b];head[b]=k;
        }
        // Held sea and lake cells often share a height. The seed scan pushes in
        // increasing index order, so a bucket with only those ties needs a single
        // reversal. Other entries in the current bucket still go to the heap.
        private int run=-1;
        int pop() {
            size--;
            if(plain) return small.pop();
            if(run<0&&small.size==0) {
                int b=current+1;while(head[b]<0) b++;
                current=b;
                int first=head[b];head[b]=-1;
                if(next[first]<0) return first;
                int k=first;
                while(next[k]>=0&&next[k]<k&&filled[next[k]]==filled[first]) k=next[k];
                if(next[k]<0) {
                    for(int i=first;i>=0;) {
                        int following=next[i];next[i]=run;run=i;i=following;
                    }
                } else for(int i=first;i>=0;i=next[i]) small.push(i,filled[i]);
            }
            if(run>=0&&(small.size==0||filled[run]<small.keys[0]||
                    filled[run]==small.keys[0]&&run<small.items[0])) {
                int result=run;run=next[run];return result;
            }
            return small.pop();
        }
    }
    /** A binary min-heap of cell indices keyed on their filled heights, ties broken on the index. Each key is copied in
     *  beside its index when pushed (a cell's filled height never changes once it is pushed), so a comparison reads two
     *  adjacent slots rather than chasing the index into the height array: the same heap, the same comparisons, the same
     *  order out. */
    private static final class Heap {
        final int[] items;final double[] keys;int size;
        Heap(int[] items,double[] keys) {this.items=items;this.keys=keys;}
        private boolean less(int a,int b) {return keys[a]<keys[b]||keys[a]==keys[b]&&items[a]<items[b];}
        private void swap(int a,int b) {int t=items[a];items[a]=items[b];items[b]=t;double u=keys[a];keys[a]=keys[b];keys[b]=u;}
        void push(int k,double key) {
            int at=size++;items[at]=k;keys[at]=key;
            while(at>0) {int up=(at-1)>>1;if(!less(at,up)) break;swap(at,up);at=up;}
        }
        int pop() {
            int top=items[0];--size;items[0]=items[size];keys[0]=keys[size];int at=0;
            while(true) {
                int l=2*at+1,r=l+1,m=at;
                if(l<size&&less(l,m)) m=l;
                if(r<size&&less(r,m)) m=r;
                if(m==at) break;
                swap(at,m);at=m;
            }
            return top;
        }
    }

    // ---------------------------------------------------------------- the rivers' base levels

    /** One traced reach as the tile reads it: its seventeen sample points in the tile's face-local blocks, its belts, and
     *  the chain between the points (see Chain). */
    private record Reach(int from,int home,double[] px,double[] pz,PinWidths widths,Chain chain,double reach,double widest,
                         java.util.function.DoubleBinaryOperator channelAt,boolean starts,boolean ends,
                         int i0,int i1,int j0,int j1,double headLength,double endLength) {}
    /** Every traced reach near the tile holds the cells across its channel and its floodplain belt at a block over its water:
     *  the reach's own projection, as the sampler's channel reads it, so the held ground and the channel cut agree.
     *
     *  The reaches are gathered first, in the order the coarse cells are walked, and then the rows are held across the
     *  pool: a cell is only ever written by its own row's task, and within a row every reach is applied in that same order,
     *  so each cell sees exactly the sequence of updates a single walk of the reaches would give it. */
    private Map<Integer,Reach> riverPins(int face,double x0,double z0,double[] pin,double[] floor,double[] ceiling,float[] critical,float[] gorge,double[] uncarved) {
        var rivers=model.rivers;var grid=model.grid;double cw=model.config.cellWidth();
        double lo=x0-CELL*.5,hi=x0-CELL*.5+N*CELL,loZ=z0-CELL*.5,hiZ=z0-CELL*.5+N*CELL;
        int scan=rivers.maximumChannelScanRadius();
        int gx0=(int)Math.floor(lo/cw)-scan,gx1=(int)Math.ceil(hi/cw)+scan,gz0=(int)Math.floor(loZ/cw)-scan,gz1=(int)Math.ceil(hiZ/cw)+scan;
        // Also supply the tile's edge pass. Preserve the coarse scan order for every row.
        var reaches=new LinkedHashMap<Integer,Reach>();
        for(int gz=gz0;gz<=gz1;gz++) for(int gx=gx0;gx<=gx1;gx++) {
            if(!wrapped&&model.config.topology()!=PlanetConfig.Topology.CUBE&&(gx<0||gz<0||gx>=grid.n||gz>=grid.n)) continue;
            int from=grid.index(face,gx,gz);
            if(!rivers.contains(from)||reaches.containsKey(from)) continue;
            // On a cube a reach over the edge is on another face, and read in that face's frame.
            int home=grid.face(from);
            if(home!=face&&!cube) continue;
            // The reach's footprint: its sample points in blocks, and the widest belt it holds.
            double minX=Double.POSITIVE_INFINITY,maxX=Double.NEGATIVE_INFINITY,minZ=Double.POSITIVE_INFINITY,maxZ=Double.NEGATIVE_INFINITY,reach=0,widest=0;
            // RT-25a: a reach whose bends the small-meander cache serves is pinned at 16 x m stations (at least every channel width),
            // so the apexes, inflections and every 4th L1 node of its bends hold; the belts stay at the 17 stations of the tables.
            int pc=rivers.pinCount(from);
            double[] px=new double[pc+1],pz=new double[pc+1],parameters=new double[pc+1];
            var widths=new PinWidths(rivers,from);
            for(int s=0;s<=pc;s++) {
                double t=rivers.pinParameter(from,s);parameters[s]=t;var p=rivers.point(from,t);
                double[] b=blocks(home,p.x(),p.z(),face);double bx=b[0],bz=b[1];
                if(wrapped) {bx=unwrapNear(bx,(lo+hi)*.5);bz=unwrapNear(bz,(loZ+hiZ)*.5);}
                px[s]=bx;pz[s]=bz;
                minX=Math.min(minX,bx);maxX=Math.max(maxX,bx);minZ=Math.min(minZ,bz);maxZ=Math.max(maxZ,bz);
                // Reuse only exact sixteenths. Migrated bends can have arbitrary stations.
                double station=t*16;int index=(int)station;
                widest=Math.max(widest,station==index&&index>=0&&index<=16?widths.belts[index]:belt(rivers,from,t));
            }
            for(double belt:widths.belts) widest=Math.max(widest,belt);
            reach=widest+FILL_REACH;
            if(Double.isNaN(minX)||Double.isNaN(minZ)) continue;// round a cube's corner, out of this face's plane
            int i0=Math.max(0,(int)Math.floor((minX-reach-x0)/CELL)),i1=Math.min(N-1,(int)Math.ceil((maxX+reach-x0)/CELL));
            int j0=Math.max(0,(int)Math.floor((minZ-reach-z0)/CELL)),j1=Math.min(N-1,(int)Math.ceil((maxZ+reach-z0)/CELL));
            java.util.function.DoubleBinaryOperator channelAt=rivers.migrated(from)?(t,d)->widths.channel(t):null;
            reaches.put(from,new Reach(from,home,px,pz,widths,new Chain(px,pz,parameters),reach,widest,channelAt,rivers.headStart(from),rivers.openEnd(from),i0,i1,j0,j1,
                    Math.hypot(px[1]-px[0],pz[1]-pz[0]),Math.hypot(px[pc]-px[pc-1],pz[pc]-pz[pc-1])));
        }
        if(reaches.isEmpty()) return reaches;
        var ordered=reaches.values();
        java.util.stream.IntStream.range(0,N).parallel().forEach(j->{
            double[] near=new double[3];
            for(var r:ordered) {
                if(j<r.j0()||j>r.j1()) continue;
                near[2]=-1;
                for(int i=r.i0();i<=r.i1();i++) pinCell(face,r,i,j,x0,z0,near,pin,floor,ceiling,critical,gorge,uncarved);
            }
        });
        return reaches;
    }
    /** VF-3: the valley floors of the reaches the tables hold that touch the tile, written as a planed START surface into {@code start}
     *  (design 3.3, {@link FloorPlaning}). The reaches come from the tables' box index ({@link FloorBoxIndex#gather}), whose boxes
     *  hold the floors themselves, so a floor wider than the pin reach is found. Every cell's value is a minimum over the reaches,
     *  and the reaches may be applied in any order. Also raises {@code floor} to {@code held - 1} within twice the wetted width of
     *  a channel: a free floor cell never erodes below the channel's own base level there. */
    /** The depth, metres, of a closed hollow on a planed floor that the end-of-erosion fill leaves (a swale or a backswamp). */
    static final double SWALE_KEEP=FloorPlaning.SWALE_KEEP;
    private void planeFloors(int face,double x0,double z0,double[] uncarved,double[] pin,double[] floor,double[] ceiling,boolean[] skip,double[] start,double[] cap,double[] phiAt,
                             double[] lift,double[] weight) {
        var tables=model.valleyFloors;var rivers=model.rivers;var grid=model.grid;
        double lo=x0-CELL*.5,hi=x0-CELL*.5+N*CELL,loZ=z0-CELL*.5,hiZ=z0-CELL*.5+N*CELL;
        double ox=cube?CubeAtlas.originX(side,face):-side/2.0,oz=cube?CubeAtlas.originZ(side,face):-side/2.0;
        int[] slots=tables.index().gather(face,lo+ox,loZ+oz,hi+ox,hiZ+oz);
        var reaches=new ArrayList<FloorPlaning.Reach>();
        for(int slot:slots) {
            var reach=reachIn(slot,face,lo,hi,loZ,hiZ);
            if(reach!=null) reaches.add(reach);
        }
        if(reaches.isEmpty()) return;
        // weight is the fresh, zeroed routing scratch. All rows finish before routing.
        Arrays.fill(lift,Double.NEGATIVE_INFINITY);
        java.util.stream.IntStream.range(0,N).parallel().forEach(j->{
            for(var r:reaches) {
                int[] w=FloorPlaning.window(r,N,x0,z0,CELL);
                if(j<w[2]||j>w[3]) continue;
                FloorPlaning.row(r,j,w[0],w[1],x0,z0,CELL,uncarved,pin,ceiling,skip,(lx,lz)->depositAt(face,lx,lz),
                        (lx,lz)->overbankAt(face,lx,lz),start,weight,lift,cap,phiAt,N);
            }
        });
        FloorPlaning.finish(start,weight,uncarved);
        if(!FloorPlaning.revertProofNoLift) for(int k=0;k<lift.length;k++) if(lift[k]>floor[k]) floor[k]=lift[k];
    }
    /** One reach as {@link #planeFloors} builds it for a tile: its 17 points in the tile's frame, then {@link #floorReach} (tread tier included), or null
     *  when it belongs to another face or a point is off the tile's frame. The one path production and the tests take. */
    private FloorPlaning.Reach reachIn(int slot,int face,double lo,double hi,double loZ,double hiZ) {
        var axis=axisIn(slot,face,lo,hi,loZ,hiZ);
        return axis==null?null:floorReach(axis.from,face,axis.px,axis.pz);
    }
    private record FloorAxis(int from,double[] px,double[] pz) {}
    private FloorAxis axisIn(int slot,int face,double lo,double hi,double loZ,double hiZ) {
        var rivers=model.rivers;
        int from=model.valleyFloors.cell(slot),home=model.grid.face(from);
        if(home!=face&&!cube) return null;
        double[] px=new double[17],pz=new double[17];
        for(int s=0;s<=16;s++) {
            // F was measured against the pre-migration valley. Moving this axis with the channel would
            // move the valley walls too, and disagree with the tables' spatial index.
            var p=rivers.legacyPoint(from,s/16.);
            double[] b=blocks(home,p.x(),p.z(),face);double bx=b[0],bz=b[1];
            if(wrapped) {bx=unwrapNear(bx,(lo+hi)*.5);bz=unwrapNear(bz,(loZ+hiZ)*.5);}
            if(Double.isNaN(bx)||Double.isNaN(bz)) return null;
            px[s]=bx;pz[s]=bz;
        }
        return new FloorAxis(from,px,pz);
    }
    /** Boundary cones need the fixed axis, grade and floor widths only. The interior
     *  planation alone uses deposits, swales and the raster of old terrace treads. */
    record EdgeFloor(Chain chain,double[] held,double[] f) {}
    EdgeFloor edgeFloor(int slot,int face,double lo,double hi,double loZ,double hiZ) {
        var axis=axisIn(slot,face,lo,hi,loZ,hiZ);
        if(axis==null) return null;
        // Reject only when every station is beyond the same side of the tile,
        // allowing the full projection margin. The migrated channel is independent.
        double pad=OUTSIDE+1;
        boolean west=true,east=true,north=true,south=true;
        for(int s=0;s<=16;s++) {
            west&=axis.px[s]<lo-pad;east&=axis.px[s]>hi+pad;
            north&=axis.pz[s]<loZ-pad;south&=axis.pz[s]>hiZ+pad;
            if(!(west||east||north||south)) break;
        }
        if(west||east||north||south) return null;
        var tables=model.valleyFloors;
        double[] held=new double[17],f=new double[34];
        for(int s=0;s<=16;s++) {
            held[s]=model.rivers.grade(axis.from,s/16.)+1;
            for(int sd=0;sd<2;sd++) f[2*s+sd]=tables.f(slot,s,sd);
        }
        return new EdgeFloor(new Chain(axis.px,axis.pz),held,f);
    }
    /** {@link #reachIn} for the tile {@code (tx, tz)} of a face (tests: the reach exactly as the planation of that tile reads it). */
    FloorPlaning.Reach reachForTile(int slot,int face,int tx,int tz) {
        double lo=tx*TILE-MARGIN,loZ=tz*TILE-MARGIN;
        return reachIn(slot,face,lo,lo+N*CELL,loZ,loZ+N*CELL);
    }
    /** The reach in slot order as the planation reads it, from its 17 points in the tile's frame. */
    private FloorPlaning.Reach floorReach(int from,int face,double[] px,double[] pz) {
        var tables=model.valleyFloors;int slot=tables.slotOf(from);
        if(slot<0) return null;
        var rivers=model.rivers;
        double[] held=new double[17],half=new double[17],f=new double[34],eMax=new double[34],swale=new double[34],terrace=new double[17];
        double dep=0;
        for(int s=0;s<=16;s++) {
            double t=s/16.;
            held[s]=rivers.grade(from,t)+1;half[s]=rivers.legacyChannelWidth(from,t,0);terrace[s]=rivers.terrace(from,t);
            for(int sd=0;sd<2;sd++) {f[2*s+sd]=tables.f(slot,s,sd);eMax[2*s+sd]=tables.eMax(slot,s,sd);swale[2*s+sd]=tables.swale(slot,s,sd);}
            dep+=depositAt(face,px[s],pz[s]);
        }
        var reach=new FloorPlaning.Reach(slot,px,pz,held,half,f,eMax,swale,tables.phiShare(slot),Noise.clamp(rivers.floodiness(from),0,1),dep/17);
        // VF-5 (T12): the older floor's treads where the reach's terrace reading allows them (lowering only); the same method the tests call
        return reach.withTreads(tables.tread(slot),terrace);
    }
    /** The coarse deposit (R406) at a tile-frame point, metres. */
    private double depositAt(int face,double lx,double lz) {
        double u=lx*2/side-1,v=lz*2/side-1;int f=face;
        if(cube) {var p=CubeProjection.canonical(face,u,v);f=p.face();u=p.u();v=p.v();}
        else if(wrapped) {u-=2*Math.floor((u+1)/2);v-=2*Math.floor((v+1)/2);}
        return model.grid.interpolate(model.depositField(),f,u,v);
    }
    /** Same immutable bilinear support as the sampler, expressed in this tile's face frame. */
    private double overbankAt(int face,double lx,double lz) {
        double u=lx*2/side-1,v=lz*2/side-1;int f=face;
        if(cube) {var p=CubeProjection.canonical(face,u,v);f=p.face();u=p.u();v=p.v();}
        else if(wrapped) {u-=2*Math.floor((u+1)/2);v-=2*Math.floor((v+1)/2);}
        return model.overbankSupport(f,u,v);
    }
    /** One reach's hold on one cell (riverPins). */
    private void pinCell(int face,Reach r,int i,int j,double x0,double z0,double[] near,double[] pin,double[] floor,double[] ceiling,
                         float[] critical,float[] gorge,double[] uncarved) {
        var rivers=model.rivers;double cw=model.config.cellWidth();
        int from=r.from();double reach=r.reach(),widest=r.widest();double[] belts=r.widths().belts;
        double lx=x0+i*CELL,lz=z0+j*CELL;
        // The chain of the reach's sample points first: out past the belt it is as good as the reach itself for a
        // floor and a ceiling that change by metres over tens of metres; the exact projection only near the belt,
        // where the held ground has to meet the channel the sampler cuts.
        if(!r.chain().projectRow(lx,lz,reach,near)) return;
        if(near[0]>reach) return;
        double t,d;
        if(near[0]<widest+SAG) {
            double[] at2=cells(face,lx,lz,r.home());
            if(at2==null) return;
            long projection=rivers.project(from,at2[0],at2[1]);
            t=rivers.fallParameter(from,projection);d=Math.sqrt(RiverNetwork.distanceSquared(projection))*cw;
        } else {t=near[1];d=near[0];}
        double past=pastEnd(t,r,lx,lz);
        if(past>CELL) return;
        double at=Noise.clamp(t,0,1)*16;int low=Math.min(15,(int)at);
        double belt=Noise.lerp(belts[low],belts[low+1],at-low);
        if(r.channelAt()==null&&d>belt+FILL_REACH) return;
        // A farther but wider section may contain this column even when the nearest section does
        // not. Use the tile's already-built chain and the physical channel radii only; asking the
        // optional sampled envelope here would demand lazy braid plans from inside an erosion tile.
        // Apply the same continuous radius to the safety bounds, not just the binary channel pin.
        double channel=r.chain().sectionRadius(lx,lz,d,r.widths().channel(t),widest,r.channelAt());
        double support=r.channelAt()==null?belt:Math.max(belt,channel);
        if(d>support+FILL_REACH) return;
        double held=rivers.grade(from,t)+1;
        int k=j*N+i;
        // Past a head, or past an end that runs into nothing traced, the held ground ends square across the reach
        // within a cell: measured round the end point it was a disc, and every head a capsule of floodplain ringed
        // by bedrock (R411's surface map at SMALL X-6528 Z-640).
        if(past>0) {
            d=Math.max(d,support+past*FILL_REACH/CELL);
        }
        // The channel is held wherever it runs; the floodplain beyond it only where the ground stands within a few
        // metres of the river, which is where a river lays one: drawn as a strip of the belt's width regardless, it
        // cut a flat 120 m swathe through a mountain beside a MEDIUM lake (X-19036 Z-1675, 71 m of it gone).
        boolean activeFloor=model.valleyFloors!=null;
        // Only the channel is a fixed base level when the valley-floor solver is present. The old
        // flood-belt pin skipped planation, erosion and deposition on the very ground they should shape.
        if(d<=support&&(d<=channel||!activeFloor&&uncarved[k]<=held+FLOOD_RISE)) {if(Double.isNaN(pin[k])||held<pin[k]) pin[k]=held;}
        double e=Math.max(0,d-belt);
        // FloorPlaning owns the erosion-tested floodplain. Its swales must not be raised back to a
        // uniform water datum throughout the old belt after each erosion pass. With that solver active,
        // these broad safety bounds open from the channel edge; the channel pin and canyon's belt
        // distance stay unchanged. One formula across the former belt edge avoids a new terrace there.
        double f=bankFloor(held,d,channel,belt,activeFloor),c=bankCeiling(held,d,channel,belt,activeFloor);
        if(f>floor[k]) floor[k]=f;
        if(c<ceiling[k]) ceiling[k]=c;
        if(e<CANYON_REACH) {
            double canyon=Math.max(rivers.canyon(from,t),rivers.slot(from,t));
            if(canyon>0) {
                double strength=canyon*(1-Noise.smooth(e/CANYON_REACH));
                gorge[k]=(float)Math.max(gorge[k],strength);
                // A canyon is a narrow gorge in ground that stands: its floor a few metres wide, its walls rising off
                // that floor at the angle its rock holds, and the ground beyond left where it stood rather than worn
                // down with the valley round an open river -- the coarse erosion graded the whole cell the river runs
                // in, and a gorge standing in high ground is only drawn this close to it.
                double width=CANYON_FLOOR*canyon;
                if(e<=width&&strength>.5) {if(Double.isNaN(pin[k])||held<pin[k]) pin[k]=held;}
                double wall=held+critical[k]*(1+CANYON*canyon)*Math.max(0,e-width);
                floor[k]=Math.max(floor[k],Math.min(uncarved[k],wall)-(1-strength)*CANYON_FADE);
            }
        }
    }
    /** The tile's edge holds the ground, but not above what the rivers beyond it have cut: a hillside that drains to a river
     *  outside the tile is lowered with that river in the tile that holds it, and here the edge it drains across is lowered
     *  as far, to the slope its rock holds up from that river's bank. Without it two tiles put one hillside tens of metres
     *  apart wherever its river lay inside one of them and outside the other. */
    private void boundaryCones(int face,double x0,double z0,double[] pin,double[] uncarved,float[] critical,double[] start,Map<Integer,Reach> prepared) {
        var rivers=model.rivers;var grid=model.grid;double cw=model.config.cellWidth();
        double lo=x0-CELL*.5,hi=x0-CELL*.5+N*CELL,loZ=z0-CELL*.5,hiZ=z0-CELL*.5+N*CELL;
        int scan=rivers.maximumChannelScanRadius();
        int gx0=(int)Math.floor((lo-OUTSIDE)/cw)-scan,gx1=(int)Math.ceil((hi+OUTSIDE)/cw)+scan,gz0=(int)Math.floor((loZ-OUTSIDE)/cw)-scan,gz1=(int)Math.ceil((hiZ+OUTSIDE)/cw)+scan;
        int[] edge=new int[4*N-4];int edges=0;
        for(int j=0;j<N;j++) for(int i=0;i<N;i++) if(i==0||j==0||i==N-1||j==N-1) edge[edges++]=j*N+i;
        double[] cone=new double[edges];Arrays.fill(cone,Double.POSITIVE_INFINITY);
        var seen=new java.util.HashSet<Integer>();
        double[] near=new double[2];
        for(int gz=gz0;gz<=gz1;gz++) for(int gx=gx0;gx<=gx1;gx++) {
            if(!wrapped&&model.config.topology()!=PlanetConfig.Topology.CUBE&&(gx<0||gz<0||gx>=grid.n||gz>=grid.n)) continue;
            int from=grid.index(face,gx,gz);
            if(!rivers.contains(from)||!seen.add(from)) continue;
            int home=grid.face(from);
            if(home!=face&&!cube) continue;
            // The tile face and unwrap centre are identical to riverPins. Reuse the
            // exact stations and width table, but keep this wider scan (and its order).
            var prior=prepared.get(from);
            Chain chain;
            PinWidths widths;
            if(prior!=null) {
                chain=prior.chain();
                widths=prior.widths();
            } else {
                int pc=rivers.pinCount(from);
                double[] px=new double[pc+1],pz=new double[pc+1],parameters=new double[pc+1];
                for(int s=0;s<=pc;s++) {
                    parameters[s]=rivers.pinParameter(from,s);
                    var p=rivers.point(from,parameters[s]);double[] b=blocks(home,p.x(),p.z(),face);double bx=b[0],bz=b[1];
                    if(wrapped) {bx=unwrapNear(bx,(lo+hi)*.5);bz=unwrapNear(bz,(loZ+hiZ)*.5);}
                    px[s]=bx;pz[s]=bz;
                }
                chain=new Chain(px,pz,parameters);
                widths=new PinWidths(rivers,from);
            }
            java.util.function.DoubleBinaryOperator channelAt=prior!=null?prior.channelAt():
                    rivers.migrated(from)?(t,d)->widths.channel(t):null;
            double widestChannel=0;
            if(channelAt!=null) for(double t:chain.parameter) widestChannel=Math.max(widestChannel,widths.channel(t));
            double[] belts=widths.belts;
            // VF-3: the hillside rises from the floor's far edge F, not from the belt, where the tables hold the reach.
            int slot=model.valleyFloors==null?-1:model.valleyFloors.slotOf(from);
            var floorReach=start==null||slot<0?null:edgeFloor(slot,face,lo,hi,loZ,hiZ);
            // A migrated river and its fixed floor have independent footprints.
            if(!chain.reachesTile(x0,z0,OUTSIDE)&&(floorReach==null||!floorReach.chain.reachesTile(x0,z0,OUTSIDE))) continue;
            double[] where=new double[4];
            for(int q=0;q<edges;q++) {
                int k=edge[q];double lx=x0+(k%N)*CELL,lz=z0+(k/N)*CELL;
                double candidate=Double.POSITIVE_INFINITY;
                if(chain.project(lx,lz,OUTSIDE,near)&&near[0]<=OUTSIDE) {
                    double d=near[0],t=near[1];
                    double at=Noise.clamp(t,0,1)*16;int low=Math.min(15,(int)at);
                    double width=model.valleyFloors!=null?widths.channel(t):Noise.lerp(belts[low],belts[low+1],at-low);
                    if(model.valleyFloors!=null)width=chain.sectionRadius(lx,lz,d,width,widestChannel,channelAt);
                    candidate=rivers.grade(from,t)+1+critical[k]*Math.max(0,d-width);
                }
                // The fixed valley can reach this edge even when the migrated channel has moved
                // farther away than OUTSIDE. Test both footprints independently. This existing
                // fixed-floor datum still controls the outer simulation edge for tile consistency.
                if(floorReach!=null&&FloorPlaning.locate(floorReach.chain,lx,lz,OUTSIDE,near,where)) {
                    int s=Math.min(15,(int)where[1]);int side=(int)where[2];double w=where[1]-s;
                    double fw=floorReach.f[2*s+side]+(floorReach.f[2*s+2+side]-floorReach.f[2*s+side])*w;
                    double fh=Noise.lerp(floorReach.held[s],floorReach.held[s+1],w);
                    candidate=Math.min(candidate,fh+critical[k]*Math.max(0,near[0]-fw));
                }
                cone[q]=Math.min(cone[q],candidate);
            }
        }
        for(int q=0;q<edges;q++) {int k=edge[q];if(cone[q]<uncarved[k]&&(Double.isNaN(pin[k])||cone[q]<pin[k])) pin[k]=cone[q];}
    }
    /** A reach's chain of sample points as segments, for the distance from a cell to it and the parameter along the reach of
     *  the nearest point: exactly what a walk of every segment in order gives (the first strictly nearest wins), with the
     *  per-segment arithmetic done once rather than per cell and shortcuts that cannot change an answer. A cell whose
     *  distance to the chain's bounding box is more than a metre past the caller's cut-off is refused without projecting
     *  (the chain is never nearer than its box, so the caller would have refused it); and a segment whose own box already
     *  lies further than the best distance found so far is skipped, with a margin far past the rounding either distance
     *  carries, since a segment no nearer than the best cannot replace it. */
    static final class Chain {
        final int n;final double[] ax,az,vx,vz,vv,minX,maxX,minZ,maxZ;
        private static final int GROUP=8;
        private final double[] bounds;
        final double boxMinX,boxMaxX,boxMinZ,boxMaxZ;
        final double[] parameter,px,pz;
        Chain(double[] px,double[] pz) {this(px,pz,null);}
        Chain(double[] px,double[] pz,double[] parameter) {
            this.parameter=parameter;this.px=px;this.pz=pz;
            n=px.length-1;ax=new double[n];az=new double[n];vx=new double[n];vz=new double[n];vv=new double[n];
            minX=new double[n];maxX=new double[n];minZ=new double[n];maxZ=new double[n];
            double bx0=Double.POSITIVE_INFINITY,bx1=Double.NEGATIVE_INFINITY,bz0=Double.POSITIVE_INFINITY,bz1=Double.NEGATIVE_INFINITY;
            for(int s=0;s<n;s++) {
                ax[s]=px[s];az[s]=pz[s];vx[s]=px[s+1]-ax[s];vz[s]=pz[s+1]-az[s];vv[s]=vx[s]*vx[s]+vz[s]*vz[s];
                minX[s]=Math.min(px[s],px[s+1]);maxX[s]=Math.max(px[s],px[s+1]);minZ[s]=Math.min(pz[s],pz[s+1]);maxZ[s]=Math.max(pz[s],pz[s+1]);
            }
            for(int s=0;s<=n;s++) {bx0=Math.min(bx0,px[s]);bx1=Math.max(bx1,px[s]);bz0=Math.min(bz0,pz[s]);bz1=Math.max(bz1,pz[s]);}
            // The first group always runs. Store only the later groups, in station order.
            bounds=n<=GROUP?null:new double[4*((n-1)/GROUP)];
            for(int start=GROUP,b=0;start<n;start+=GROUP,b+=4) {
                double x0=px[start],x1=x0,z0=pz[start],z1=z0;
                int end=Math.min(n,start+GROUP);
                for(int i=start+1;i<=end;i++) {
                    x0=Math.min(x0,px[i]);x1=Math.max(x1,px[i]);
                    z0=Math.min(z0,pz[i]);z1=Math.max(z1,pz[i]);
                }
                bounds[b]=x0;bounds[b+1]=x1;bounds[b+2]=z0;bounds[b+3]=z1;
            }
            boxMinX=bx0;boxMaxX=bx1;boxMinZ=bz0;boxMaxZ=bz1;
        }
        /** The radius at the geometric nearest foot that gives membership in the union of all
         *  physical sections. Geometric station and grade stay independent. The ratio is queried
         *  throughout the caller's support, with no near/far switch that could step its floor.
         *  A null callback is the exact legacy path; the callback includes the minimum pin radius. */
        double sectionRadius(double x,double z,double distance,double nearestRadius,double maximumRadius,
                             java.util.function.DoubleBinaryOperator radiusAt) {
            if(radiusAt==null||parameter==null||distance==0)return nearestRadius;
            double ratio=RiverSectionEnvelope.ratio(parameter,px,pz,x,z,maximumRadius,radiusAt);
            return ratio>0&&Double.isFinite(ratio)?Math.max(nearestRadius,distance/ratio):nearestRadius;
        }
        /** Squared distance from a point to a box; NaN where the box is (a cube's corner), which refuses nothing. */
        private static double box(double x,double z,double x0,double x1,double z0,double z1) {
            double dx=Math.max(0,Math.max(x0-x,x-x1)),dz=Math.max(0,Math.max(z0-z,z-z1));
            return dx*dx+dz*dz;
        }
        /** Apply the same box test as project to the entire grid of cell centres.
         *  Each separation is a lower bound for every edge cell. NaN refuses nothing. */
        boolean reachesTile(double x0,double z0,double cutoff) {
            double far=cutoff+1;
            int span=(N-1)*CELL;
            double dx=Math.max(0,Math.max(boxMinX-(x0+span),x0-boxMaxX));
            double dz=Math.max(0,Math.max(boxMinZ-(z0+span),z0-boxMaxZ));
            return !(dx*dx+dz*dz>far*far);
        }
        /** Into out: the distance and the parameter, as the walk gives them; false where the cell lies more than a metre
         *  past the cut-off from the chain's box, which the caller refuses anyway. */
        boolean project(double x,double z,double cutoff,double[] out) {
            return project(x,z,cutoff,out,false);
        }
        /** Slot 2 belongs to one row of one reach. Only the segment id is reused.
         *  Reprojecting that segment at the new cell gives an upper bound, never a winner.
         *  The original strict scan still chooses the first nearest, including exact ties. */
        boolean projectRow(double x,double z,double cutoff,double[] out) {
            return project(x,z,cutoff,out,true);
        }
        private boolean project(double x,double z,double cutoff,double[] out,boolean row) {
            double far=cutoff+1;
            if(box(x,z,boxMinX,boxMaxX,boxMinZ,boxMaxZ)>far*far) return false;
            double best=Double.POSITIVE_INFINITY,limit=best,fraction=0;
            int nearest=-1;
            if(row&&out[2]>=0) {
                int s=(int)out[2];
                double dx=x-ax[s],dz=z-az[s];
                double t=vv[s]>0?Noise.clamp((dx*vx[s]+dz*vz[s])/vv[s],0,1):0;
                dx-=vx[s]*t;dz-=vz[s]*t;
                double d=dx*dx+dz*dz;
                limit=d+1e-6*(1+d);
            }
            for(int start=0;start<n;start+=GROUP) {
                // Every segment box in this group is inside this box. A NaN refuses nothing.
                if(start>0) {
                    int b=4*(start/GROUP-1);
                    if(box(x,z,bounds[b],bounds[b+1],bounds[b+2],bounds[b+3])>limit) continue;
                }
                int end=Math.min(n,start+GROUP);
                for(int s=start;s<end;s++) {
                    if(box(x,z,minX[s],maxX[s],minZ[s],maxZ[s])>limit) continue;
                    double ax=this.ax[s],az=this.az[s],vx=this.vx[s],vz=this.vz[s],vv=this.vv[s];
                    double t=0;
                    if(vv>0) {
                        double dot=(x-ax)*vx+(z-az)*vz;
                        // For a finite positive divisor the endpoints are known before division.
                        t=vv==Double.POSITIVE_INFINITY?Noise.clamp(dot/vv,0,1):dot<=0?0:dot>=vv?1:dot/vv;
                    }
                    double dx=x-ax-vx*t,dz=z-az-vz*t,d=dx*dx+dz*dz;
                    if(d<best) {
                        best=d;limit=Math.min(limit,best+1e-6*(1+best));
                        nearest=s;fraction=t;
                    }
                }
            }
            // Only the first strictly closest segment contributes a station.
            double at=nearest<0?0:parameter==null?(nearest+fraction)/n
                    :Noise.lerp(parameter[nearest],parameter[nearest+1],fraction);
            if(row)out[2]=nearest;
            out[0]=Math.sqrt(best);out[1]=at;
            return true;
        }
    }
    /** pastEnd, with the head's and the end's lengths the reach already holds: the same arithmetic on the same doubles. */
    private static double pastEnd(double t,Reach r,double x,double z) {
        double[] px=r.px(),pz=r.pz();int n=px.length-1;
        if(t<=1e-6&&r.starts()) {
            double tx=px[1]-px[0],tz=pz[1]-pz[0],len=r.headLength();
            return len>0?-((x-px[0])*tx+(z-pz[0])*tz)/len:0;
        }
        if(t>=1-1e-6&&r.ends()) {
            double tx=px[n]-px[n-1],tz=pz[n]-pz[n-1],len=r.endLength();
            return len>0?((x-px[n])*tx+(z-pz[n])*tz)/len:0;
        }
        return 0;
    }
    /** Metres a point lies past a reach's open end along the reach's heading there (zero or less where it does not, or the
     *  end runs on into another traced reach), from the chain of the reach's sample points. */
    private static double pastEnd(int from,double t,double[] px,double[] pz,double x,double z,boolean starts,boolean ends) {
        int n=px.length-1;
        if(t<=1e-6&&starts) {
            double tx=px[1]-px[0],tz=pz[1]-pz[0],len=Math.hypot(tx,tz);
            return len>0?-((x-px[0])*tx+(z-pz[0])*tz)/len:0;
        }
        if(t>=1-1e-6&&ends) {
            double tx=px[n]-px[n-1],tz=pz[n]-pz[n-1],len=Math.hypot(tx,tz);
            return len>0?((x-px[n])*tx+(z-pz[n])*tz)/len:0;
        }
        return 0;
    }
    /** Distance from a point to a polyline, and how far a reach's curve can stand off the chord between two of its seventeen
     *  sample points (a sixteenth of a reach of at most a few hundred metres, with its meander): a generous bound. */
    private static double chain(double[] px,double[] pz,double x,double z) {
        double best=Double.POSITIVE_INFINITY;
        for(int s=0;s+1<px.length;s++) {
            double ax=px[s],az=pz[s],vx=px[s+1]-ax,vz=pz[s+1]-az,vv=vx*vx+vz*vz;
            double t=vv>0?Noise.clamp(((x-ax)*vx+(z-az)*vz)/vv,0,1):0;
            double dx=x-ax-vx*t,dz=z-az-vz*t;best=Math.min(best,dx*dx+dz*dz);
        }
        return Math.sqrt(best);
    }
    /** The same, with the parameter along the reach of the nearest point. */
    private static double[] chainProject(double[] px,double[] pz,double x,double z) {
        double best=Double.POSITIVE_INFINITY,at=0;
        for(int s=0;s+1<px.length;s++) {
            double ax=px[s],az=pz[s],vx=px[s+1]-ax,vz=pz[s+1]-az,vv=vx*vx+vz*vz;
            double t=vv>0?Noise.clamp(((x-ax)*vx+(z-az)*vz)/vv,0,1):0;
            double dx=x-ax-vx*t,dz=z-az-vz*t,d=dx*dx+dz*dz;
            if(d<best) {best=d;at=(s+t)/(px.length-1);}
        }
        return new double[]{Math.sqrt(best),at};
    }
    static final double SAG=12;
    /** How far beyond a tile's edge a river is looked for (boundaryCones). */
    static final double OUTSIDE=384;
    /** The slope of the wall a river's floor gives way in where it meets a lower river's: seventy degrees. */
    static final double FALL_WALL=2.75;
    /** How much steeper than its open slopes rock stands beside a canyon at full strength, and how far from the belt. */
    static final double CANYON=2.5,CANYON_REACH=60;
    /** Metres of flat gorge floor either side of a canyon's belt at full strength, and how far under the rim a weak one's
     *  floor lies (so a canyon's hold on its rim fades in with its strength). */
    static final double CANYON_FLOOR=12,CANYON_FADE=60;
    /** Beside a river the ground may fall away from its bank no faster than this floor: a twentieth, steepening with the
     *  square of the distance, out to FILL_REACH metres past the belt, where it lies fifty metres under the bank. */
    static final double FILL_SLOPE=.05,FILL_CURVE=.002,FILL_REACH=150;
    /** Metres over a river's bank the ground may stand and still be its floodplain, held level with it. */
    static final double FLOOD_RISE=6;
    /** Broad erosion bounds, not the floodplain profile. With a floor solver the channel is their
     * origin; without one the legacy belt keeps precisely its old arithmetic. */
    static double bankFloor(double held,double d,double channel,double belt,boolean activeFloor) {
        double distance=Math.max(0,d-(activeFloor?channel:belt));
        double release=activeFloor?Noise.smooth(Noise.clamp((d-channel)/CELL,0,1)):0;
        return held-release-FILL_SLOPE*distance-FILL_CURVE*distance*distance;
    }
    static double bankCeiling(double held,double d,double channel,double belt,boolean activeFloor) {
        double distance=Math.max(0,d-(activeFloor?channel:belt));
        double release=activeFloor?Noise.smooth(Noise.clamp((d-channel)/CELL,0,1)):0;
        return held+FLOOD_RISE*release+FALL_WALL*distance;
    }
    /** Keep the exact endpoint widths already computed for the belt table. Many projections
     *  clamp to a tip. Interior projections still evaluate the full hydraulic law. */
    static final class PinWidths {
        final double[] belts=new double[17];
        private final RiverNetwork rivers;
        private final int from;
        private final double first,last;
        PinWidths(RiverNetwork rivers,int from) {
            this.rivers=rivers;this.from=from;
            double a=effective(rivers,from,0),b=effective(rivers,from,1);
            first=Math.max(a,.72*CELL);last=Math.max(b,.72*CELL);
            belts[0]=beltForWidth(rivers,from,a);belts[16]=beltForWidth(rivers,from,b);
            for(int s=1;s<16;s++) belts[s]=belt(rivers,from,s/16.);
        }
        double channel(double t) {
            if(t==0)return first;
            if(t==1)return last;
            return Math.max(effective(rivers,from,t),.72*CELL);
        }
    }
    private static double effective(RiverNetwork rivers,int from,double t) {
        double main=rivers.channelWidth(from,t,0),width=rivers.effectiveWidth(from,main);
        if(rivers.migrated(from))width=Math.max(width,main);
        return width;
    }
    /** How far either side of its centreline a reach holds the ground at its floodplain: its channel, and the belt a river
     *  that carries enough to wander has laid its floodplain across. */
    static double belt(RiverNetwork rivers,int from,double t) {
        return beltForWidth(rivers,from,effective(rivers,from,t));
    }
    private static double beltForWidth(RiverNetwork rivers,int from,double width) {
        double flood=Noise.clamp(rivers.floodiness(from),0,1);
        // At least the cells the channel runs through, however narrow it is: a small stream is held along its line and the
        // erosion cuts its vee from there, with no floor it has not laid.
        return Math.max(width,.72*CELL)+flood*Math.min(8*width,120);
    }
    private double unwrapNear(double x,double near) {return x-side*Math.rint((x-near)/side);}
    /** A grid point of face g in face f's face-local blocks, past f's edge where it lies beyond it. */
    private double[] blocks(int g,double gx,double gz,int f) {
        double cw=model.config.cellWidth();
        if(g==f) return new double[]{(gx+.5)*cw,(gz+.5)*cw};
        int n=model.grid.n;
        Vec3 p=CubeProjection.direction(g,(gx+.5)*2/n-1,(gz+.5)*2/n-1);
        if(!CubeProjection.facing(f,p)) return new double[]{Double.NaN,Double.NaN};
        double[] uv=CubeProjection.onFace(f,p);
        return new double[]{(uv[0]+1)*side*.5,(uv[1]+1)*side*.5};
    }
    /** Face f's face-local block point in face g's grid coordinates, or null where g's plane cannot hold it. */
    private double[] cells(int f,double lx,double lz,int g) {
        double cw=model.config.cellWidth();
        if(g==f) return new double[]{lx/cw-.5,lz/cw-.5};
        int n=model.grid.n;
        Vec3 p=CubeProjection.direction(f,lx*2/side-1,lz*2/side-1);
        if(!CubeProjection.facing(g,p)) return null;
        double[] uv=CubeProjection.onFace(g,p);
        return new double[]{(uv[0]+1)*n*.5-.5,(uv[1]+1)*n*.5-.5};
    }
}
