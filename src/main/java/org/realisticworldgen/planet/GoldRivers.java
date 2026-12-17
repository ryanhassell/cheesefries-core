package org.realisticworldgen.planet;

import java.util.*;

/** RIVER-GOLD 7.2 item 3 (RG-8): the places where a river drops its gold, found by WALKING THE RIVER NETWORK, never by a block
 *  lattice. For every river cell whose gold strength is at least {@link #P_RICH} the traced centreline is read at eight values of
 *  t, and at each a column on the centreline, one toward the inside of the bend and one toward the outside is scored with the
 *  placer rule ({@link PlacerGold#evaluate}). The cost is O(river cells) (at most {@code 24} trap calls per such cell), and a creek
 *  under 16 blocks wide, where proximal gold is, is never missed.
 *
 *  <p>The census tool ({@code GildedReportMain}), the real-chunk tests (RG-10b) and the saved-chunk smoke (RG-11) all find their
 *  sites here. Pure in the model: no clock, no random, no hash map iteration; cells ascend, then t, then the three offsets.
 *
 *  <p>The inside offset is {@code .8} half-widths, not the card's {@code .5}: the point bar's band starts at channel distance
 *  {@code .55} ({@link NetworkPlacerTraps}), so {@code .5} would sample the foot of the ramp and report every bar as lean. */
public final class GoldRivers {
    /** A cell is "rich" for the walk from this gold strength (the pictures' threshold, 7.2). */
    public static final double P_RICH=.30;
    /** The eight stations along a reach, as t. */
    public static final double[] STATIONS={1/16.0,3/16.0,5/16.0,7/16.0,9/16.0,11/16.0,13/16.0,15/16.0};
    /** The three offsets, in half-widths toward the INSIDE of the bend (negative: toward the outside). */
    public static final double[] OFFSETS={0,.8,-.8};
    /** The most trap calls any one walked cell can cost. */
    public static final int SAMPLES_PER_CELL=STATIONS.length*OFFSETS.length;

    /** One scored column: the cell, t and offset it came from, its block column, the cell's gold strength and the rule's reading. */
    public record Site(int cell,double t,double offset,int x,int z,double p,PlacerGold.Reading reading) {
        /** {@code R_coarse * K}, the score the richest bends are ranked by (7.2). */
        public double score() {return reading.rCoarse()*reading.k();}
        public int chunkX() {return Math.floorDiv(x,16);}
        public int chunkZ() {return Math.floorDiv(z,16);}
    }
    public record ChunkPos(int x,int z) {}

    private final PlanetModel model;
    private final List<Site> sites;
    private final int cellsWalked;
    private final long trapSamples;

    /** The walk of the model's gold rivers at {@link #P_RICH}. */
    public static GoldRivers of(PlanetModel model) {return new GoldRivers(model,P_RICH);}
    /** The same walk at another floor (the census chunks use {@link PlacerGold#P_MIN}). */
    public static GoldRivers of(PlanetModel model,double minP) {return new GoldRivers(model,minP);}

    private GoldRivers(PlanetModel m,double minP) {
        model=m;
        var in=new Counting(PlacerGold.Inputs.of(m));
        var grid=m.grid;var rivers=m.rivers;var deposits=Deposits.of(m);
        var out=new ArrayList<Site>();int cells=0;
        for(int c=0;c<grid.count;c++) {
            if(!rivers.contains(c)) continue;
            double p=deposits.placer(Deposits.Ore.GOLD,c);
            if(p<minP||p<PlacerGold.P_MIN) continue;
            cells++;
            int face=grid.face(c);
            for(double t:STATIONS) {
                var mid=rivers.point(c,t);
                var pa=rivers.point(c,Math.max(0,t-.06));var pb=rivers.point(c,Math.min(1,t+.06));
                double[] mb=grid.block(face,mid.x(),mid.z()),a=grid.block(face,pa.x(),pa.z()),b=grid.block(face,pb.x(),pb.z());
                double h1x=mb[0]-a[0],h1z=mb[1]-a[1],h2x=b[0]-mb[0],h2z=b[1]-mb[1];
                double cross=h1x*h2z-h1z*h2x,hx=b[0]-a[0],hz=b[1]-a[1];
                double hl=Math.sqrt(hx*hx+hz*hz);
                if(!(hl>0)) continue;
                double sign=cross<0?-1:1;                           // the inside of a bend is the side the path turns toward
                double nx=-hz/hl*sign,nz=hx/hl*sign;
                double half=Math.max(.5,rivers.channelWidth(c,t,0)*.5);
                for(double off:OFFSETS) {
                    int x=(int)Math.floor(mb[0]+nx*half*off),z=(int)Math.floor(mb[1]+nz*half*off);
                    var s=in.column(x,z);
                    var r=PlacerGold.evaluate(in,x,z,s);
                    if(r!=null) out.add(new Site(c,t,off,x,z,p,r));
                }
            }
        }
        sites=Collections.unmodifiableList(out);cellsWalked=cells;trapSamples=in.traps;
    }

    /** Delegates to the production inputs and counts the trap calls (the cost proof of {@code samplesAreLinearInRiverCells}). */
    private static final class Counting implements PlacerGold.Inputs {
        final PlacerGold.Inputs d;long traps;
        Counting(PlacerGold.Inputs d) {this.d=d;}
        @Override public long seed() {return d.seed();}
        @Override public int seaLevel() {return d.seaLevel();}
        @Override public int cell(int x,int z) {return d.cell(x,z);}
        @Override public double gold(int cell) {return d.gold(cell);}
        @Override public int reach(int cell) {return d.reach(cell);}
        @Override public double diamond(int cell) {return d.diamond(cell);}
        @Override public PlanetModel.Sample column(int x,int z) {return d.column(x,z);}
        @Override public PlacerTraps.Site traps(int x,int z,PlanetModel.Sample s) {traps++;return d.traps(x,z,s);}
        @Override public double confluence(int cell) {return d.confluence(cell);}
    }

    public PlanetModel model() {return model;}
    /** Every wet, governed column the walk scored, in cell, t, offset order. */
    public List<Site> sites() {return sites;}
    /** River cells the walk visited (gold strength at the floor or above). */
    public int cellsWalked() {return cellsWalked;}
    /** Calls the walk made to the trap adapter. */
    public long trapSamples() {return trapSamples;}

    /** The {@code n} highest-scoring sites that satisfy {@code accept}, at least {@code separation} blocks apart, best first. Ties break on
     *  the cell and t, so the answer is the same on any run. */
    public List<Site> richest(int n,double separation,java.util.function.Predicate<Site> accept) {
        var ranked=new ArrayList<Site>();
        for(var s:sites) if(accept.test(s)) ranked.add(s);
        ranked.sort(Comparator.comparingDouble(Site::score).reversed().thenComparingInt(Site::cell).thenComparingDouble(Site::t).thenComparingDouble(Site::offset));
        var out=new ArrayList<Site>();
        for(var s:ranked) {
            boolean apart=true;
            for(var o:out) if((double)(o.x()-s.x())*(o.x()-s.x())+(double)(o.z()-s.z())*(o.z()-s.z())<separation*separation) {apart=false;break;}
            if(apart) {out.add(s);if(out.size()>=n) break;}
        }
        return out;
    }
    public List<Site> richest(int n,double separation) {return richest(n,separation,s->true);}

    /** The wet columns of a chunk that carry placer gold ({@code P >= P_MIN} and the river's own water), 6.9's "wet columns". */
    public static int wetColumns(PlanetModel m,int cx,int cz) {
        var in=PlacerGold.Inputs.of(m);int n=0,last=-1;double p=0;
        for(int z=cz*16;z<cz*16+16;z++) for(int x=cx*16;x<cx*16+16;x++) {
            int cell=in.cell(x,z);
            if(cell!=last) {last=cell;p=in.gold(cell);}
            if(p<PlacerGold.P_MIN) continue;
            if(PlacerGold.wet(in.seaLevel(),in.column(x,z))) n++;
        }
        return n;
    }

    /** A gold-river chunk (6.9): at least 16 wet columns with {@code P >= P_MIN}. */
    public static final int MIN_WET_COLUMNS=16;

    /** The first gold-river chunk, in the walk's own order (cells ascending, then t): what RG-10b's {@code aRealGoldRiverGetsGilded} and
     *  RG-11 build on. Null if the model has none. */
    public ChunkPos firstGoldRiverChunk() {
        var seen=new HashSet<Long>();
        for(var s:sites) {
            long key=(long)s.chunkX()<<32^(s.chunkZ()&0xFFFFFFFFL);
            if(!seen.add(key)) continue;
            if(wetColumns(model,s.chunkX(),s.chunkZ())>=MIN_WET_COLUMNS) return new ChunkPos(s.chunkX(),s.chunkZ());
        }
        return null;
    }

    /** The chunks the walk touched, each once, in the walk's order (a deterministic list: a LinkedHashSet fed in site order). */
    public List<ChunkPos> chunks() {
        var seen=new LinkedHashSet<Long>();var out=new ArrayList<ChunkPos>();
        for(var s:sites) {
            long key=(long)s.chunkX()<<32^(s.chunkZ()&0xFFFFFFFFL);
            if(seen.add(key)) out.add(new ChunkPos(s.chunkX(),s.chunkZ()));
        }
        return out;
    }
}
