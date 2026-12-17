package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

/** PLAN-subsurface L2: WHERE THE SOLUBLE ROCK IS, AT WHAT HEIGHTS, AND WHAT HOLDS WATER UP.
 *
 *  {@link Lithology} paints the rock a player meets. It answers "what is the unit at this block", and answers it from a
 *  stratigraphic column that has been folded, thickened, banded, covered and lensed ({@link Lithology.Profile}). A cave
 *  solver needs the same truth read the other way: not "what is here" but "where does limestone start, how thick is the
 *  package, and what is under it", per coarse cell, for a few hundred thousand cells, without asking a block at a time. This
 *  class is that reading. It is a DERIVED VIEW: nothing in {@link Lithology} or {@link Geology} was edited for it (no new unit,
 *  no flag on a unit), and what it reports is exactly what {@code lithology.unit(x,z,y)} says at each cell's centre, because
 *  it asks the same {@code Profile.at} for every block of a vertical scan.
 *
 *  <h3>What is recorded, per land cell</h3>
 *  <ul>
 *  <li><b>Soluble blocks</b>: how many blocks of the scanned column (from the top block down to {@link #FLOOR}) are soluble rock:
 *      limestone, karst, dolomite, gypsum, anhydrite or halite ({@link #solubility}). The share is that over the length of the scan.</li>
 *  <li><b>Soluble packages</b>: maximal runs of soluble rock of one {@link Species} (carbonate, sulfate or salt), as {@code (low,
 *      high)} block heights. A run of soluble rock shorter than {@link #MIN_PACKAGE} blocks is not a package (a passage needs a roof and
 *      a floor in the same bed), and a single insoluble block between two soluble ones is part of the package (the profile's own
 *      interbeds are never thinner than {@link Lithology#VISIBLE}, so this only closes a one-block rounding). A package of one species
 *      is cut at the contact with another (gypsum over limestone is two packages and a horizon), because their dissolution rates
 *      differ by two orders of magnitude and a mean of the two would be no rock at all. Each package carries its dominant unit and
 *      its thickness-weighted mean {@link #solubility}, the number a speleogenesis solver scales its dissolution rate by.</li>
 *  <li><b>Inception horizons</b>: the contacts of a package with rock that is not soluble. A BASE horizon, soluble above and
 *      insoluble below, is where a real cave level begins: water running down through the limestone is stopped by the bed under
 *      it and spreads along the contact. A TOP horizon, insoluble over soluble, is the cap-rock of a confined body: water that
 *      reaches it from below spreads along its underside. A package whose bottom is the bottom of the scan has no base
 *      horizon (the model does not know what lies under it); one that reaches the ground has no top horizon, and OUTCROPS.</li>
 *  <li><b>Conductivity</b>: the horizontal hydraulic conductivity of the top {@link #ZONE} blocks under the ground, in metres a
 *      day, from the unit at each block (table {@link #K}); the arithmetic mean, because lateral flow through layered rock is
 *      carried by its most conductive beds. Where the rivers have laid sediment ({@link PlanetModel#deposit}), and under the whole
 *      of the alluvial province ({@link #ALLUVIUM_FILL}), the top of that zone is alluvium, at {@link #K_ALLUVIUM}.</li>
 *  <li><b>The shallowest confining bed</b> that has permeable rock over it: where a perched water table can stand
 *      ({@link WaterTable}).</li>
 *  </ul>
 *
 *  <h3>What is NOT here, and why</h3>
 *  {@code SaltCaves} sites its own bodies from the salt-flat chain and still has no stratigraphic record to read: it is not rederived
 *  from the evaporite units here. Offshore cells are skipped: their province is oceanic crust ({@code Geology.at} reads VOLCANIC
 *  under a shallow carbonate bank, see docs/NOTES-subsurface-baseline.md section 6, point 3), so a carbonate bank has no column
 *  here.
 *
 *  Held on the planet ({@link PlanetModel#derive}); a pure function of it; built in parallel over disjoint cells and
 *  flattened in index order, so the result does not depend on the schedule. */
public final class SolubleBeds {
    /** The bottom of the scan: the world's floor is y=-64, and every existing cave sits above y=-48. */
    public static final int FLOOR=-56;
    /** The thinnest soluble package that is kept, in blocks. */
    public static final int MIN_PACKAGE=4;
    /** The depth under the ground over which conductivity is averaged: the zone the water table moves in. */
    public static final int ZONE=80;
    /** The thinnest confining bed that perches water, and the thinnest permeable cover over it, in blocks. */
    public static final int MIN_CONFINING=3,MIN_COVER=3;
    /** Hydraulic conductivity of river sediment, metres a day: clean sand and gravel (Freeze and Cherry, 10 to 1000). */
    public static final double K_ALLUVIUM=20;
    /** The least sediment, in blocks, under a cell of the {@link Geology.Province#ALLUVIUM} province: the province IS a river plain,
     *  floored by the weak sequence it was cut into ({@link Lithology}), and a floodplain's fill is 20 to 60 m thick. The river
     *  deposit field ({@link PlanetModel#deposit}) is zero on most of it (median 0, 95th percentile 2.3 m on MEDIUM 847), because
     *  it records what the erosion model laid down and not what the province is. */
    public static final double ALLUVIUM_FILL=30;
    /** Horizontal hydraulic conductivity per rock unit, metres a day, in {@link Lithology.Unit} order. A block is a metre.
     *
     *  These are the conductivities of the rock MASS at the scale of a coarse cell, which for crystalline rock is far above
     *  the matrix and for limestone is far above what a core sample says, because flow is in fractures and conduits.
     *  Ranges are from Freeze and Cherry (1979) and Domenico and Schwartz (1990); the value is the middle of the range in
     *  log terms, moved toward the lower end for rock a mile of tectonics has healed.
     *
     *  granite, gneiss .02 (fractured crystalline mass, 1e-3 to .1); diorite the same; deepslate .005 (metamorphic basement,
     *  tight); andesite .2 and basalt 2 (jointed flows and clinker, 1e-2 to 100, the young flows the high end); dolerite .05
     *  (a dyke: massive); tuff .3; breccia 3 (vent rubble); limestone 3 (jointed, partly dissolved: .1 to 100); karst 60
     *  (mature conduit karst, 10 to 1000, and the reason a karst plateau is dry); sandstone 1 (.1 to 10), red sandstone .6
     *  (cemented by iron); mudstone .0005 (shale, 1e-5 to 1e-3: the confining bed); greywacke .05; cinnabar .05 (silica-
     *  carbonate, tight for its hardness: see {@link Geology.Province#CINNABAR}); serpentinite .002 (the shear zones are
     *  impermeable: see {@link Geology.Province#ULTRAMAFIC}); peridotite .01. */
    static final double[] K={
            .02,.02,.2,.02,.005,2,.05,.3,3,3,60,1,.6,.0005,.05,.05,.002,.01,
            // pkg/rock. gypsum 5 (massive gypsum is tight, but it karstifies faster than any rock and a bed that has seen water is a
            // sponge: 1e-3 to 1e3, the middle in log terms); anhydrite .02 (unhydrated, a dense seal: 1e-4 to .1); halite .0005 (rock
            // salt flows shut under load: the cap of an oil field, 1e-6 to 1e-2); dolomite 1 (a third of limestone's conduit-and-fracture
            // mass conductivity, because it fractures but dissolves along the fractures a tenth as fast: 1e-2 to 10).
            5,.02,.0005,1};
    /** pkg/rock. THE FAMILIES OF SOLUBLE ROCK, which dissolve at rates two orders apart and so are never averaged together. */
    public enum Species {
        /** Limestone, karst and dolomite: dissolved by carbonic acid, the benchmark. */
        CARBONATE,
        /** Gypsum and anhydrite: calcium sulfate, dissolved by plain water, fast. */
        SULFATE,
        /** Halite: rock salt, the fastest there is. */
        SALT
    }
    private static final Lithology.Unit[] UNITS=Lithology.Unit.values();
    /** pkg/rock. RELATIVE DISSOLUTION RATE, limestone 1, in {@link Lithology.Unit} order; 0 is insoluble. What a cave solver multiplies its
     *  rate by: the same water, the same flow and the same undersaturation dissolve this much more or less rock.
     *
     *  limestone 1 and karst 1 (the same rock; what makes karst different is its conductivity, above, not its chemistry); dolomite .1
     *  (the dissolution rate of dolomite is one to two orders under calcite's at the temperatures of ground water, Morse and Arvidson
     *  2002); gypsum 40 and anhydrite 30 (gypsum dissolves in plain water, at a rate that in turbulent flow is about two orders over
     *  calcite's, the reason a gypsum cave is cut in decades and a limestone cave in tens of thousands of years, Klimchouk 1996;
     *  anhydrite a little slower because it must hydrate first); halite 300 (the equilibrium concentration is 26,000 times calcite's
     *  but transport, not chemistry, limits it, and measured salt-karst rates are about two and a half orders over limestone's).
     *  These are a log-compressed scale, deliberately: the equilibrium ratios (180 and 27,000) would make a solver's time step a
     *  thousand times shorter for no gain in what it draws. */
    static final double[] SOLUBILITY={
            0,0,0,0,0,0,0,0,0,1,1,0,0,0,0,0,0,0,
            40,30,300,.1};
    private static final boolean[] SOLUBLE=new boolean[UNITS.length],CONFINING=new boolean[UNITS.length];
    private static final Species[] SPECIES=new Species[UNITS.length];
    static {
        if(K.length!=UNITS.length) throw new IllegalStateException("K table out of step with Lithology.Unit");
        if(SOLUBILITY.length!=UNITS.length) throw new IllegalStateException("SOLUBILITY table out of step with Lithology.Unit");
        for(var u:UNITS) {
            int o=u.ordinal();SOLUBLE[o]=SOLUBILITY[o]>0;CONFINING[o]=confining(u);
            SPECIES[o]=switch(u) {
                case LIMESTONE,KARST,DOLOMITE->Species.CARBONATE;
                case GYPSUM,ANHYDRITE->Species.SULFATE;
                case HALITE->Species.SALT;
                default->null;
            };
        }
    }
    /** Conductivity of one rock unit, metres a day. */
    public static double conductivity(Lithology.Unit unit) {return K[unit.ordinal()];}
    /** Whether the rock dissolves at all: limestone, karst, dolomite, gypsum, anhydrite and halite. The one test {@link CaveRivers#soluble}
     *  and every consumer of soluble beds now read, in place of "limestone or karst". */
    public static boolean soluble(Lithology.Unit unit) {return SOLUBLE[unit.ordinal()];}
    /** The relative dissolution rate of a unit, limestone 1, 0 where it is insoluble. */
    public static double solubility(Lithology.Unit unit) {return SOLUBILITY[unit.ordinal()];}
    /** The family of soluble rock a unit belongs to, or null where it is insoluble. */
    public static Species species(Lithology.Unit unit) {return SPECIES[unit.ordinal()];}
    /** Rock that holds water up: shale, serpentinite and halite (conductivity under .005 m a day, three orders under the sand and
     *  limestone it usually lies between; rock salt flows shut under load and is the classic seal). The crystalline basement is
     *  tight too but is one mass, not a bed over something. */
    public static boolean confining(Lithology.Unit unit) {return unit==Lithology.Unit.MUDSTONE||unit==Lithology.Unit.SERPENTINITE||unit==Lithology.Unit.HALITE;}

    /** The planet's beds, made on first use and held with it. */
    public static SolubleBeds of(PlanetModel model) {
        return model.deriveOnce(SolubleBeds.class,()->new SolubleBeds(model));
    }

    /** One contact of a soluble package with insoluble rock: its height, the package's thickness, and which side it is on. */
    public record Horizon(int y,int thickness,boolean base) {}

    private final PlanetModel model;
    private final PlanetGrid grid;
    private final boolean[] land;
    private final short[] solubleBlocks,window;
    private final float[] conductivity;
    /** Packages, flattened: cell {@code i} owns {@code first[i]} up to {@code first[i+1]} of {@code low} and {@code high}. */
    private final int[] first;
    private final short[] low,high;
    /** pkg/rock. Per package: the dominant unit (by thickness) and the thickness-weighted mean {@link #solubility}. */
    private final byte[] packageUnit;
    private final float[] packageSolubility;
    private final short[] confineTop;
    private final byte[] confineThick,overUnit;
    public final long buildNanos;

    private SolubleBeds(PlanetModel model) {
        long t0=System.nanoTime();
        this.model=model;grid=model.grid;int n=grid.count;
        land=new boolean[n];
        for(int i=0;i<n;i++) land[i]=land(model,i);
        solubleBlocks=new short[n];window=new short[n];conductivity=new float[n];
        confineTop=new short[n];confineThick=new byte[n];overUnit=new byte[n];
        java.util.Arrays.fill(confineTop,Short.MIN_VALUE);
        short[][] packages=new short[n][];
        byte[][] packageUnits=new byte[n][];float[][] packageRates=new float[n][];
        model.lithology.profile(0,grid.face(0),grid.u(0),grid.v(0));// builds the lithology's regional fields once, before the workers ask
        IntStream.range(0,n).parallel().forEach(i->{if(land[i]) scan(i,packages,packageUnits,packageRates);});
        first=new int[n+1];
        int total=0;
        for(int i=0;i<n;i++) {first[i]=total;if(packages[i]!=null) total+=packages[i].length/2;}
        first[n]=total;
        low=new short[total];high=new short[total];packageUnit=new byte[total];packageSolubility=new float[total];
        for(int i=0;i<n;i++) if(packages[i]!=null) for(int k=0;k<packages[i].length/2;k++) {
            low[first[i]+k]=packages[i][2*k];high[first[i]+k]=packages[i][2*k+1];
            packageUnit[first[i]+k]=packageUnits[i][k];packageSolubility[first[i]+k]=packageRates[i][k];
        }
        buildNanos=System.nanoTime()-t0;
    }

    /** Land, for the subsurface: every cell the drainage routes somewhere. The open sea is its outlet ({@link Drainage}). */
    static boolean land(PlanetModel model,int cell) {return model.drainage.downstream(cell)>=0;}

    /** Top block of a cell's ground, as the generator reads it. */
    static int top(PlanetModel model,int cell) {return (int)Math.floor(model.height(cell)+.5);}

    private void scan(int i,short[][] packages,byte[][] packageUnits,float[][] packageRates) {
        int top=top(model,i),floor=Math.min(FLOOR,top),len=top-floor+1;
        var profile=model.lithology.profile(i,grid.face(i),grid.u(i),grid.v(i));
        window[i]=(short)len;
        boolean[] sol=new boolean[len];
        byte[] unit=new byte[Math.min(len,ZONE+1)],unitAt=new byte[len];
        int solCount=0;
        double alluvium=Math.min(ZONE,Math.max(model.deposit(i),model.geology.province(i)==Geology.Province.ALLUVIUM?ALLUVIUM_FILL:0));
        double sum=0;int zone=Math.min(ZONE,len);
        for(int k=0;k<len;k++) {
            int y=top-k;
            var u=profile.at(y);int o=u.ordinal();
            sol[len-1-k]=SOLUBLE[o];unitAt[len-1-k]=(byte)o;
            if(SOLUBLE[o]) solCount++;
            if(k<zone) sum+=k<alluvium?K_ALLUVIUM:K[o];
            if(k<unit.length) unit[k]=(byte)o;
        }
        solubleBlocks[i]=(short)solCount;
        conductivity[i]=(float)(sum/zone);
        // The shallowest confining bed with permeable rock over it.
        int k=0;
        while(k<unit.length) {
            if(!CONFINING[unit[k]]) {k++;continue;}
            int start=k;while(k<unit.length&&CONFINING[unit[k]]) k++;
            int thick=k-start;
            if(thick>=MIN_CONFINING&&start>=MIN_COVER) {
                int cover=0;for(int j=start-1;j>=0&&!CONFINING[unit[j]];j--) cover++;
                if(cover>=MIN_COVER) {
                    confineTop[i]=(short)(top-start+1);confineThick[i]=(byte)Math.min(thick,127);overUnit[i]=unit[start-1];
                    break;
                }
            }
        }
        if(solCount<MIN_PACKAGE) return;
        // A one-block insoluble gap between soluble blocks is a rounding of the profile, not a bed.
        for(int j=1;j<len-1;j++) if(!sol[j]&&sol[j-1]&&sol[j+1]) {sol[j]=true;unitAt[j]=unitAt[j-1];}
        var found=new ArrayList<Short>();var units=new ArrayList<Byte>();var rates=new ArrayList<Float>();
        int j=0;
        while(j<len) {
            if(!sol[j]) {j++;continue;}
            // A package is a run of ONE species: it ends where the rock changes family as well as where it stops being soluble.
            var species=SPECIES[unitAt[j]];
            int from=j;while(j<len&&sol[j]&&SPECIES[unitAt[j]]==species) j++;
            if(j-from>=MIN_PACKAGE) {
                found.add((short)(floor+from));found.add((short)(floor+j-1));
                int[] count=new int[UNITS.length];double rate=0;
                for(int b=from;b<j;b++) {count[unitAt[b]]++;rate+=SOLUBILITY[unitAt[b]];}
                int dominant=0;for(int u=1;u<count.length;u++) if(count[u]>count[dominant]) dominant=u;
                units.add((byte)dominant);rates.add((float)(rate/(j-from)));
            }
        }
        if(found.isEmpty()) return;
        short[] flat=new short[found.size()];
        for(int q=0;q<flat.length;q++) flat[q]=found.get(q);
        packages[i]=flat;
        byte[] u=new byte[units.size()];float[] r=new float[units.size()];
        for(int q=0;q<u.length;q++) {u[q]=units.get(q);r[q]=rates.get(q);}
        packageUnits[i]=u;packageRates[i]=r;
    }

    public PlanetModel model() {return model;}
    /** Whether the cell is land for the subsurface (not the open sea). */
    public boolean land(int cell) {return land[cell];}
    /** Blocks of soluble rock in the scanned column. */
    public int solubleBlocks(int cell) {return solubleBlocks[cell];}
    /** Length of the scan in blocks, from {@code min(FLOOR,top)} to the top block. */
    public int window(int cell) {return window[cell];}
    /** The share of the scanned column that is soluble, 0 to 1 (0 on the open sea). */
    public double share(int cell) {return window[cell]==0?0:(double)solubleBlocks[cell]/window[cell];}
    /** The share counting only packages thick enough to hold a passage ({@link #MIN_PACKAGE}). */
    public double packageShare(int cell) {
        int blocks=0;for(int k=first[cell];k<first[cell+1];k++) blocks+=high[k]-low[k]+1;
        return window[cell]==0?0:(double)blocks/window[cell];
    }
    public int packages(int cell) {return first[cell+1]-first[cell];}
    /** Lowest block of package {@code k} of the cell (0 is the deepest). */
    public int packageLow(int cell,int k) {return low[first[cell]+k];}
    /** Highest block of package {@code k}. */
    public int packageHigh(int cell,int k) {return high[first[cell]+k];}
    /** The unit that makes up most of package {@code k} (limestone, karst, dolomite, gypsum, anhydrite or halite). */
    public Lithology.Unit packageUnit(int cell,int k) {return UNITS[packageUnit[first[cell]+k]];}
    /** The thickness-weighted mean relative dissolution rate of package {@code k} ({@link #solubility}; limestone 1). */
    public double packageSolubility(int cell,int k) {return packageSolubility[first[cell]+k];}
    /** The family of package {@code k}. */
    public Species packageSpecies(int cell,int k) {return SPECIES[packageUnit[first[cell]+k]];}
    /** Whether the block {@code y} in this cell's column is inside a soluble package. */
    public boolean solubleAt(int cell,int y) {
        for(int k=first[cell];k<first[cell+1];k++) if(y>=low[k]&&y<=high[k]) return true;
        return false;
    }
    /** Whether soluble rock reaches the ground here. */
    public boolean outcrops(int cell) {
        int n=packages(cell);return n>0&&packageHigh(cell,n-1)>=top(model,cell)-1;
    }
    /** The inception horizons of one cell, deepest first. A contact of two packages of different species is one base horizon (see below). */
    public List<Horizon> horizons(int cell) {
        var out=new ArrayList<Horizon>();int top=top(model,cell),floor=Math.min(FLOOR,top);
        for(int k=first[cell];k<first[cell+1];k++) {
            int thick=high[k]-low[k]+1;
            if(low[k]>floor) out.add(new Horizon(low[k],thick,true));
            // Where the next package begins at once (a different species touching this one) the contact is one horizon, the base of the
            // package above: both rocks are soluble there, which is why it is a contact worth a cave level and not a cap.
            boolean touches=k+1<first[cell+1]&&low[k+1]==high[k]+1;
            if(high[k]<top&&!touches) out.add(new Horizon(high[k]+1,thick,false));
        }
        return out;
    }
    /** Horizontal hydraulic conductivity of the top {@link #ZONE} blocks under the ground, metres a day. */
    public double conductivity(int cell) {return conductivity[cell];}
    /** The height of the top of the shallowest confining bed with permeable rock over it, or {@code Integer.MIN_VALUE}. */
    public int confiningTop(int cell) {return confineTop[cell]==Short.MIN_VALUE?Integer.MIN_VALUE:confineTop[cell];}
    public int confiningThickness(int cell) {return confineThick[cell];}
    /** The unit immediately over that bed. */
    public Lithology.Unit overlyingUnit(int cell) {return UNITS[overUnit[cell]];}
    /** Bytes this holds on the heap. */
    public long bytes() {
        int n=grid.count;return n*(1L+2+2+4+2+1+1)+4L*(n+1)+(4L+1+4)*low.length;
    }
}
