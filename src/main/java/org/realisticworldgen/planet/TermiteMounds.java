package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

/** R274. Termite mound savanna: the cathedral mounds of the Top End and the miombo, hard clay spires standing over
 *  dry tropical grassland.
 *
 *  THE CAUSE. Mounds gather in COLONIES ({@link TermiteColonies}): a colony has a centre, an old mound, and an
 *  irregular ellipse of edge, and wide empty country lies between them. Inside a colony a mound is still a POPULATION
 *  and not a place: every clause below is a continuous field the model already computes, and the mounds thin away
 *  wherever the product of them does. Colonies sit where the same terms say the ground is favoured, so the density
 *  still follows the ground. Each clause of R274 is one term, multiplied so that no single one can carry the ground
 *  alone:
 *  <ul>
 *  <li>HOT. {@link Ecoregions#thermal} past the warm band's own edge ({@link Ecoregions#bandEdge}, index 1), full a
 *      little inside the hot band. A mound-building termite is a tropical animal and the band edges are the model's
 *      own quantile-matched cuts, so this is "the warm and hot bands" stated in the units the bands are drawn in
 *      rather than in a number of my own.</li>
 *  <li>DRY GRASSLAND, NOT CLOSED CANOPY. {@link Ecoregions#habitability} inside the savanna window: past the scrub
 *      edge (position 1) and gone by the forest edge (position 3). This is the single clause that does the most work,
 *      because it is BOTH of R274's ends at once -- "dry tropical grassland" at the bottom and "gone under closed
 *      canopy" at the top -- and it is one coordinate, so the two ends can never disagree about the same column.</li>
 *  <li>WELL-DRAINED CLAY. Three things a mound is actually built out of, and they are not the same thing:
 *      FINE PARENT MATERIAL ({@link #clay}, the mudstone and greywacke share of the cell's own stratigraphic column,
 *      less its sandstone), DEPTH to mine it from ({@link PlanetModel#soilDepth}), and DRAINAGE -- the ground carries
 *      enough fall to shed water ({@link #FALL_LOW}) and is not a channel's flat. A termite mound is a clay chimney
 *      built from subsoil carried up grain by grain, and a colony that cannot reach clay does not build one.</li>
 *  <li>NOT A WET HOLLOW. The wetland field, standing water, and the near margin of a channel each take the ground
 *      away outright. R274 says "gone in the wet hollows", and a mound is drowned by one season under water; this is
 *      the only clause written as a refusal rather than as a taper, because it is a refusal in the world.</li>
 *  </ul>
 *
 *  THE FORM, and R168. A colony field is REGULAR -- that is the thing a player recognises it by, and it is the one
 *  property R168 otherwise forbids -- so how the regularity is produced is this class's whole answer to that rule, and
 *  it is produced the way the real one is: BY COMPETITION, not by a spacing.
 *
 *  Candidates are drawn on a lattice at {@link #SPACING} and then four things take the lattice away before anything
 *  reads them: every node is JITTERED by {@link #JITTER} of its own spacing; the whole set is WARPED by two noise
 *  fields at different wavelengths, so its rows bend continuously and no run of mounds is straight; nodes are DROPPED
 *  at a rate that follows the ground, so a candidate is not where the lattice would put one; and what survives is
 *  decided by a TERRITORY. Each candidate holds a territory sized by how big a colony it is and by how much the ground
 *  round it will feed ({@link #territory}), and a candidate is suppressed by any stronger neighbour whose territory
 *  and its own overlap. That is a Matern hard-core process with a VARYING core, and the variation is what matters: a
 *  fixed exclusion radius over a jittered lattice is a lattice with rounded corners, and a radius that follows the
 *  colony and the forage is a real spacing distribution. Measured on the drawn mounds rather than on the candidates,
 *  the nearest-neighbour distances are REGULAR against a Poisson field and nowhere near a lattice, and the bearings
 *  from each mound to its neighbour point every way round the compass; the report and {@code TermiteMoundTests} print
 *  the Clark-Evans ratio, the spacing spread and both the two-fold and four-fold bearing resultants, and a square
 *  lattice would fail all four.
 *
 *  THE TWO KINDS OF MOUND are one continuum and not two cases. {@code wedge} runs from 0 to 1: at 0 a CATHEDRAL, a
 *  round fluted spire with buttresses; at 1 a MAGNETIC mound, flat-sided, long on one axis and thin on the other,
 *  standing edge-on to the midday sun so that the broad faces take the low morning and evening light and the thin
 *  edge takes the noon sun. The alignment is REAL and is the one preferred direction in this class: the long axis
 *  runs along the meridian, found from the gradient of the model's own latitude field ({@link #meridian}), so it is
 *  the planet's geometry and not an axis of the block grid. And it is CAUSED: the flat-sided form is what a colony
 *  builds where it cannot go underground to escape the heat, which is the seasonally waterlogged flat at the wet end
 *  of the country -- so {@code wedge} follows the drainage term, and the fields on the well-drained clay that carry
 *  the most mounds are the round ones. A field is never all of one kind.
 *
 *  Not terrain in the sampler's sense: the mounds are laid after the surface pass by {@code TermiteMoundBlocks}, the
 *  way a pingo is, so a mound stands on the finished ground rather than on a coarse estimate of it. Everything here is
 *  derived from stored cell fields and the column cache alone, so a restored planet rebuilds the same field. */
public final class TermiteMounds {
    // ---------------------------------------------------------------- the cause

    /** How far past the warm band's edge the country is fully hot enough, on {@link Ecoregions#thermal}. The low end
     *  is the band edge itself, so "warm and hot" is the model's own cut and not a number of mine. */
    public static final double WARM_LOW=Ecoregions.bandEdge(1),WARM_FULL=.26;
    /** Where the savanna window opens and closes on {@link Ecoregions#habitability}: the scrub/savanna edge and the
     *  savanna/forest edge, both the model's own position cuts, with a taper either side so neither end is a contour
     *  drawn across the ground. {@link #CANOPY_GONE} is R274's "gone under closed canopy" and is the hard one -- it is
     *  reached a little BEFORE the forest edge, because a closed canopy starts shading the ground out before the
     *  formation itself changes. */
    public static final double DRY_LOW=Ecoregions.positionEdge(0),DRY_FULL=.23,
            CANOPY_FROM=.315,CANOPY_GONE=Ecoregions.positionEdge(2);
    /** Least clay-weighted share of the cell's stratigraphic column for the ground to carry a builder's clay, and the
     *  share at which it carries all it can.
     *
     *  Both were raised after the first probe. At .10 and .42 the clause saturated on 83% of SMALL's land, with a
     *  median yield of .82: every basalt, tuff and limestone province read as full clay country, which made the clause
     *  a formality rather than the discriminator R274 asks for ("thickest on well-drained clay, thinning on sand").
     *  Set against the MEASURED share. Over SMALL's own termite country at seed 847 the weighted share runs p10 .220,
     *  p50 .400, p90 .510 and never passes .538, because a stratigraphic column is a MIXTURE and a pure mudstone
     *  sequence does not exist -- so a ceiling of .72 was one no ground on the planet could reach and the clause
     *  saturated nowhere. At .24 and .50 the bottom tenth of the country carries nothing, the median carries about two
     *  thirds and the top tenth carries all it can, which is the spectrum R274 asks for. */
    public static final double CLAY_LOW=.24,CLAY_FULL=.50;
    /** How far a sandy column cuts the clay term back: R274's "thinning on sand". Sand is not merely the absence of
     *  clay -- a termite cannot cement it -- so it is subtracted rather than left out. */
    public static final double SAND_WEIGHT=.85;
    /** Blocks of soil under which there is nothing worth mining, the depth at which there is plenty, and the share of
     *  the clause that thin ground keeps anyway.
     *
     *  The FLOOR is the important one and is {@link Soil}'s own idea borrowed: that class scales its chemical term
     *  into the range above a regolith floor rather than down to nothing, because frost, salt and wind break rock
     *  whatever the climate does. The same applies here for a better reason -- a termite does not mine the SOIL, it
     *  mines the subsoil under it and goes metres down to do it, so a thin A horizon thins a field and does not end
     *  one. Without the floor, and at .9 to 2.6 blocks, the clause vetoed nine columns in ten of SMALL's own termite
     *  country at seed 847 (soil depth there is p50 .51 and p90 2.20 blocks, because hot dry ground weathers slowly),
     *  and the measured column strength was nought at both the median and the ninetieth percentile. */
    public static final double SOIL_LOW=.15,SOIL_FULL=1.40,SOIL_FLOOR=.35;
    /** The fall the ground needs to shed a wet season, rise over run, and the fall past which it is a hillside that
     *  carries its own soil away instead. Well drained is a BAND, not a direction, which is why both ends are here. */
    public static final double FALL_LOW=.004,FALL_FULL=.028,FALL_STEEP=.20,FALL_GONE=.38;
    /** The share of the shedding clause that DEAD FLAT ground keeps. It is not nought, and that is the whole of R274's
     *  second kind of mound: a plain that stands under water half the year carries a thinner field, of flat-sided
     *  mounds built by colonies that cannot go underground, and not no field at all. The steep end has no such floor,
     *  because a hillside really does carry none. */
    public static final double SHED_FLOOR=.30;
    /** The fall at which ground stops being a flat plain and the fall past which it is rolling country: what decides
     *  whether a colony is on the seasonally waterlogged black soil that makes it build a flat-sided mound. */
    public static final double FLAT_FROM=.025,FLAT_GONE=.130;
    /** The wetland strength at which the ground is a hollow that ponds, and how near a channel counts as its flat. */
    public static final double WET_GONE=.30;
    public static final double CHANNEL_NEAR=1.8;
    /** How high over the sea the country runs. The floor keeps mounds off a tidal flat; there is no ceiling worth
     *  writing, because the thermal band already refuses high ground. */
    public static final double ABOVE_SEA=3;

    // ---------------------------------------------------------------- the population

    /** Spacing of the candidate lattice, in blocks, and how far off it a candidate is thrown. At .44 no candidate is
     *  within a fifth of a spacing of where the lattice would put one. */
    public static final double SPACING=5.5,JITTER=.44;
    /** How far the candidate set is warped, as a share of the spacing, and over what wavelengths in blocks. The long
     *  one bends whole runs of mounds; the short one keeps two neighbours from sharing a bend. */
    static final double WARP_LONG=.95,WARP_SHORT=.40,WARP_LONG_WAVE=97,WARP_SHORT_WAVE=29;
    /** The territory a colony holds, in blocks, on the richest ground it can find and on the poorest that still
     *  carries a field, and how sharply it grows as the ground gives out. This is the WHOLE of the spacing and the
     *  whole of the density: forage is what neighbours compete for, so where the ground feeds more the mounds stand
     *  closer, and where it feeds little they stand far apart or not at all.
     *
     *  The first build set the density with a thinning proportional to the ground's strength instead, and left the
     *  territory to tidy up afterwards. Measured on SMALL at seed 847 that gave a Clark-Evans ratio of 0.90 to 1.12
     *  over five patches -- a POISSON field, which is exactly what R274 says a colony field is not -- because the
     *  thinning had already spread the candidates to a mean of 29 m and a territory of 12 to 18 m then excluded
     *  nothing. The parent set has to stay DENSE and the hard core has to be the only thing that sets the spacing;
     *  that is both what fixes the number and what the requirement actually describes. */
    public static final double TERRITORY_RICH=15.0,TERRITORY_POOR=38.0,TERRITORY_POWER=1.7;
    /** The column strength at which the ground feeds a colony as well as ground ever does, so that a territory is at
     *  its smallest. {@link #strength} is a PRODUCT of four or five terms each of which is a fraction, so its absolute
     *  value is small everywhere -- the first calibration measured it topping out near .5; on today's latitude-on SMALL the
     *  median over mounds is .35 to .97 by patch and the p90 reaches 1 (FX-23), so .30 is a floor and not the top -- and
     *  reading it as though 1 were reachable would have left every territory near its poorest and every field three
     *  times too thin. This is the same calibration the dune aridity needed: print the distribution, then set the
     *  bar on it. */
    public static final double FORAGE_FULL=.30;
    /** How much of its territory a colony's own size is worth: a big mound is a big colony and forages further. */
    public static final double TERRITORY_PER_HEIGHT=1.6;
    /** Ground under which no colony settles at all, on {@link #strength}. Without a floor the territory grows without
     *  bound instead of the field ending, and a single mound turns up every few hundred metres across country that
     *  carries none. */
    public static final double FIELD_LOW=.020;
    /** How much of the candidate set is left standing before the competition: a field is not saturated, because a
     *  colony dies and the ground it held is not taken again at once. Applied BEFORE the competition, so what is
     *  measured is a hard-core process on a thinned parent and not a thinned hard-core process -- the second would
     *  put the Poisson back. */
    public static final double KEEP=.88;

    /** How a mound's height is drawn. Colony mortality is heaviest early and the survivors go on growing for decades,
     *  so the distribution is two-part and not one power law: {@link #MOST_YOUNG} of them are between
     *  {@link #HEIGHT_MIN} and {@link #SHOULDER} -- R274's "knee to shoulder" -- and the rest run on up to
     *  {@link #HEIGHT_MAX}, weighted by {@link #TALL_POWER} so the true cathedral is rare and by the ground, because
     *  a colony only grows that big where there is enough to eat.
     *
     *  A single power law was tried first and cannot do this: an exponent that puts the median at the knee puts almost
     *  every mound there, and one that gives a real p90 put 30 to 44 per cent of them over a player's head, which is
     *  not "a few". {@link #SHOULDER} then sits just UNDER {@link #PLAYER} rather than just over it, so that the whole
     *  of the young band is knee-to-shoulder by R274's own words and everything taller than a player comes out of the
     *  tail: at 2.05 the young band alone put a fifth of the field over a player's head. */
    public static final double HEIGHT_MIN=1.0,SHOULDER=1.75,HEIGHT_MAX=6.6,MOST_YOUNG=.86,TALL_POWER=1.8;
    /** A mound's base radius, as a share of its height. A cathedral mound is a CHIMNEY: a six-metre one stands on a
     *  foot about three metres across, not on one twice its own height.
     *
     *  At .42 to .95 the tallest mounds rendered as wide flat-topped slabs a dozen blocks across -- R274 asks for
     *  spires and the render showed masonry. The radius is also capped in METRES, because a share of the height alone
     *  lets the rare tall mound grow a foot in proportion to a body that is already the biggest on the planet. */
    public static final double SLENDER_MIN=.22,SLENDER_MAX=.40;
    /** Least and greatest base radius in blocks: the smallest mound is a block of ground rather than a pinnacle, and
     *  the largest stands on a foot a player can walk round in three paces.
     *
     *  Both were cut twice against renders and the renders are the whole reason. At .42-.95 of the height the tallest
     *  mounds drew as flat-topped slabs a dozen blocks across -- masonry, not spires. At .30-.56 with a 3.3 cap they
     *  drew as five-block cubes: better, and still a box, because at block scale a paraboloid five tall and five wide
     *  rounds to one. A mound has to be about half as wide as it is tall before the blocks themselves read as a
     *  TOWER, which is what a cathedral mound is and what R274 asks for in the word "spires". */
    public static final double RADIUS_MIN=.85,RADIUS_MAX=2.4;
    /** How the flank is drawn: under 1 the mound is steep-sided and blunt-topped, over 1 it is a spire. Both ends are
     *  bounded away from the exponents that give an unbounded gradient at the foot. */
    public static final double PROFILE_LOW=.90,PROFILE_HIGH=1.75;
    /** How deeply the flutes and buttresses of a cathedral mound cut its outline, and how many of them there are.
     *  This is what keeps the plan off a clean superellipse: without it a field of mounds is a field of drawn shapes. */
    public static final double FLUTE=.20;
    public static final int FLUTES_LOW=4,FLUTES_HIGH=9;
    /** How far the crest of an old mound leans off the vertical, as a share of its own height. */
    public static final double LEAN=.30;
    /** How far past its own foot a mound's richer ground reaches, as a share of the radius, and the least such apron
     *  in blocks: R274's "the soil round it is richer than the plain it stands on". */
    public static final double APRON=1.45,APRON_MIN=1.6;
    /** How flat-sided a mound has to be before it counts as one of the aligned ones, for a census and a test. */
    public static final double WEDGE_BAR=.55;
    /** How much longer along the meridian and how much thinner across it a full wedge is. */
    static final double WEDGE_LONG=.85,WEDGE_THIN=.52;
    /** The plan's superellipse exponent at each end of the wedge continuum: round, and flat-sided with soft corners. */
    static final double PLAN_ROUND=2.0,PLAN_FLAT=5.2;

    /** Blocks a placement tile is across. Mounds are drawn per tile and cached, because the competition sweep reads a
     *  neighbourhood and a chunk would otherwise redraw its neighbours' candidates four times over. */
    static final int TILE=96;
    /** How far outside a tile the sweep reaches, in blocks: the largest territory two neighbours can hold between
     *  them, so a mound inside the tile is suppressed by every candidate that could suppress it. */
    private static final int SPACING_SLACK=8;
    static final int HALO=(int)Math.ceil(TERRITORY_POOR+TERRITORY_PER_HEIGHT*HEIGHT_MAX)+SPACING_SLACK;
    /** The bin the competition sweep buckets candidates into, in blocks: the largest exclusion any pair can have, so
     *  a candidate only ever reads the nine bins round its own. Without it the sweep is quadratic in the candidates of
     *  a tile and its halo, which at this lattice spacing is a million distance checks a tile. */
    static final int BIN=HALO;
    /** How many tiles are kept. A player stands in one; the ring round it is eight more; the rest is a margin for a
     *  chunk thread that has moved on. */
    private static final int TILES_HELD=4096;
    /** TM-3. A tile's side in blocks, and the tiles drawn (not read back from the cache) since the process began: a
     *  finder's test reads the counter to hold a look to at most one cold tile. Counts only. */
    public static final int TILE_SIZE=TILE;
    public static final LongAdder TILE_DRAWS=new LongAdder();
    private static final long SALT=0x7E271_7E5L;

    /** One mound. {@code x,z} its centre in blocks; {@code height} how far it stands over the ground; {@code radius}
     *  its base; {@code wedge} how flat-sided it is, 0 a round cathedral and 1 a magnetic mound; {@code bearing} the
     *  direction its long axis lies in, which is the meridian for a wedge and nothing in particular for a cathedral;
     *  {@code slender}, {@code profile}, {@code flute}, {@code flutes}, {@code lean} and {@code leanBearing} its own
     *  shape; {@code vigour} how strong a colony it was, which is what decided it survived; {@code strength} how good
     *  the ground under it is; {@code colony} the id of the colony it stands in (0 for a lone mound) and {@code old}
     *  whether it is that colony's old mound. */
    public record Mound(double x,double z,int base,double height,double radius,double wedge,double bearing,double profile,
                        double flute,int flutes,double lean,double leanBearing,double vigour,double strength,long seed,
                        long colony,boolean old) {
        /** How far out the body reaches at its widest, in blocks: what a bounding box and a carver shield need. */
        public double reach() {return radius*(1+WEDGE_LONG)*(1+FLUTE)+Math.abs(lean)*height+1;}
        public double apron() {return Math.max(reach()+APRON_MIN,reach()*APRON);}
        public int minX() {return (int)Math.floor(x-apron());}
        public int maxX() {return (int)Math.ceil(x+apron());}
        public int minZ() {return (int)Math.floor(z-apron());}
        public int maxZ() {return (int)Math.ceil(z+apron());}
        /** Whole blocks of mound over the ground at its crest. */
        /** The Y of the crest: the datum plus the body. */
        public int top() {return base+(int)Math.ceil(height);}
        /** Flat-sided and lying along the meridian, rather than a round spire. */
        public boolean aligned() {return wedge>=WEDGE_BAR;}
        /** TM-5. Whether this mound keeps a termite nest in its flank: its colony's old mound always, and any mound at
         *  least {@link #NEST_LEAST} tall. A pure function of the mound ("a mound over your head has termites"). */
        public boolean nest() {return old||height>=NEST_LEAST;}
        /** TM-5. The block column the nest stands in, {x,z}, or null for a mound with no nest: from the axis along a bearing
         *  hashed from the mound's seed, the last block column whose {@link #rise} is at least {@link #NEST_RISE}, the least
         *  that builds a block on level ground. A pure function of the mound and nothing else, so every chunk that reaches
         *  the mound agrees. The nest's height is {@code base()+1} (see the block builder), never read off the local ground. */
        public int[] nestColumn() {
            if(!nest()) return null;
            int[] first=nestColumn(0);
            if(first==null) return null;
            // TM-Z2. The bearing hashed from the seed is the first choice. If the cell the nest would take there is comb, a hole or a
            // scar (the builder refuses all three, with no retry), the next of NEST_BEARINGS evenly turned bearings is read instead: a
            // pure function of the mound still, so every chunk agrees. A mound whose every bearing is refused keeps the first column
            // and gets no nest, as before. Measured on the real model: 11 of 19 old mounds had comb in the one hashed cell.
            for(int k=0;k<NEST_BEARINGS;k++) {
                int[] col=k==0?first:nestColumn(k);
                if(col!=null&&takes(this,col)) return col;
            }
            return first;
        }
        /** TM-Z2. The nest column on the {@code k}th of {@link #NEST_BEARINGS} bearings, k = 0 being the one hashed from the seed. */
        public int[] nestColumn(int k) {
            if(!nest()) return null;
            double th=2*Math.PI*Noise.unit(seed^0x31L)+k*2*Math.PI/NEST_BEARINGS,ux=Math.cos(th),uz=Math.sin(th);
            int lx=(int)Math.floor(x),lz=(int)Math.floor(z);
            if(rise(this,lx+.5,lz+.5)<NEST_RISE) return null;
            for(double t=0;t<=reach()+2;t+=.25) {
                int cx=(int)Math.floor(x+ux*t),cz=(int)Math.floor(z+uz*t);
                if(cx==lx&&cz==lz) continue;
                if(rise(this,cx+.5,cz+.5)<NEST_RISE) break;
                lx=cx;lz=cz;
            }
            return new int[]{lx,lz};
        }
    }
    /** TM-Z2. How many bearings a nest column may be read on, turned evenly from the hashed one. */
    public static final int NEST_BEARINGS=8;
    /** TM-Z2. Whether the builder would lay a nest in this column: the cell at the datum plus one is plain wall, not comb, hole or scar. */
    public static boolean takes(Mound m,int[] col) {
        var code=code(m,col[0]+.5,m.base()+1,col[1]+.5);
        return code!=Block.COMB&&code!=Block.HOLE&&code!=Block.SCAR;
    }
    /** TM-5. The rise at which a column builds a block on level ground ({@code round(r)} in the block builder). */
    public static final double NEST_RISE=.5;

    private final PlanetModel model;
    /** Per coarse cell, the country's own strength before anything block-scale is read: the per-chunk gate, so a
     *  chunk outside the savanna costs one array read and never touches the column cache. */
    /** Per coarse cell, and read INTERPOLATED at every block: the country's own strength, and the clay its rock column
     *  yields. Both are cell properties -- a stratigraphic column belongs to a cell -- and reading either at the
     *  rounded cell steps the answer at every cell boundary, which on a render of the strength field drew the coarse
     *  grid as a chequerboard of hard-edged squares sixty-four metres across. That is R168's repeated form on a
     *  lattice and it is trap number three of this project's own list: a discrete per-cell value read at block scale
     *  has to be interpolated. */
    private final float[] potential,clayField;
    private final int candidateCells;
    private final String census;
    private final Map<Long,Mound[]> tiles=new ConcurrentHashMap<>();
    private final TermiteColonies colonies;
    /** Column reads made by {@link #strength} and {@link #fall} and the colony gradient, for the report's cost line. */
    public static final LongAdder COLUMN_READS=new LongAdder();

    public static TermiteMounds of(PlanetModel model) {return model.termiteMounds();}

    TermiteMounds(PlanetModel model) {
        this.model=model;var grid=model.grid;
        potential=new float[grid.count];clayField=new float[grid.count];
        int cells=0;double sum=0,best=0;
        for(int i=0;i<grid.count;i++) {
            clayField[i]=(float)clay(model,i);
            potential[i]=(float)potential(model,i);
            if(potential[i]>0) {cells++;sum+=potential[i];best=Math.max(best,potential[i]);}
        }
        candidateCells=cells;
        double cw=model.config.cellWidth();
        census=String.format(Locale.ROOT,
                "%d of %d coarse cells are termite country (%.3f%% of the grid, %.0f km2 potential-weighted), strongest %.2f",
                cells,grid.count,100.0*cells/grid.count,sum*cw*cw/1e6,best);
        colonies=new TermiteColonies(model.seed,new TermiteColonies.Ground() {
            public double potential(double x,double z) {
                var at=grid.facePoint(x,z);
                return grid.interpolate(potential,at.face(),at.u(),at.v());
            }
            public double strength(int x,int z) {return TermiteMounds.this.strength(x,z);}
            public double height(int x,int z) {COLUMN_READS.increment();return model.column(x,z).height();}
        });
    }

    /** The colony layer: where the colonies are and how a point belongs to one. */
    public TermiteColonies colonies() {return colonies;}

    /** How strongly a COARSE CELL is mound country, 0..1: hot, dry-grassland rather than forest, and on fine ground.
     *  Read from the cell's stored fields alone, so the whole grid can be swept without a column. It is deliberately
     *  GENEROUS against the per-column rule -- it is a gate, and a gate that refused a cell the columns inside it
     *  would have accepted would silently lose mounds, which is the failure R202 exists to catch. */
    public static double potential(PlanetModel model,int cell) {
        int sea=model.config.seaLevel();
        double h=model.height(cell);
        if(h<=sea+ABOVE_SEA) return 0;
        var grid=model.grid;int face=grid.face(cell);double u=grid.u(cell),v=grid.v(cell);
        var eco=model.ecoregions();
        double hot=Noise.smooth(Noise.clamp((eco.thermal(face,u,v,h)-WARM_LOW)/(WARM_FULL-WARM_LOW),0,1));
        if(hot<=0) return 0;
        // The cell's own climate half of the habitability coordinate. The full coordinate carries a burn mosaic and a
        // metre-sized fringe that are block-scale and belong to the column, not to a cell a kilometre across.
        double arid=eco.aridity(face,u,v,model.moisture(cell),model.continental(cell));
        double open=Noise.smooth(Noise.clamp((arid-DRY_LOW)/(DRY_FULL-DRY_LOW),0,1))
                *(1-Noise.smooth(Noise.clamp((arid-CANOPY_FROM)/(CANOPY_GONE-CANOPY_FROM),0,1)));
        if(open<=0) return 0;
        double clay=clay(model,cell);
        if(clay<=0) return 0;
        return hot*open*clay;
    }

    /** How much builder's clay the cell's own rock column will yield, 0..1: the clay-yielding share of it, less its
     *  sand. A mound is cemented subsoil, so what matters is what the parent rock WEATHERS TO and not what it is:
     *  mudstone goes straight to clay; volcanic ash goes to smectite; basalt and dolerite go to the deep black
     *  cracking clay that is the classic mound country of the miombo and the Top End; limestone leaves a red clay
     *  residue, but only a thin one. Sandstone is SUBTRACTED rather than merely left out, because a termite cannot
     *  cement a grain of quartz to another one -- that is R274's "thinning on sand" read at its own source, and it
     *  is why a sandstone country with a little mudstone in it carries no field at all. */
    public static double clayYield(Lithology.Unit unit) {
        return switch(unit) {
            case MUDSTONE->1.00;
            case TUFF->.55;
            case BASALT,DOLERITE->.50;
            case GREYWACKE->.50;
            case LIMESTONE,KARST->.25;
            case SANDSTONE,RED_SANDSTONE->-SAND_WEIGHT;
            default->0;
        };
    }
    public static double clay(PlanetModel model,int cell) {
        var sequence=model.lithology.sequence(cell);
        if(sequence==null||sequence.length==0) return 0;
        double share=0;
        for(var unit:sequence) share+=clayYield(unit);
        share/=sequence.length;
        return Noise.smooth(Noise.clamp((share-CLAY_LOW)/(CLAY_FULL-CLAY_LOW),0,1));
    }

    /** How strongly a COLUMN carries mounds, 0..1. Everything the cell potential says, refined by the three things
     *  only a column knows: how deep the soil is, how well the ground drains, and whether it is a wet hollow. This is
     *  the number the density of the field is proportional to, and it is what "the density follows the ground" means
     *  in code. */
    public double strength(int blockX,int blockZ) {
        var grid=model.grid;
        var at=grid.facePoint(blockX,blockZ);
        double country=grid.interpolate(potential,at.face(),at.u(),at.v());
        if(country<=0) return 0;
        var column=model.column(blockX,blockZ);COLUMN_READS.increment();
        int sea=model.config.seaLevel();
        if(column.height()<=sea+ABOVE_SEA) return 0;
        // The refusals, first and outright: R274's wet hollows. A mound is a chimney of unfired clay and one season
        // standing in water takes it back to the ground it came from.
        if(Double.isFinite(column.water())&&column.water()>column.height()-.5) return 0;
        if(column.wetland()>=WET_GONE) return 0;
        if(column.channelDistance()<CHANNEL_NEAR) return 0;
        // The column's own habitability, which carries the burn mosaic and the margin fringe the cell gate cannot:
        // a burnt patch inside a woodland is open ground and carries mounds, and the edge of a gallery forest is
        // shaded out block by block rather than cell by cell.
        double hab=model.ecoregions().habitability(at.face(),at.u(),at.v(),column,0);
        double open=Noise.smooth(Noise.clamp((hab-DRY_LOW)/(DRY_FULL-DRY_LOW),0,1))
                *(1-Noise.smooth(Noise.clamp((hab-CANOPY_FROM)/(CANOPY_GONE-CANOPY_FROM),0,1)));
        if(open<=0) return 0;
        double soil=SOIL_FLOOR+(1-SOIL_FLOOR)
                *Noise.smooth(Noise.clamp((model.soilDepth(blockX,blockZ)-SOIL_LOW)/(SOIL_FULL-SOIL_LOW),0,1));
        return country*open*soil*drainage(blockX,blockZ);
    }

    /** The ground's fall for drainage, rise over run across {@link #FALL_SPAN} blocks each side. Heights are whole blocks, so
     *  a gentle plain that drops one block in twenty reads as a stair when it is measured across eight: the window holds a
     *  step (a fall of .125) or it holds none (nought, which {@link #SHED_FLOOR} calls ponded), and the field of mounds is cut
     *  into bands a few blocks wide. A colony does not feel a block step, it feels the plain's grade. */
    public double fall(int blockX,int blockZ) {
        int s=FALL_SPAN;COLUMN_READS.add(4);
        return fallOf(model.column(blockX+s,blockZ).height(),model.column(blockX-s,blockZ).height(),
                model.column(blockX,blockZ+s).height(),model.column(blockX,blockZ-s).height(),s);
    }
    /** The pure sum of {@link #fall}: the larger rise over the run of {@code 2 * span} across the two axes. Split out so a
     *  test can hold FX-23's span without a planet. */
    static double fallOf(double east,double west,double south,double north,int span) {
        return Math.max(Math.abs(east-west),Math.abs(south-north))/(2.0*span);
    }
    /** The pure shedding term of {@link #drainage}: {@link #SHED_FLOOR} for ponded ground, 1 once the fall reaches
     *  {@link #FALL_FULL}. */
    static double sheds(double fall) {
        return SHED_FLOOR+(1-SHED_FLOOR)*Noise.smooth(Noise.clamp((fall-FALL_LOW)/(FALL_FULL-FALL_LOW),0,1));
    }
    public static final int FALL_SPAN=12;

    /** How well the column drains, 0..1: a BAND and not a direction. Dead flat ground ponds in the wet season and
     *  carries nothing; a little fall sheds it; a hillside past {@link #FALL_STEEP} creeps its own soil downhill
     *  faster than a colony can mine it, and past {@link #FALL_GONE} there is no soil there to mine. */
    public double drainage(int blockX,int blockZ) {
        double fall=fall(blockX,blockZ);
        double sheds=sheds(fall);
        double holds=1-Noise.smooth(Noise.clamp((fall-FALL_STEEP)/(FALL_GONE-FALL_STEEP),0,1));
        return sheds*holds;
    }

    /** How much this column is a seasonally waterlogged flat, 0..1: dead flat ground on heavy clay, which stands full
     *  of water through the wet season and leaves a colony no way down out of the sun. It is what decides how
     *  flat-sided a mound is, and so which way it lies (R274's magnetic mounds). */
    public double seasonalFlat(int blockX,int blockZ) {
        double flat=1-Noise.smooth(Noise.clamp((model.surfaceSlope(blockX,blockZ)-FLAT_FROM)/(FLAT_GONE-FLAT_FROM),0,1));
        var at=model.grid.facePoint(blockX,blockZ);
        return flat*model.grid.interpolate(clayField,at.face(),at.u(),at.v());
    }
    /** The interpolated clay a column's ground yields, for a report that wants to plot the field rather than the
     *  cells. */
    public double clayAt(int blockX,int blockZ) {
        var at=model.grid.facePoint(blockX,blockZ);
        return model.grid.interpolate(clayField,at.face(),at.u(),at.v());
    }

    // ---------------------------------------------------------------- the placement

    /** Whether any mound can reach a chunk whose north-west block is (minX, minZ). One coarse-cell read per corner and
     *  nothing else: this is what keeps the other ninety-nine per cent of a planet free of this class. */
    public boolean touches(int minX,int minZ) {
        var grid=model.grid;
        // A block's interpolated country is a blend of the four cells round it, so a chunk can carry a mound whenever
        // any cell within one of it is country. Stepping by a whole cell width and adding a cell of margin covers
        // exactly that, and costs a handful of array reads on a chunk that is nowhere near a savanna.
        int reach=(int)Math.ceil(HEIGHT_MAX*SLENDER_MAX*(1+WEDGE_LONG)*(1+FLUTE)+APRON_MIN)
                +(int)Math.ceil(model.config.cellWidth())+2;
        int step=Math.max(1,(int)(model.config.cellWidth()*.5));
        for(int dz=-reach;dz<=16+reach;dz+=step) for(int dx=-reach;dx<=16+reach;dx+=step)
            if(potential[grid.cellAt(minX+dx,minZ+dz)]>0) return true;
        return false;
    }
    /** Coarse cells with any potential at all: nought where a preset has no hot dry grassland on fine ground. */
    public int candidateCells() {return candidateCells;}
    public String census() {return census;}

    /** Every mound whose apron meets the box, in no particular order. */
    public List<Mound> near(int minX,int minZ,int maxX,int maxZ) {
        var found=new ArrayList<Mound>();
        int reach=(int)Math.ceil(HEIGHT_MAX*SLENDER_MAX*(1+WEDGE_LONG)*(1+FLUTE)*APRON+APRON_MIN)+2;
        for(int tz=Math.floorDiv(minZ-reach,TILE);tz<=Math.floorDiv(maxZ+reach,TILE);tz++)
            for(int tx=Math.floorDiv(minX-reach,TILE);tx<=Math.floorDiv(maxX+reach,TILE);tx++)
                for(var m:tile(tx,tz))
                    if(m.maxX()>=minX&&m.minX()<=maxX&&m.maxZ()>=minZ&&m.minZ()<=maxZ) found.add(m);
        return found;
    }

    /** The mound a block stands inside, or null: the strongest rise at the column, so two overlapping aprons are
     *  decided by the mound that actually reaches higher there. */
    public Mound at(double blockX,double blockZ) {
        Mound best=null;double most=0;
        for(var m:near((int)Math.floor(blockX),(int)Math.floor(blockZ),(int)Math.floor(blockX),(int)Math.floor(blockZ))) {
            double r=rise(m,blockX,blockZ);
            if(r>most) {most=r;best=m;}
        }
        return best;
    }

    /** TM-3. The colony cells drawing a tile reads, as {@link TermiteColonies#cellRange}: the box {@code draw} hands to
     *  {@code colonies.near}. A finder warms these one a look before it draws the tile, so a tile draw pulls in no cold cell. */
    public static int[] tileCellRange(int tileX,int tileZ) {
        int x0=tileX*TILE,z0=tileZ*TILE;
        return TermiteColonies.cellRange(x0-HALO-16,z0-HALO-16,x0+TILE+HALO+16,z0+TILE+HALO+16);
    }

    /** TM-3. The mounds of a tile if it is already drawn and kept, else null: a read that never draws. */
    public Mound[] tileIfCached(int tileX,int tileZ) {return tiles.get((long)tileX<<32^(tileZ&0xFFFFFFFFL));}

    /** The mounds drawn in one tile, built once and kept. */
    public Mound[] tile(int tileX,int tileZ) {
        long key=(long)tileX<<32^(tileZ&0xFFFFFFFFL);
        var held=tiles.get(key);
        if(held!=null) return held;
        TILE_DRAWS.increment();
        var drawn=draw(tileX,tileZ);
        if(tiles.size()>TILES_HELD) tiles.clear();
        tiles.putIfAbsent(key,drawn);
        return drawn;
    }

    /** One candidate on the lattice, before the competition: where it stands, how strong a colony it is, and how big
     *  the colony grew. Null where the ground refuses it or the vacancy takes it.
     *
     *  The ORDER of the tests is the whole of this method's cost. The vacancy is a hash and costs nothing; the coarse
     *  cell is one array read; only what survives both is worth a column, and a column is what {@link #strength}
     *  costs. At this lattice spacing a tile and its halo hold about fifteen hundred nodes, and on ground that is not
     *  savanna almost none of them reaches the column. */
    Candidate candidate(int i,int j,TermiteColonies.Colony[] near) {
        long h=Noise.mix(model.seed^SALT^(i*0x9E3779B97F4A7C15L)^(j*0xC2B2AE3D27D4EB4FL));
        if(Noise.unit(h^3)>=KEEP) return null;
        // Jitter first, then the warp, so the two are independent: the jitter takes a node off its own cell and the
        // warp bends whole runs of them at once. A node that only jittered would still sit in its own lattice cell,
        // and a field of them reads as a lattice with noise on it however far each one is thrown.
        double px=(i+.5+JITTER*(2*Noise.unit(h^1)-1))*SPACING;
        double pz=(j+.5+JITTER*(2*Noise.unit(h^2)-1))*SPACING;
        px+=SPACING*(WARP_LONG*Noise.value(model.seed^SALT^0x11L,px/WARP_LONG_WAVE,0,pz/WARP_LONG_WAVE)
                +WARP_SHORT*Noise.value(model.seed^SALT^0x12L,px/WARP_SHORT_WAVE,0,pz/WARP_SHORT_WAVE));
        pz+=SPACING*(WARP_LONG*Noise.value(model.seed^SALT^0x13L,pz/WARP_LONG_WAVE,0,px/WARP_LONG_WAVE)
                +WARP_SHORT*Noise.value(model.seed^SALT^0x14L,pz/WARP_SHORT_WAVE,0,px/WARP_SHORT_WAVE));
        // THE COLONY GATE, before the column is read: a candidate stands only inside a colony (thinning to nothing at
        // its edge) or, rarely, alone. It is a pure function of the candidate and the colonies near it.
        var member=colonies.member(near,px,pz);
        if(member.q()<1) {if(Noise.unit(h^0x15)>=TermiteColonies.accept(member.q())) return null;}
        else if(Noise.unit(h^0x16)>=TermiteColonies.SOLITARY) return null;
        int bx=(int)Math.floor(px),bz=(int)Math.floor(pz);
        double strength=strength(bx,bz);
        if(strength<FIELD_LOW) return null;
        return new Candidate(px,pz,grew(h,strength),Noise.unit(h^5),strength,h,member.q()<1?member.id():0,false);
    }

    /** How tall a colony grew, in blocks: {@link #MOST_YOUNG} of them between the knee and the shoulder and the rest
     *  running on up to a true cathedral, weighted so the cathedral is rare and by the ground it stands on, because
     *  nothing grows that big where there is not enough to eat. */
    static double grew(long h,double strength) {
        double age=Noise.unit(h^6);
        if(age<MOST_YOUNG) return HEIGHT_MIN+(SHOULDER-HEIGHT_MIN)*(age/MOST_YOUNG);
        double on=(age-MOST_YOUNG)/(1-MOST_YOUNG);
        return SHOULDER+(HEIGHT_MAX-SHOULDER)*Math.pow(on,TALL_POWER)
                *(.45+.55*Noise.smooth(Noise.clamp(strength/FORAGE_FULL,0,1)));
    }

    record Candidate(double x,double z,double height,double vigour,double strength,long seed,long colony,boolean old) {}

    /** How far a colony forages, in blocks: further where the ground feeds less, and further for a bigger colony.
     *  This is where the spacing comes from, and it is the only place it comes from. */
    public static double territory(double height,double strength) {
        double forage=Noise.smooth(Noise.clamp(strength/FORAGE_FULL,0,1));
        return TERRITORY_RICH+(TERRITORY_POOR-TERRITORY_RICH)*Math.pow(1-forage,TERRITORY_POWER)
                +TERRITORY_PER_HEIGHT*(height-HEIGHT_MIN);
    }

    /** Draws one tile: every candidate whose warped position falls in it, less every one a stronger neighbour has
     *  already taken the ground from.
     *
     *  The sweep reads a HALO of lattice nodes round the tile, because a candidate outside it can suppress one inside
     *  it and a tile that did not look would grow a seam of extra mounds along its own edge -- which is a lattice at
     *  the TILE's spacing, and R168 does not care which lattice it is.
     *
     *  Candidates are binned at {@link #BIN}, the widest exclusion any pair can have, so each one is compared with the
     *  nine bins round its own and not with the whole halo. Written out flat the sweep is quadratic in about fifteen
     *  hundred nodes, which is a million distance checks for one tile. */
    private Mound[] draw(int tileX,int tileZ) {
        int x0=tileX*TILE,z0=tileZ*TILE;
        int i0=(int)Math.floor((x0-HALO)/SPACING)-1,i1=(int)Math.ceil((x0+TILE+HALO)/SPACING)+1;
        int j0=(int)Math.floor((z0-HALO)/SPACING)-1,j1=(int)Math.ceil((z0+TILE+HALO)/SPACING)+1;
        var bins=new HashMap<Long,List<Candidate>>();
        var inside=new ArrayList<Candidate>();
        // Every colony that can touch a candidate of this tile or its halo. Warp and jitter move a candidate a few
        // blocks past the lattice range, so the box is grown a little; the answer does not depend on how much, because
        // a colony further than its own reach cannot give a point a membership under 1.
        var near=colonies.near(x0-HALO-16,z0-HALO-16,x0+TILE+HALO+16,z0+TILE+HALO+16);
        for(int j=j0;j<=j1;j++) for(int i=i0;i<=i1;i++) {
            var c=candidate(i,j,near);
            if(c==null) continue;
            bins.computeIfAbsent(bin(c.x(),c.z()),k->new ArrayList<>()).add(c);
            if(c.x()>=x0&&c.x()<x0+TILE&&c.z()>=z0&&c.z()<z0+TILE) inside.add(c);
        }
        // The old mound of every colony whose site falls in the tile or its halo: vigour 2, so it beats every lattice
        // candidate; two old mounds tie on the seed, as two equal candidates do.
        for(var col:near) {
            if(col.x()<x0-HALO||col.x()>=x0+TILE+HALO||col.z()<z0-HALO||col.z()>=z0+TILE+HALO) continue;
            var c=new Candidate(col.x(),col.z(),col.oldHeight(),TermiteColonies.OLD_VIGOUR,col.strength(),col.id(),col.id(),true);
            bins.computeIfAbsent(bin(c.x(),c.z()),k->new ArrayList<>()).add(c);
            if(c.x()>=x0&&c.x()<x0+TILE&&c.z()>=z0&&c.z()<z0+TILE) inside.add(c);
        }
        var built=new ArrayList<Mound>();
        for(var c:inside) if(!beaten(bins,c,territory(c.height(),c.strength()))) built.add(shape(c));
        return built.toArray(new Mound[0]);
    }
    private static long bin(double x,double z) {
        return (long)Math.floorDiv((int)Math.floor(x),BIN)<<32^(Math.floorDiv((int)Math.floor(z),BIN)&0xFFFFFFFFL);
    }
    /** Whether a stronger colony already holds the ground: the varying hard core. The exclusion is the MEAN of the two
     *  territories, so a big mound and a small one settle at the spacing between their two, which is what makes the
     *  spacing distribution SPREAD instead of standing at one number. A tie on vigour is broken by the seed, so the
     *  answer never depends on the order the bins were filled in and a tile drawn twice is the same tile. */
    private boolean beaten(Map<Long,List<Candidate>> bins,Candidate c,double mine) {
        int cx=Math.floorDiv((int)Math.floor(c.x()),BIN),cz=Math.floorDiv((int)Math.floor(c.z()),BIN);
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
            var bucket=bins.get((long)(cx+dx)<<32^((cz+dz)&0xFFFFFFFFL));
            if(bucket==null) continue;
            for(var o:bucket) {
                if(o==c) continue;
                if(o.vigour()<c.vigour()||o.vigour()==c.vigour()&&o.seed()<=c.seed()) continue;
                if(Math.hypot(o.x()-c.x(),o.z()-c.z())<(mine+territory(o.height(),o.strength()))*.5) return true;
            }
        }
        return false;
    }

    /** A surviving candidate given its form. */
    private Mound shape(Candidate c) {
        long h=c.seed();
        double slender=SLENDER_MIN+(SLENDER_MAX-SLENDER_MIN)*Noise.unit(h^7);
        double radius=Noise.clamp(c.height()*slender,RADIUS_MIN,RADIUS_MAX);
        // THE WEDGE FOLLOWS THE SEASONAL FLAT. A flat-sided mound is what a colony builds where it cannot dig DOWN to
        // escape the heat of the day, and it cannot dig down where the black clay of a dead-flat plain stands full of
        // water for half the year -- so the form is caused by the same two fields, flatness and clay, and the wedge is
        // the model's own statement about them rather than a share drawn at random.
        //
        // It was written against the DRAINAGE term first and gave nought flat-sided mounds on SMALL at seed 847, for a
        // reason worth keeping: a mound only exists where the drainage term is already good, so "low drainage" is
        // empty by construction wherever there is a mound to ask the question about. Flatness is not, because the
        // drainage band opens at a twelfth of what counts as a hillside and most of a plain sits inside it.
        double wedge=Noise.clamp(seasonalFlat((int)Math.floor(c.x()),(int)Math.floor(c.z()))*(.55+.85*Noise.unit(h^8)),0,1);
        // The old mound keeps room for its nursery: a wedge thins the cross axis, and COMB_SHELL needs the width.
        if(c.old()) {wedge=Math.min(wedge,OLD_WEDGE_CAP);radius=Math.max(radius,OLD_RADIUS_MIN);}
        double bearing=wedge>=WEDGE_BAR
                // Along the meridian, within the few degrees a real colony gets it wrong by.
                ?meridian(c.x(),c.z())+.16*(2*Noise.unit(h^9)-1)
                // A round mound has no axis to speak of; it is given one anyway so its flutes are not all in step.
                :2*Math.PI*Noise.unit(h^9);
        double profile=PROFILE_LOW+(PROFILE_HIGH-PROFILE_LOW)*Noise.unit(h^0xA);
        int flutes=FLUTES_LOW+(int)(Noise.unit(h^0xB)*(FLUTES_HIGH-FLUTES_LOW+1));
        // A tall mound erodes and leans; a low one has not stood long enough to.
        double lean=LEAN*Noise.unit(h^0xC)*Noise.clamp((c.height()-HEIGHT_MIN)/(HEIGHT_MAX-HEIGHT_MIN),0,1);
        // The mound's DATUM: the model's own ground at its middle. A mound's crest is level, so every column of it is
        // filled from that column's own finished surface up to the crest rather than by its own rise -- which is what
        // makes a mound sit IN the ground on a slight slope instead of riding over it as a tilted copy of itself.
        int base=(int)Math.floor(model.column((int)Math.floor(c.x()),(int)Math.floor(c.z())).height());
        return new Mound(c.x(),c.z(),base,c.height(),radius,wedge,bearing,profile,
                FLUTE*(.4+.6*Noise.unit(h^0xD)),flutes,lean,2*Math.PI*Noise.unit(h^0xE),c.vigour(),c.strength(),h,c.colony(),c.old());
    }

    /** The bearing of the meridian at a point, in the block frame: the direction north lies in, found from the
     *  GRADIENT of the model's own latitude field.
     *
     *  It has to be the gradient and not a constant, because on a cube topology the block grid's +z is north only on
     *  one face and turns through a right angle across an edge; a constant would have laid every aligned mound on
     *  one face along the meridian and every one on the next across it, which is R168's repeated form on a lattice
     *  wearing a physical justification. Where the field is flat -- a flat topology with latitude climate switched
     *  off has no poles at all -- there is no meridian, and the caller gets the block frame's own +z, which is the
     *  only answer such a planet has. */
    public double meridian(double blockX,double blockZ) {
        var grid=model.grid;var eco=model.ecoregions();
        double step=Math.max(8,model.config.cellWidth()*.5);
        var east=grid.facePoint(blockX+step,blockZ);var west=grid.facePoint(blockX-step,blockZ);
        var south=grid.facePoint(blockX,blockZ+step);var north=grid.facePoint(blockX,blockZ-step);
        var here=grid.facePoint(blockX,blockZ);
        // Across a face edge the two samples are in different frames and the difference is meaningless, so a point
        // near one reads a one-sided difference against its own centre instead.
        double dx=east.face()==here.face()&&west.face()==here.face()
                ?(eco.latitude(east.face(),east.u(),east.v())-eco.latitude(west.face(),west.u(),west.v()))/(2*step)
                :east.face()==here.face()
                        ?(eco.latitude(east.face(),east.u(),east.v())-eco.latitude(here.face(),here.u(),here.v()))/step
                        :(eco.latitude(here.face(),here.u(),here.v())-eco.latitude(west.face(),west.u(),west.v()))/step;
        double dz=south.face()==here.face()&&north.face()==here.face()
                ?(eco.latitude(south.face(),south.u(),south.v())-eco.latitude(north.face(),north.u(),north.v()))/(2*step)
                :south.face()==here.face()
                        ?(eco.latitude(south.face(),south.u(),south.v())-eco.latitude(here.face(),here.u(),here.v()))/step
                        :(eco.latitude(here.face(),here.u(),here.v())-eco.latitude(north.face(),north.u(),north.v()))/step;
        if(Math.hypot(dx,dz)<1e-12) return 0;
        return Math.atan2(dz,dx);
    }

    // ---------------------------------------------------------------- the form

    /** How far a mound's body rises over the ground at a point, in blocks; 0 or less outside it.
     *
     *  The plan is a SUPERELLIPSE whose exponent runs from 2 (a round cathedral) to {@link #PLAN_FLAT} (a magnetic
     *  mound's flat sides and soft corners), stretched along the long axis and squeezed across it as the wedge rises,
     *  and its radius is then cut by the flutes -- the vertical ribs and buttresses a real mound's outer wall is
     *  built as. Without the flutes the plan is a drawn shape and a field of them reads as a field of drawn shapes,
     *  which is the whole of R168 at this scale.
     *
     *  The flank profile is {@code (1-q)^profile}. The exponent is bounded at {@link #PROFILE_LOW} rather than
     *  allowed down to the low powers that give the steepest silhouette, because a power under about a half tapers
     *  to nothing with an unbounded gradient and draws a vertical rim round the whole footprint -- the trap the
     *  delta apexes and the alluvial fans were both caught by. */
    public static double rise(Mound m,double x,double z) {
        double dx=x-m.x(),dz=z-m.z();
        double c=Math.cos(m.bearing()),s=Math.sin(m.bearing());
        double along=dx*c+dz*s,across=-dx*s+dz*c;
        double longHalf=m.radius()*(1+WEDGE_LONG*m.wedge()),crossHalf=m.radius()*(1-WEDGE_THIN*m.wedge());
        if(longHalf<=0||crossHalf<=0) return 0;
        // The flutes cut the outline in, not out, so a mound never reaches past its own recorded reach.
        double angle=Math.atan2(across,along);
        double cut=1-m.flute()*(.5+.5*Math.cos(m.flutes()*angle+m.leanBearing()));
        double p=PLAN_ROUND+(PLAN_FLAT-PLAN_ROUND)*m.wedge();
        double q=Math.pow(Math.abs(along)/(longHalf*cut),p)+Math.pow(Math.abs(across)/(crossHalf*cut),p);
        if(q>=1) return 0;
        return m.height()*Math.pow(1-q,m.profile());
    }

    /** How far the mound's crest is pushed off the vertical at a given height above its base, in blocks: what makes
     *  an old mound lean instead of standing plumb. Applied by the block builder as a shear of the column it reads,
     *  so the body is drawn leaning rather than drawn upright and then moved. */
    public static double[] shear(Mound m,double y) {
        double t=Noise.clamp(y/Math.max(1e-6,m.height()),0,1);
        double off=m.lean()*m.height()*t*t;
        return new double[]{off*Math.cos(m.leanBearing()),off*Math.sin(m.leanBearing())};
    }

    /** What a block inside a mound's footprint is made of. WALL is the hard cemented clay of the outer shell; COMB the
     *  fragile nursery in the base and the middle of it, which is what the mound is FOR and what an animal that opens
     *  one is after; NONE is outside the body altogether.
     *
     *  The comb is deliberately a CORE and not a filling: it sits in the lower half of the mound and well inside the
     *  wall, so a mound has to be opened at its flank near the ground to reach it and a player who knocks the top off
     *  gets clay. A mound under {@link #COMB_LEAST} blocks tall has no room for one.
     *
     *  HOLE and SCAR are the old holes of a colony (TM-2, {@link #opened}): HOLE is the air of a flank hole an animal
     *  once tore, SCAR the wall round it that the colony has begun to rebuild. {@link #code} answers them; the
     *  undamaged body, which is what the hole is cut from, is {@link #body}. */
    public enum Block {NONE,WALL,COMB,HOLE,SCAR}
    /** How tall a mound has to be to hold a nursery, how far up it the nursery reaches as a share of the body, and how
     *  far out from the axis, as a share of the radius at that height. */
    public static final double COMB_LEAST=2.2,COMB_TOP=.62,COMB_SPAN=.52;
    /** TM-5. How tall an ordinary mound has to be to keep a nest: the height that holds a nursery ({@link #COMB_LEAST}). */
    public static final double NEST_LEAST=COMB_LEAST;
    /** Blocks of cemented clay the nursery must leave between itself and the outside, on the THIN axis of a wedge.
     *
     *  A share of the half-width is not a wall. On a magnetic mound the thin axis is only a block or two across, so
     *  {@link #COMB_SPAN} of it leaves under one block of shell and the comb comes out flush on the broad faces --
     *  which is exactly what the flat-sided renders showed, a slab of pale nursery let into the clay like a hole,
     *  and the opposite of what this class claims two paragraphs up. The long axis needs no such clause: it is the
     *  wedge's WIDE direction and the share already leaves plenty.
     *
     *  It is 1.5 and not 1.0 because the comb is read at a BLOCK and the block has its own half-width: a block whose
     *  centre sits at .68 of the way out still has its outer face at 1.18, so a shell of one block measured to the
     *  centre left no whole block of clay outside it and the nursery stayed flush with the face. Measured to the
     *  face, a three-block blade comes out as one block of comb with one of clay either side, and a blade too thin
     *  for that gets no nursery at all -- which is the honest answer at this scale rather than a hole in the side. */
    public static final double COMB_SHELL=1.5;

    public static final double OLD_COMB_SHELL=.6,OLD_RADIUS_MIN=1.9;
    /** The most flat-sided an old mound is: its wedge is capped so its nursery fits ({@link #COMB_SHELL}). */
    public static final double OLD_WEDGE_CAP=.45;

    /** The body of a mound at a block, given the mound's own datum. {@code y} is a world Y.
     *
     *  The LEAN is applied here, as a shear of the point the shape is read at: the higher up the mound the block is,
     *  the further the point is pushed back against the lean, so the body is drawn leaning rather than drawn upright
     *  and then moved sideways -- which would have left the foot hanging off the ground on the downhill side. */
    public static Block body(Mound m,double x,int y,double z) {
        double up=y-m.base();
        if(up<0||up>m.height()) return Block.NONE;
        double[] off=shear(m,up);
        double r=rise(m,x-off[0],z-off[1]);
        if(r<=up) return Block.NONE;
        if(m.height()<COMB_LEAST||up>m.height()*COMB_TOP) return Block.WALL;
        // Inside the wall: how far in the point is, as a share of the body's own reach at this height.
        double dx=x-off[0]-m.x(),dz=z-off[1]-m.z();
        double c=Math.cos(m.bearing()),s=Math.sin(m.bearing());
        double along=dx*c+dz*s,across=-dx*s+dz*c;
        double longHalf=m.radius()*(1+WEDGE_LONG*m.wedge()),crossHalf=m.radius()*(1-WEDGE_THIN*m.wedge());
        double acrossIn=Math.min(COMB_SPAN*crossHalf,crossHalf-(m.old()?OLD_COMB_SHELL:COMB_SHELL));
        if(acrossIn<=0) return Block.WALL;
        if(!(Math.abs(along)<=COMB_SPAN*longHalf&&Math.abs(across)<=acrossIn)) return Block.WALL;
        // An old mound's nursery is cut thin (OLD_COMB_SHELL), and a width measured on the base is wider than the body
        // is at the height of the comb, so it is held to be roofed: clay over it, so the nursery never opens to the sky. (Clay on all four sides as well
        // was tried and holds a nursery in only 15% to 25% of old mounds at their widths; a face on the low flank may show,
        // and the comb seals it.)
        if(m.old()&&!solid(m,x,y+1,z)) return Block.WALL;
        return Block.COMB;
    }
    /** Whether any body stands at a point: the first half of {@link #body}. */
    private static boolean solid(Mound m,double x,int y,double z) {
        double up=y-m.base();
        if(up<0||up>m.height()) return false;
        double[] off=shear(m,up);
        return rise(m,x-off[0],z-off[1])>up;
    }

    // ---------------------------------------------------------------- old holes (TM-2)

    /** The lowest mound that can be generated opened. The design asked 1.8; TM-2's measurement ({@code TermiteLifeTests},
     *  60 game days of random ticks) is that a goal-style hole closes on a mound of 5 or more (15 of 15) and not on one of 3.5 or
     *  less (0 of 24), with 4 between (13 of 23); below about 4 the mound is too thin at the height of a hole for a tunnel
     *  at all. A GENERATED hole at 4.5 and up (180 holes: both hole heights, four shapes, flat and old) closes whole in 164 and
     *  leaves one unroofed air cell in the other 16 (about 9%, a dent, accepted as debt by D1); none leaves more. A hole an
     *  animal tears is a different matter (D1, TM-2b): it is torn only where {@code TermiteLife.inside} already holds, and
     *  every one of those closes (98 of 98) -- but no mound of 3 or less offers such a cell, and half of the 4-tall ones do. */
    public static final double HOLE_LEAST=4.5;
    /** The share of the mounds of at least {@link #HOLE_LEAST} in a colony that are generated opened, and of old ones. */
    public static final double HOLE_SHARE=1.0/3,HOLE_SHARE_OLD=.5;
    /** The longest a generated hole is, in blocks of tunnel through the wall. */
    public static final int HOLE_DEEP=4;

    /** The cut of one old hole: a ray from the mound's axis at one height, outward along {@code (ux,uz)}; the tunnel is
     *  the body cells on it from {@code from} outward, {@code half} wide, and {@code repair} how far its scar has got. */
    private record Hole(double ox,double oz,double ux,double uz,int up,double from,double half,int repair) {}
    private static final ThreadLocal<Object[]> LAST_HOLE=new ThreadLocal<>();

    /** Whether the mound was generated opened, by its own hash: a third of the colony mounds of at least
     *  {@link #HOLE_LEAST}, and half the old ones. A pure function of the mound, so every chunk that reaches it
     *  agrees without reading a neighbour. */
    public static boolean opened(Mound m) {
        if(m.colony()==0||m.height()<HOLE_LEAST) return false;
        if(!(Noise.unit(m.seed()^0x20L)<(m.old()?HOLE_SHARE_OLD:HOLE_SHARE))) return false;
        return hole(m)!=null;
    }
    /** How far the scar of an opened mound has healed, 0 (last night) to 3 (about to be wall again), by its hash. */
    public static int scarStage(Mound m) {
        var h=hole(m);
        return h==null?0:h.repair();
    }
    private static Hole hole(Mound m) {
        var c=LAST_HOLE.get();
        if(c!=null&&c[0]==m) return (Hole)c[1];
        var h=cut(m);
        LAST_HOLE.set(new Object[]{m,h});
        return h;
    }
    /** The hole through a flank, low and straight in toward the nursery: it ends on the first comb it reaches, so the
     *  comb shows at the bottom of it, and a mound with no comb on that line gets a dent two blocks deep. */
    private static Hole cut(Mound m) {
        long s=m.seed();
        double th=2*Math.PI*Noise.unit(s^0x21L);
        int up=m.height()>=3.6&&Noise.unit(s^0x22L)<.5?2:1;
        double[] off=shear(m,up);
        double ox=m.x()+off[0],oz=m.z()+off[1],ux=Math.cos(th),uz=Math.sin(th);
        int y=m.base()+up;
        double surface=-1,comb=-1;
        for(double t=0;t<=m.reach()+2;t+=.25) {
            var b=body(m,ox+ux*t,y,oz+uz*t);
            if(b==Block.NONE) break;
            surface=t;
            if(b==Block.COMB) comb=t;
        }
        if(surface<1) return null;
        double from=comb>=0?comb+.6:surface-1.5;
        from=Math.max(from,surface-(HOLE_DEEP-1));
        // An old mound's thin shell leaves comb at the flank: the hole is always at least the outer block, comb or not.
        from=Math.min(from,surface-.9);
        // The cells a ray passes through are 4-connected when the band is half the cell's extent along the ray.
        return new Hole(ox,oz,ux,uz,up,from,.5*(Math.abs(ux)+Math.abs(uz))+.05,(int)(Noise.unit(s^0x23L)*4));
    }
    private static boolean tunnel(Mound m,Hole h,double x,int y,double z) {
        if(y-m.base()!=h.up()) return false;
        double dx=x-h.ox(),dz=z-h.oz();
        double t=dx*h.ux()+dz*h.uz(),lat=Math.abs(-dx*h.uz()+dz*h.ux());
        return t>=h.from()&&lat<=h.half()&&body(m,x,y,z)!=Block.NONE;
    }

    /** What a block of a mound is, holes included: {@link #body} with the old hole of an {@link #opened} mound cut
     *  out of its wall (HOLE) and the wall beside it marked as the scar the colony is rebuilding (SCAR). The comb at
     *  the end of the tunnel stays comb, which is how it shows. A pure function of the mound and the cell. */
    public static Block code(Mound m,double x,int y,double z) {
        var b=body(m,x,y,z);
        if(b==Block.NONE||!opened(m)) return b;
        var h=hole(m);
        if(tunnel(m,h,x,y,z)) return Block.HOLE;
        if(b==Block.COMB) return b;
        if(Math.abs(y-m.base()-h.up())>1) return b;
        double dx=x-h.ox(),dz=z-h.oz();
        if(Math.abs(-dx*h.uz()+dz*h.ux())>h.half()+1.01||dx*h.ux()+dz*h.uz()<h.from()-1.01) return b;
        if(tunnel(m,h,x+1,y,z)||tunnel(m,h,x-1,y,z)||tunnel(m,h,x,y,z+1)||tunnel(m,h,x,y,z-1)
                ||tunnel(m,h,x,y+1,z)||tunnel(m,h,x,y-1,z)) return Block.SCAR;
        return b;
    }
    /** How richly the ground round a mound is dressed at a point, 0..1: R274's "the soil round it is richer than the
     *  plain it stands on". Strongest at the foot and gone by the edge of the apron, and roughened by its own noise
     *  so the patch is not a disc -- a mound's rich ground is where its foragers work and where its spoil and its
     *  spent nest end up, and neither of those is a circle. */
    public static double apron(Mound m,double x,double z) {
        double d=Math.hypot(x-m.x(),z-m.z());
        double foot=m.reach(),edge=m.apron();
        if(d>=edge) return 0;
        double ragged=.22*Noise.value(m.seed()^0x4A9L,x/5.5,0,z/5.5)+.12*Noise.value(m.seed()^0x4AAL,x/2.1,0,z/2.1);
        double t=Noise.clamp((edge-d)/Math.max(.5,edge-foot*.35),0,1);
        return Noise.clamp(Noise.smooth(t)+ragged-.18,0,1);
    }

    /** Every mound in a box, for a census: the same answer the generator builds from. */
    public List<Mound> census(int minX,int minZ,int maxX,int maxZ) {
        var found=new ArrayList<Mound>();
        for(int tz=Math.floorDiv(minZ,TILE);tz<=Math.floorDiv(maxZ,TILE);tz++)
            for(int tx=Math.floorDiv(minX,TILE);tx<=Math.floorDiv(maxX,TILE);tx++)
                for(var m:tile(tx,tz)) if(m.x()>=minX&&m.x()<=maxX&&m.z()>=minZ&&m.z()<=maxZ) found.add(m);
        found.sort(java.util.Comparator.comparingDouble(Mound::x).thenComparingDouble(Mound::z));
        return found;
    }

    /** The regularity of a drawn set of mounds, which is this class's whole answer to R168 and is measured on the
     *  MOUNDS rather than on the candidates that were drawn to make them.
     *
     *  @param density   mounds per square metre of the BOX.
     *  @param carrying  mounds per square metre of the ground inside the box that can carry one at all, which is the
     *                   denominator the Clark-Evans ratio uses.
     *  @param clark     Clark and Evans' ratio: the mean nearest-neighbour distance over what a Poisson field of the
     *                   same density would give. 1 is Poisson, 2.0 a square lattice and 2.149 a hexagonal one.
     *  @param spacingCv how much the nearest-neighbour distances spread. A lattice is 0 and Poisson is .52.
     *  @param twoFold   the mean resultant of the DOUBLED bearings from each mound to its nearest neighbour: 1 if they
     *                   all lie on one axis.
     *  @param fourFold  the same at four-fold, which is the one a SQUARE lattice fails: its neighbours lie north,
     *                   south, east and west, and those four bearings are one point at four-fold. */
    public record Regularity(int mounds,double density,double carrying,double carryingShare,double meanSpacing,
                             double clark,double spacingCv,double twoFold,double fourFold,double heightP10,
                             double heightP50,double heightP90,double heightMax,double overPlayer,
                             double alignedShare,double alignedResultant) {}

    /** How much of a box is ground a colony could settle on at all, 0..1, sampled on a stride. */
    public double carrying(int minX,int minZ,int maxX,int maxZ,int stride) {
        int can=0,all=0;
        for(int z=minZ;z<=maxZ;z+=stride) for(int x=minX;x<=maxX;x+=stride) {
            all++;
            if(strength(x,z)>=FIELD_LOW) can++;
        }
        return all==0?0:(double)can/all;
    }

    /** Measures {@link Regularity} over a box.
     *
     *  THE DENOMINATOR IS THE POINT. Clark and Evans' ratio compares the mean nearest-neighbour distance against what
     *  a UNIFORM Poisson field of the same density would give, and a field whose intensity varies over the box breaks
     *  that comparison in the direction that matters: the mounds crowd onto the ground that carries them and the empty
     *  ground inflates the box's area, so the expected spacing comes out too large and a perfectly regular field
     *  reports as clustered. Measured that way on SMALL at seed 847 the ratio read 0.37 to 0.93 over six patches --
     *  under Poisson -- while the spacing inside each field was 15 to 28 m and visibly even.
     *
     *  So the null hypothesis is stated properly: the same mounds scattered at random over THE GROUND THAT COULD CARRY
     *  ONE, which is the ground {@link #strength} puts past {@link #FIELD_LOW}. That is the hypothesis R274's clause
     *  is actually about -- competition, not climate -- and the climate's own patchiness is measured separately as
     *  {@code carryingShare} rather than being allowed to pollute it. */
    public Regularity regularity(int minX,int minZ,int maxX,int maxZ) {
        var all=census(minX,minZ,maxX,maxZ);
        // Edge correction: a mound near the border has neighbours outside the box, so its nearest-neighbour distance
        // would be overstated. The inner set is measured and the whole set is what it is measured against.
        int guard=(int)Math.ceil(TERRITORY_POOR*.6);
        var inner=new ArrayList<Mound>();
        for(var m:all) if(m.x()>=minX+guard&&m.x()<=maxX-guard&&m.z()>=minZ+guard&&m.z()<=maxZ-guard) inner.add(m);
        double area=(double)(maxX-minX)*(maxZ-minZ);
        double share=carrying(minX,minZ,maxX,maxZ,4);
        double density=area>0?all.size()/area:0;
        double carrying=share>0&&area>0?all.size()/(area*share):0;
        if(inner.size()<12||carrying<=0)
            return new Regularity(all.size(),density,carrying,share,0,0,0,0,0,0,0,0,0,0,0,0);
        var spacings=new ArrayList<Double>();
        double sin2=0,cos2=0,sin4=0,cos4=0;
        for(var m:inner) {
            double best=Double.MAX_VALUE;Mound near=null;
            for(var o:all) {
                if(o==m) continue;
                double d=Math.hypot(o.x()-m.x(),o.z()-m.z());
                if(d<best) {best=d;near=o;}
            }
            if(near==null) continue;
            spacings.add(best);
            double a=Math.atan2(near.z()-m.z(),near.x()-m.x());
            sin2+=Math.sin(2*a);cos2+=Math.cos(2*a);sin4+=Math.sin(4*a);cos4+=Math.cos(4*a);
        }
        double mean=spacings.stream().mapToDouble(Double::doubleValue).average().orElse(0);
        double variance=spacings.stream().mapToDouble(d->(d-mean)*(d-mean)).average().orElse(0);
        int n=spacings.size();
        var heights=all.stream().mapToDouble(Mound::height).sorted().toArray();
        double over=all.stream().filter(m->m.height()>PLAYER).count()/(double)all.size();
        double alignedShare=all.stream().filter(Mound::aligned).count()/(double)all.size();
        double as=0,ac=0;int aligned=0;
        for(var m:all) if(m.aligned()) {as+=Math.sin(2*m.bearing());ac+=Math.cos(2*m.bearing());aligned++;}
        return new Regularity(all.size(),density,carrying,share,mean,mean/(.5/Math.sqrt(carrying)),
                mean>0?Math.sqrt(variance)/mean:0,Math.hypot(sin2,cos2)/n,Math.hypot(sin4,cos4)/n,
                at(heights,.1),at(heights,.5),at(heights,.9),heights.length==0?0:heights[heights.length-1],
                over,alignedShare,aligned==0?0:Math.hypot(as,ac)/aligned);
    }
    /** How tall a player is, in blocks: the line R274's "a few taller than a player" is counted against. */
    public static final double PLAYER=1.8;
    private static double at(double[] sorted,double q) {
        if(sorted.length==0) return 0;
        return sorted[Math.clamp((int)Math.round(q*(sorted.length-1)),0,sorted.length-1)];
    }

    /** Forgets every drawn tile: a report that walks a whole planet would otherwise hold every tile it touched. */
    public void forget() {tiles.clear();colonies.forget();}
    /** Forgets the drawn tiles and keeps the colonies and the column cache: the steady state of a player walking on. */
    void forgetTiles() {tiles.clear();}
}
