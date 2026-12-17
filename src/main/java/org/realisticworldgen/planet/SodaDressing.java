package org.realisticworldgen.planet;

/** R229. What the exposed shore of a soda lake carries on its floor: the bathtub rings the falling water left, and the
 *  dry plants that have come onto the ground since. Pure, so the decoration that lays the blocks, the census and the
 *  report read one answer.
 *
 *  BATHTUB RINGS. A closed lake falls in steps, not smoothly: a run of dry years drops it, a wet one holds it, and
 *  wherever it held for a while the waves cut a little bench and the drying brine left a line of salt at the water's
 *  edge. Mono Lake shows its 1941 high stand and the stands of its fall as pale lines round the basin. So each lake has
 *  a few old stands of its own, at irregular heights up its recession ({@link #stands}), and the shore is read against
 *  them:
 *
 *  1. at a stand, a strandline of halite, as wide ACROSS the ground as a strandline is — a block or two — however
 *     steep or flat the shore, because the offset from the stand is turned into blocks by the ground's own slope. A
 *     height band alone would draw a hair on a cliff and a field on a flat. The line follows the ground's contour at
 *     that height, so a bay draws it into the bay and a spur out round the spur, never a ring at one radius; it wanders
 *     a little in height where the old shore has settled, thins and swells along its length, and breaks where later
 *     gullies cut it, fading out rather than stopping;
 *  2. just below it, on the lake side, the bench the water planed while it stood there, where brine wicked up and dried
 *     to a pale crust in patches, halite and the gypsum that comes out of the brine before it: more of it on a hot
 *     lake, whose brine is the more concentrated ({@link SodaLakes#hot});
 *  3. at the water's edge today, the wet margin the lake only just left;
 *  4. and the rest, the plain lakebed.
 *
 *  DRY PLANTS. Salt-tolerant shrubs and dry grass colonise old lakebed as the salt leaches out of it, so the longer the
 *  ground has been dry the more of them there are: none at the wet margin, few low on the shore, the most at the band's
 *  outer edge, and never on a strandline or a crusted bench. Dead bushes are most of what stands nearest the water,
 *  where the salt killed what tried. Sparse throughout, and clumped where a little more water reaches the roots.
 *
 *  SALT DRIFTS (R230). Under the water of a hot lake only, on its deep bed: see {@link #drift}. */
public final class SodaDressing {
    private SodaDressing() {}
    public enum Floor {WET_MARGIN,STRANDLINE,BENCH,LAKEBED}
    public enum Plant {NONE,DEAD_BUSH,SHORT_DRY_GRASS}
    private static final long SALT=0xBA7B7B1AL;
    /** The wet margin: this close to today's water in height, and within this many blocks of it (plus up to three
     *  more where the margin wanders). */
    public static final double MARGIN_RISE=1.3,MARGIN_WIDTH=5;
    /** Half width of a strandline across the ground, in blocks, before it thins, swells and breaks. */
    static final double LINE=1.15;
    /** How far the bench below a strandline reaches across the ground toward the water, in blocks. */
    static final double BENCH=4.5;
    /** The most a strandline spans in height either side of its stand, and a bench below it, in blocks. Across the
     *  ground alone, a steep shore turned every stand into a band several blocks tall: the first render of a MEDIUM
     *  lake's hillside came out white from the water to the band's top. A strandline is a line in height too. */
    static final double LINE_RISE=.45,BENCH_RISE=.8;
    /** The most a stand wanders in height round the lake, in blocks. */
    static final double WARP=.3;
    /** The gentlest slope the offset from a stand is divided by: a dead flat still gets a line, not a field. */
    static final double FLATTEST=.04;
    /** Highest share of columns that carry a plant, at the band's outer edge where the clumping is strongest. */
    static final double PLANT_MAX=.05;

    /** The heights above today's water at which the lake stood while it fell, lowest first. More stands the further
     *  it fell, one for about every two and a half blocks, at irregular spacing; the highest a little under the band's
     *  lowest upper edge, so no line is ever cut off by the edge of the biome. None where the fall is too short to
     *  leave one above the wet margin. */
    public static double[] stands(PlanetModel model,int lake) {
        double fall=SodaLakes.of(model).recession(lake),top=fall-SodaShore.STAND_WANDER-.3;
        if(top<MARGIN_RISE) return new double[0];
        int count=1+(int)Math.floor((fall-3)/2.5);
        long seed=Noise.mix(model.seed^SALT^lake*0x9E3779B97F4A7C15L);
        double[] gaps=new double[count];double sum=0;
        for(int i=0;i<count;i++) {gaps[i]=.45+Noise.unit(seed^(i+1)*0xD6E8FEB86659FD93L);sum+=gaps[i];}
        // The highest stand is the high stand itself; the others fall below it by the gaps, closer together low down,
        // where the lake's most recent and best-kept stands are, and the lowest keeps a gap of its own above the wet margin.
        double[] stands=new double[count];double cumulative=0;
        for(int i=0;i<count;i++) {cumulative+=gaps[i];stands[i]=MARGIN_RISE+(top-MARGIN_RISE)*Math.pow(cumulative/sum,1.4);}
        return stands;
    }

    /** The shore floor at a column of a soda lake's shore band. Reads four neighbouring columns for the slope. */
    public static Floor floor(PlanetModel model,SodaShore.Place place,int x,int z) {
        long seed=model.seed^SALT;
        if(place.above()<MARGIN_RISE&&place.distance()<MARGIN_WIDTH+3*(.5+.5*Noise.value(seed^0x3AL,x/19.,0,z/19.))) return Floor.WET_MARGIN;
        double[] stands=stands(model,place.lake());
        if(stands.length==0) return Floor.LAKEBED;
        double slope=Math.max(FLATTEST,slope(model,x,z));
        double above=place.above()+WARP*Noise.value(seed^0x1FL,x/29.,0,z/29.);
        boolean hot=SodaLakes.of(model).hot(place.lake());
        for(int i=0;i<stands.length;i++) {
            long line=seed^(i+1)*0x9E3779B97F4A7C15L;
            // Each line thins and swells along its length and breaks where a gully or a slump took it, in fields of its
            // own, so the lines of one shore neither break together nor run as parallel tramlines. A break fades over a
            // few blocks rather than stopping: value noise sits mostly within +-.35, so about a third of every line is
            // broken or thinning.
            double width=LINE*(.45+.55*Noise.clamp(.5+.8*Noise.value(line^0x2FL,x/11.,0,z/11.),0,1))
                    *Noise.smooth(Noise.clamp((Noise.value(line^0x4FL,x/23.,0,z/23.)+.12)/.22,0,1));
            // The offset from the stand in height, held to a line a block or two across the ground on a gentle shore and to
            // under a block in height on a steep one, whichever is the narrower.
            double rise=above-stands[i],half=Math.min(width*slope,LINE_RISE);
            if(Math.abs(rise)<half) return Floor.STRANDLINE;
            double bench=BENCH*(.5+.5*Noise.clamp(.5+Noise.value(line^0x5FL,x/17.,0,z/17.),0,1))*(.4+.6*width/LINE);
            double benchRise=Math.min((width+bench)*slope,half+BENCH_RISE);
            if(rise<0&&-rise<benchRise) {
                // Blotches, thickest right under the line where the brine wicked up most, and more of them on a hot lake.
                double patch=Noise.value(line^0x6FL,x/5.,0,z/5.)+.25*(1+rise/benchRise);
                if(patch>(hot?.02:.2)) return Floor.BENCH;
            }
        }
        return Floor.LAKEBED;
    }
    /** The plant on a column of shore with this floor, or NONE. */
    public static Plant plant(PlanetModel model,SodaShore.Place place,Floor floor,int x,int z) {
        if(floor!=Floor.LAKEBED) return Plant.NONE;
        double dry=dryness(place);
        double clump=.5+.5*Noise.value(model.seed^SALT^0x7FL,x/9.,0,z/9.);
        double chance=PLANT_MAX*dry*dry*(.25+1.5*clump*clump);
        if(SubBiomes.roll(model.seed,x,z,SALT^0x8FL)>=chance) return Plant.NONE;
        return SubBiomes.roll(model.seed,x,z,SALT^0x9FL)<.7-.45*dry?Plant.DEAD_BUSH:Plant.SHORT_DRY_GRASS;
    }
    /** R230. Where a hot soda lake's brine is deep enough to stand stratified: below this depth, in blocks, give or take
     *  {@link #DRIFT_WANDER} where the boundary rides up and down round the basin. The shelf is at most four deep and its
     *  hummocks a block or so more, so salt never lies on the shelf; the drift begins over the drop into the basin. */
    public static final double DRIFT_DEPTH=10,DRIFT_WANDER=2.5;
    /** Blocks below {@link #DRIFT_DEPTH} over which a drift builds to about two thirds of its fullest. */
    static final double DRIFT_SCALE=16;
    /** The thickest drift, in salt pile layers (eight to a block): a block and a half on the deepest floor. */
    public static final int DRIFT_MAX=12;
    /** Slope, blocks per block, on which settled salt starts to slide, and the slope that holds none. */
    static final double DRIFT_HOLD=.35,DRIFT_SHED=.9;
    /** How far either side the bed is read for its slope and for whether it is a hollow or a rise, in blocks. */
    static final int DRIFT_REACH=4;

    /** R230. The salt drift on a column's bed, in salt pile layers, or 0: only in a hot soda lake ({@link SodaLakes#hot}),
     *  never a cool one, and only on the deep bed.
     *
     *  Why deep. A hot soda lake's brine is the most concentrated in the planet's lakes, and concentrated brine is dense:
     *  it sinks and pools in the basin under the lighter water above, the way the Dead Sea's did before it overturned, and
     *  there it is saturated and salt crystallises out and settles on the floor. The Dead Sea's halite lies thickest on
     *  its deep floor for that reason. So the drift starts below a depth ({@link #DRIFT_DEPTH}), the top of that dense
     *  layer, which wanders a little round the basin, and thickens the further the bed lies below it: the deepest water
     *  is the most concentrated and has been dropping salt the longest.
     *
     *  Why it follows the bed. Settled salt is loose, so it creeps off slopes and gathers in the hollows, like snow that
     *  fell with no wind: a drift thins where the bed steepens and is absent where it falls faster than
     *  {@link #DRIFT_SHED}, lies deeper in a hollow of the floor and thinner over a rise, swells and thins over a few dozen blocks and varies a
     *  layer or so over a few where crystals settled unevenly: one size of variation alone mottled a flat deep floor into
     *  blotches all of a size in the render. No ring at a radius, no field on a spacing: every term is the bed's own
     *  depth, slope and shape, and a noise at feature sizes that tile nothing. Shallow hot lakes, whose water mixes to the
     *  bottom and never stratifies, hold none. Reads four columns of the bed besides this one, and only in a hot lake. */
    /** What lies on a soda lake's bed at a column besides its sediment and drift: a spring vent, or bones. */
    public enum Bed {NONE,VENT,BONE}
    /** R229 and R230. The bare bed's own dressing, under at least two blocks of the lake's own water. VENT where a spring
     *  breaks through with no tower ({@link TufaTowers#bedVent}). BONE, a few and only a few: the animals that die in
     *  the water and lie on the bottom, which Lake Natron is known for turning to stone. Rare in every soda lake, three
     *  times as common in a hot one, whose water is caustic enough to preserve them, and more in the deeper water where
     *  nothing disturbs them. {@code towers} is one per chunk, passed in so a column does not build one. */
    public static Bed bed(PlanetModel model,TufaTowers towers,PlanetModel.Sample s,int x,int z) {
        if(!Double.isFinite(s.water())||s.water()-s.height()<2) return Bed.NONE;
        var soda=SodaLakes.of(model);
        if(!soda.water(s,x,z)) return Bed.NONE;
        double roll=SubBiomes.roll(model.seed^SALT,x,z,0xBED5L);
        if(towers.bedVent(x,z,roll)) return Bed.VENT;
        double bones=(soda.hot(soda.lake(s,x,z))?BONES_HOT:BONES_COOL)*Math.min(1,(s.water()-s.height())/12);
        return SubBiomes.roll(model.seed^SALT,x,z,0xB0E5L)<bones?Bed.BONE:Bed.NONE;
    }
    static final double BONES_COOL=.0004,BONES_HOT=.0012;
    public static int drift(PlanetModel model,PlanetModel.Sample s,int x,int z) {
        if(!Double.isFinite(s.water())||s.water()-s.height()<DRIFT_DEPTH-DRIFT_WANDER) return 0;
        var soda=SodaLakes.of(model);
        if(!soda.water(s,x,z)||!soda.hot(soda.lake(s,x,z))) return 0;
        long seed=model.seed^SALT^0xD41F7L;
        double below=s.water()-s.height()-(DRIFT_DEPTH+DRIFT_WANDER*Noise.value(seed^0x1L,x/43.,0,z/43.));
        if(below<=0) return 0;
        double east=model.column(x+DRIFT_REACH,z).height(),west=model.column(x-DRIFT_REACH,z).height();
        double south=model.column(x,z+DRIFT_REACH).height(),north=model.column(x,z-DRIFT_REACH).height();
        double slope=Math.hypot(east-west,south-north)/(2*DRIFT_REACH),hollow=(east+west+south+north)/4-s.height();
        double hold=Noise.clamp((DRIFT_SHED-slope)/(DRIFT_SHED-DRIFT_HOLD),0,1);
        double thick=DRIFT_MAX*(1-Math.exp(-below/DRIFT_SCALE))*hold
                +(.9*Noise.clamp(hollow,-3,3)+1.6*Noise.value(seed^0x4L,x/31.,0,z/31.)+.9*Noise.value(seed^0x2L,x/9.,0,z/9.)
                        +.3*Noise.value(seed^0x3L,x/3.7,0,z/3.7))*hold;
        return Math.clamp((int)Math.floor(thick),0,DRIFT_MAX);
    }

    /** How long a column of shore has been dry, 0 at the wet margin to 1 at the band's outer or upper edge: the further
     *  from the water or the higher above it, the longer ago the lake left it. */
    public static double dryness(SodaShore.Place place) {
        return Noise.clamp(Math.max((place.distance()-MARGIN_WIDTH)/Math.max(1,place.width()-MARGIN_WIDTH),
                (place.above()-MARGIN_RISE)/Math.max(1,place.stand()-MARGIN_RISE)),0,1);
    }
    /** The ground's slope at a column, blocks of height per block across, from the model surface either side. */
    static double slope(PlanetModel model,int x,int z) {
        double dx=model.column(x+1,z).height()-model.column(x-1,z).height(),dz=model.column(x,z+1).height()-model.column(x,z-1).height();
        return Math.hypot(dx,dz)*.5;
    }
}
