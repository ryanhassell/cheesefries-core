package org.realisticworldgen.planet;

import java.util.Arrays;

/** R227. The strip of coast the waves work, and what it is made of.
 *
 *  A beach is not a kind of land formation: it is the ground between the breaking waves and the highest reach of
 *  the swash, kept bare because the sea moves it faster than anything can root in it. The ecoregion field had no
 *  such thing. It zoned every land quart down to the waterline, so the flat band the surface builder covered in
 *  sediment was named for the forest behind it, and that forest had no ground a sapling survives on. Measured on seed
 *  847 (ShoreBiomeCensusTests), 58-81% of the dry land within four blocks of the sea was a tree-bearing biome that
 *  could grow no tree, and 3-7% of it was a beach.
 *
 *  So the shore is decided here, from the things that make one, and the biome source hands it out ahead of the
 *  ecoregion zoning:
 *
 *  1. HEIGHT. From {@link #SHALLOW} metres of water up to the berm, which is the surface builder's own
 *     {@link Fumaroles#SHORE_MARGIN}, so the biome and the band that lays sediment are one number.
 *  2. THE SEA. Open sea within reach — not a lake above sea level, not a river channel — and water the waves can cross:
 *     {@link #openness} asks how much of a ring round the water found is sea, so a coastal pond or a creek mouth,
 *     which no swell reaches however exposed the coarse coast around it is, grows no beach.
 *  3. WIDTH. How far the swash runs inland, which grows with wave energy — an exposed coast piles a broad beach, a
 *     sheltered bay a thin strip. Without this bound the height test alone made a beach of every low plain: on the
 *     big presets the flat ground behind a real beach runs hundreds of blocks within a metre or two of the sea. The
 *     width is ragged along the coast, because a constant offset from the waterline is a machine-made edge (R168).
 *
 *  And a ROCKY SHORE above the berm: a face near the sea too steep for the surface pass to leave any soil on is a
 *  stony shore too ({@link #cliff}), because a forest cannot stand on the face of it.
 *
 *  What the shore is MADE of is what the surf leaves there ({@link #sediment}): wave-sorted sand or carbonate is a
 *  beach, snowy where the air is frozen; a shore the surf could not sort — cobble cut from hard rock, or the parent
 *  basalt of a volcanic coast — is a stony shore (R167). A muddy low-energy shore the wetland did not take stays a
 *  beach, the bare tidal strip it is. A wetland takes its shore first (R193), and a river keeps its mouth and banks.
 *
 *  Pure Java and read at a column, so the census measures the same rule the biome source uses. */
public final class Shores {
    private Shores() {}
    public enum Kind {NONE,BEACH,SNOWY_BEACH,STONY_SHORE}
    /** The highest ground the swash reaches, above sea level: the surface builder's sediment margin. */
    public static final int BERM=Fumaroles.SHORE_MARGIN;
    /** The deepest water the shore keeps as its own. Past this it is sea bed. */
    public static final double SHALLOW=3;
    /** Width of the beach on land, in blocks: the narrowest a sheltered shore keeps, what full exposure adds, and
     *  the cap. Beaches on Earth run from a few metres in a cove to fifty and more on an open ocean coast. */
    public static final double NARROW=5,EXPOSED=27,WIDEST=40;
    /** How far out from dry land the water side of the shore reaches, in blocks. */
    public static final double FORESHORE=8;
    /** Colder than this the beach is a snowy one: the frozen line the model uses for rivers and salt basins. */
    public static final double FROZEN=-.45;
    /** The search lattice, in blocks. Four, so every point it reads is the centre of another quart — the columns
     *  the biome source samples anyway — and the reads come back from the shared column cache. */
    private static final int STEP=4;
    /** Lattice offsets within {@link #WIDEST}, nearest first. */
    private static final int[][] OFFSETS;
    private static final double[] DISTANCE;
    static {
        int reach=(int)Math.ceil(WIDEST/STEP);
        var list=new java.util.ArrayList<int[]>();
        for(int j=-reach;j<=reach;j++) for(int i=-reach;i<=reach;i++)
            if((i!=0||j!=0)&&Math.hypot(i,j)*STEP<=WIDEST) list.add(new int[]{i*STEP,j*STEP});
        list.sort((a,b)->Double.compare(Math.hypot(a[0],a[1]),Math.hypot(b[0],b[1])));
        OFFSETS=list.toArray(int[][]::new);
        DISTANCE=Arrays.stream(OFFSETS).mapToDouble(o->Math.hypot(o[0],o[1])).toArray();
    }

    /** What shore, if any, the column at (blockX, blockZ) is. */
    public static Kind at(PlanetModel planet,int blockX,int blockZ) {
        return at(planet,blockX,blockZ,planet.column(blockX,blockZ));
    }
    public static Kind at(PlanetModel planet,int blockX,int blockZ,PlanetModel.Sample s) {
        int sea=planet.config.seaLevel();
        // A marsh or a mangrove takes the shore from a beach, and a river keeps its mouth and its banks.
        if(s.wetland()>=Wetlands.BIOME_BAR||s.channelDistance()<1.5) return Kind.NONE;
        boolean dry=!Double.isFinite(s.water());
        if(dry&&s.height()>sea+BERM) return cliff(planet,blockX,blockZ,s,sea);
        if(dry?s.height()<=sea:s.height()>sea||s.water()>sea+.01||s.height()<=sea-SHALLOW) return Kind.NONE;
        var at=planet.grid.facePoint(blockX,blockZ);
        double exposure=planet.grid.interpolate(planet.coasts.exposureField(),at.face(),at.u(),at.v());
        double reach=dry?width(planet,at,exposure):FORESHORE;
        for(int k=0;k<OFFSETS.length&&DISTANCE[k]<=reach;k++) {
            int wx=blockX+OFFSETS[k][0],wz=blockZ+OFFSETS[k][1];
            var near=planet.column(wx,wz);
            if(dry?!sea(near,sea):near.height()<=sea) continue;
            // The water the waves come across. Read around the sea column found, or around this one if it is
            // the water: a pond or a creek mouth has no fetch however exposed the coarse coast around it is.
            int ox=dry?wx:blockX,oz=dry?wz:blockZ;
            double open=openness(planet,ox,oz,sea,dry?FULL_FETCH:MIN_FETCH);
            if(open<OPEN) return Kind.NONE;
            if(dry&&DISTANCE[k]>reach*Noise.smooth(Noise.clamp((open-OPEN)/OPEN_SPAN,0,1))) return Kind.NONE;
            return kind(planet,blockX,blockZ,s);
        }
        return Kind.NONE;
    }
    /** How far from the sea a bare face may stand and still be the shore, in blocks, before {@link #ragged} moves it
     *  (16 to 33), and how high above the sea. */
    public static final double CLIFF_REACH=24;
    public static final int CLIFF_TOP=80;
    /** A rocky shore: a face rising from the sea with no soil on it (R083, R102). Named a stony shore — vanilla's own
     *  name for rock meeting the sea — and not for the forest on the ground above, which cannot stand on the face.
     *  "No soil" is the surface pass's own answer ({@link Soil#blocks}), not a second slope line, so the biome and the
     *  rock it names share one edge: where R187 leaves a block of soil the zoning keeps the ground, and where it leaves
     *  none within reach of the sea a forest is not named over bare rock at the waterline. Sheltered water with no
     *  fetch keeps whatever the zoning gives. */
    private static Kind cliff(PlanetModel planet,int blockX,int blockZ,PlanetModel.Sample s,int sea) {
        if(s.height()>sea+CLIFF_TOP||!nearSea(planet,blockX,blockZ,sea)) return Kind.NONE;
        if(Soil.blocks(planet.surfaceSlope(blockX,blockZ),s.temperature(),s.moisture(),s.uplift(),planet.seed,blockX,blockZ)>0) return Kind.NONE;
        // Ragged along the coast like the beach, or a steep coast of uniformly bare rock gets a stony shore of one
        // width parallel to the waterline (R168).
        double reach=CLIFF_REACH*(1+ragged(planet,planet.grid.facePoint(blockX,blockZ)));
        for(int k=0;k<OFFSETS.length&&DISTANCE[k]<=reach;k++) {
            int wx=blockX+OFFSETS[k][0],wz=blockZ+OFFSETS[k][1];
            if(!sea(planet.column(wx,wz),sea)) continue;
            return openness(planet,wx,wz,sea,MIN_FETCH)>=OPEN?Kind.STONY_SHORE:Kind.NONE;
        }
        return Kind.NONE;
    }
    /** How far above the sea the lowest of the nine coarse cells around a column may stand and still have sea within
     *  reach at block scale: the sampler carves inlets and rias below a coarse surface, but not by more than this. */
    private static final double COARSE_SEA=20;
    /** A cheap first question for the cliff search, from the coarse field alone: is there low enough ground anywhere
     *  in the cells around this column for the sea to be near it? Steep hills far inland stop here instead of
     *  searching a lattice of columns for a sea that is kilometres away. */
    private static boolean nearSea(PlanetModel planet,int blockX,int blockZ,int sea) {
        int cell=planet.grid.cellAt(blockX,blockZ);
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++)
            if(planet.height(planet.grid.neighbor(cell,dx,dz))<=sea+COARSE_SEA) return true;
        return false;
    }
    /** Share of the ring {@link #FETCH} blocks round a column that is open sea. On a straight open coast half of it
     *  is; in a pond, a lagoon a few dozen blocks across or a creek, almost none is. */
    public static double openness(PlanetModel planet,int blockX,int blockZ,int sea) {
        return openness(planet,blockX,blockZ,sea,RING.length);
    }
    // Wet shores and cliffs need only OPEN. Dry reach stops increasing at OPEN + OPEN_SPAN.
    // Keep the public fraction exact for other consumers.
    private static double openness(PlanetModel planet,int blockX,int blockZ,int sea,int enough) {
        int wet=0;
        for(int[] o:RING) {
            if(!sea(planet.column(blockX+o[0],blockZ+o[1]),sea)) continue;
            if(++wet>=enough) break;
        }
        return (double)wet/RING.length;
    }
    /** Radius of the fetch ring, the openness below which there is no beach, and the span over which the beach
     *  widens to its full width above that. */
    public static final int FETCH=40;
    public static final double OPEN=.12,OPEN_SPAN=.25;
    /** Sixteen points on the fetch ring, snapped to the quart-centre lattice. */
    private static final int[][] RING=new int[16][];
    private static final int MIN_FETCH=(int)Math.ceil(OPEN*RING.length);
    private static final int FULL_FETCH=(int)Math.ceil((OPEN+OPEN_SPAN)*RING.length);
    static {
        for(int k=0;k<16;k++) RING[k]=new int[]{STEP*(int)Math.round(FETCH*Math.cos(k*Math.PI/8)/STEP),
                STEP*(int)Math.round(FETCH*Math.sin(k*Math.PI/8)/STEP)};
    }
    /** The sediment the surf leaves on a shore column (R167, R227).
     *
     *  A material class is read from a coarse cell through {@link MaterialBoundary}, and at the waterline that cell is
     *  often not a shore cell at all: on LARGE a cell is 341 m across, and the land cell beside the sea can stand five
     *  metres or more above it, outside the surf band, where SedimentTransport gives it the hillslope's own grain —
     *  basalt on a volcanic province, cobble on hard rock. The shore column under it is inside the band, and what the
     *  surf leaves there is what the surf left on the cells beside it that ARE in the band: sand, unless those too were
     *  steep hard rock it could only scour. So a stony class borrowed from outside the band is re-read from the in-band
     *  cells around it, by the same vote {@link Coasts} takes for a shore cell. Every other class stands, and so does
     *  a stony class on a cell that is itself in the band, which is the scoured shore it names. */
    public static Sediment sediment(PlanetModel planet,int blockX,int blockZ,PlanetModel.Sample s) {
        var own=s.sediment();
        int sea=planet.config.seaLevel();
        if(own!=Sediment.VOLCANIC&&own!=Sediment.GRAVEL||s.height()<=sea-SHALLOW||s.height()>sea+BERM) return own;
        int cell=planet.materialCell(blockX,blockZ);
        if(surfBand(planet.height(cell),sea)) return own;
        int sorted=0,fine=0,rock=0;
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
            int near=planet.grid.neighbor(cell,dx,dz);
            if(!surfBand(planet.height(near),sea)) continue;
            switch(CLASSES[planet.sediment(near)]) {
                case SAND,CARBONATE -> sorted++;
                case ORGANIC,SILT,CLAY -> fine++;
                default -> rock++;
            }
        }
        if(sorted+fine+rock==0||rock>sorted&&rock>=fine) return own;
        return sorted>=fine?Sediment.SAND:Sediment.ORGANIC;
    }
    private static final Sediment[] CLASSES=Sediment.values();
    /** SedimentTransport's surf band on a coarse cell: five metres above the sea to six below it. */
    private static boolean surfBand(double height,int sea) {return sea-height>-5&&sea-height<6;}
    /** How far inland the swash runs here, in blocks. */
    public static double width(PlanetModel planet,CubeProjection.FacePoint at,double exposure) {
        return Noise.clamp((NARROW+EXPOSED*Noise.clamp(exposure,0,1))*(1+ragged(planet,at)),3,WIDEST);
    }
    /** How much the shore's reach departs from its mean here, as a share of it: two noises, 170 and 47 blocks across,
     *  so the inland edge of a shore wanders along the coast rather than keeping one offset from the waterline. */
    static double ragged(PlanetModel planet,CubeProjection.FacePoint at) {
        double side=planet.config.side()/2.0;
        return .26*PlanetModel.fieldNoise(planet.config,planet.seed^0x5B3AC4E1L,at.face(),at.u(),at.v(),side/170)
                +.12*PlanetModel.fieldNoise(planet.config,planet.seed^0x1D94F27BL,at.face(),at.u(),at.v(),side/47);
    }
    /** Open sea: at or under sea level, holding the sea's own water, and not a river channel reaching it. */
    public static boolean sea(PlanetModel.Sample s,int sea) {
        return s.height()<=sea&&Double.isFinite(s.water())&&s.water()<=sea+.01&&s.channelDistance()>=1;
    }
    /** The shore the surf's sediment makes at a column. */
    public static Kind kind(PlanetModel planet,int blockX,int blockZ,PlanetModel.Sample s) {
        return switch(sediment(planet,blockX,blockZ,s)) {
            case GRAVEL,VOLCANIC -> Kind.STONY_SHORE;
            default -> s.temperature()<=FROZEN?Kind.SNOWY_BEACH:Kind.BEACH;
        };
    }
}
