package org.realisticworldgen.planet;

/** R273. Quicksand: saturated fine sand or silt held loose by water pushing UP through it, so that ground which looks
 *  solid carries nothing.
 *
 *  THE CAUSE, and it is the whole of the rule. Dry sand stands because each grain rests on the ones below it. Sand with
 *  water seeping upward through it does not: the upward drag on every grain cancels the weight holding the pile
 *  together, the grains stop touching, and what is left is a suspension about as dense as thin porridge. It is not a pit,
 *  it is not a hole, and it is not deep -- it is ordinary ground with the packing taken out of it. So three clauses have
 *  to hold together, and none of them alone makes quicksand:
 *  <ul>
 *  <li>FINE LOOSE GRAIN. Sand or silt, or the fine evaporite silt of a playa floor. Gravel drains far too fast for a
 *      head to build under it, clay is cohesive and holds itself together whatever the water does, and rock, basalt and
 *      the deep ocean's ooze are not a granular pile at all. So {@link Sediment#SAND}, {@link Sediment#SILT} and
 *      {@link Sediment#EVAPORITE} and nothing else.</li>
 *  <li>FLAT. Water only rises through ground it is not running off, and a slope drains itself. Under
 *      {@link #SLOPE_GONE} of rise per block of walk, measured on the sampler's own ground rather than on a coarse
 *      relief value, because the ground a player walks is what has to be flat.</li>
 *  <li>WATER PUSHING UP. Six places on this planet where the model already says the water table stands at or above the
 *      surface, listed in {@link Host}. This clause is the landform: without it the first two are every beach in the
 *      world.</li>
 *  </ul>
 *
 *  NOT a biome. Quicksand belongs INSIDE the biomes that already exist -- a river's bar is still the river's bank, a
 *  sabkha is still a sabkha -- so nothing here reaches the biome source. It is a patch of ground, laid by the
 *  decoration over whatever the surface pass put down, exactly as the sabkha's crust and the soda shore's floor are.
 *
 *  ITS OUTLINE is a warped two-octave field thresholded high, so a patch is a lobed blob with a wandering edge and no
 *  two are alike, and the field is BLENDED between a scale of {@link #SIZE_MIN} blocks and one of {@link #SIZE_MAX}
 *  over a few hundred, so a country has puddles of it in one place and sheets in another rather than one size
 *  everywhere (R168). The threshold is set high on purpose: this is a hazard and not a carpet,
 *  and the census in QuicksandReportMain is what it was set from.
 *
 *  ITS DEPTH follows the outline: one block at the ragged rim, up to {@link #MAX_DEPTH} in the middle, because a patch
 *  is a lens of disturbed ground and not a shaft. A body at the rim goes in to the knee and knows; a body in the middle
 *  goes in to the chest. The block below the deepest quicksand is the ground the surface pass laid, untouched, so
 *  nothing here can open a hole.
 *
 *  WHAT IT IS NOT. Never under water deeper than {@link #DROWN} blocks, so no patch of it is a drowning trap a player
 *  could not have seen; never on frozen ground, which is firm; never in the channel itself, which is a river and has a
 *  river's own bed. */
public final class Quicksand {
    private Quicksand() {}
    private static final long SALT=0x901C5A4DL;

    /** Why the water is rising here. Each is a field the model already carries, read at the column. */
    public enum Host {
        /** The bar of a river: the sand and silt inside a bend, at the waterline, with the river's own water table
         *  standing in it. The commonest quicksand on Earth by a long way, and the one every account of it describes. */
        BAR,
        /** A delta's lobe and the bay between two of them: fresh river sand laid in standing water, never consolidated,
         *  with the water table at the surface because the surface IS the water table. */
        DELTA,
        /** A seep: the wet margin where the water table meets the ground at the edge of a marsh, a bog or a spring's
         *  outflow. Read on the wetland strength the sampler already carries, BETWEEN the bar at which the ground
         *  begins to be waterlogged and the bar at which it stops being mineral and becomes peat -- so a seep is by
         *  construction the margin of a wetland and never its middle, which is the ground the requirement asks for. */
        SEEP,
        /** A tidal flat, and the sabkha behind it: silt and sand at the level of the sea, with the sea's own water
         *  table a hand's depth under it and rising through it twice a day. */
        TIDAL,
        /** The wet middle of a playa: the lowest ground of an arid closed basin, where what groundwater the basin has
         *  stands nearest the surface and the crust over it is thinnest. The place every salt pan in the world carries
         *  a sign about. */
        PLAYA,
        /** A flooded dune hollow: the interdune flat between a desert's dune ridges, cut down to the water table, which
         *  is the only wet ground a sand sea has. */
        HOLLOW
    }

    // --- the three clauses ---
    /** Steeper than this, the ground drains itself and no head can build under it: rise per block of walk. */
    public static final double SLOPE_GONE=.07;
    /** Deeper water than this over the patch and it is not laid at all: a body swimming over it was never walking. */
    public static final double DROWN=2;
    /** How far the column may stand above the lowest ground eight blocks around it and still be a hollow rather than a
     *  rise. Quicksand collects; it never sits on a crest. */
    public static final double RISE_GONE=1.6;

    // --- the six hosts ---
    /** A bar's band, in channel half-widths: outside the water's own column and within this of it. */
    public static final double BAR_NEAR=.9,BAR_FAR=3.2;
    /** How far the bar may stand over the river's surface, and how far under it, in blocks. */
    public static final double BAR_ABOVE=2.0,BAR_UNDER=.4;
    /** How much lobe or bay makes a delta plain, and the band round the water it is laid in, in blocks. */
    public static final double DELTA_BAR=.10,DELTA_ABOVE=3.0,DELTA_UNDER=DROWN;
    /** The seep band on the wetland strength: wet enough that the water table is at the surface, dry enough that the
     *  ground is still sand and silt rather than the peat {@link Wetlands#MATERIAL_BAR} turns it into. */
    public static final double SEEP_BAR=.15;
    /** The tidal band over the water, in blocks, and how far under it a flat may lie. */
    public static final double TIDE_ABOVE=2.5,TIDE_UNDER=DROWN;
    /** How arid the country must be for a dune hollow, and how little dune relief is left standing in one. */
    public static final double HOLLOW_ARID=.30,HOLLOW_DUNE=1.6;

    // --- the outline ---
    /** The two scales the field is drawn at, in blocks. Measured on the bare field over a 640-block square at the
     *  threshold below: patches of a median thirty-odd columns, six blocks across, with a ninetieth percentile of two
     *  hundred and a tail of sheets over a thousand -- big enough to be seen and stepped round before the host bands
     *  clip them, small enough that no host's ground becomes a floor of it. Scales of ten and under drew patches of a
     *  median four columns, which is a puddle a player walks over without noticing. */
    public static final double SIZE_MIN=16,SIZE_MAX=40;
    /** How far the blend between the two scales wanders, in blocks: a few hundred, so a river's whole reach carries
     *  one size of patch and the next valley carries another. */
    public static final double SIZE_WANDER=290;
    /** Where the field becomes a patch, and where it is fully one. Set from the census (seed 847): between a fiftieth
     *  and a twentieth of each host's own ground is quicksand -- 1.7% of it on SMALL up to 4.8% on VERY_LARGE, and
     *  under a tenth of a percent of all land on every preset -- so a player crossing a river bar or a tidal flat meets
     *  patches on it and can walk round every one of them. A hazard and not a carpet, which is the line the requirement
     *  draws. The upper bar is where the patch is at its full depth, and it is set so that the three depths come out
     *  roughly evenly: measured 334/294/299 columns one, two and three deep on VERY_LARGE. */
    public static final double OUTLINE_BAR=.50,OUTLINE_FULL=.74;
    /** The most quicksand a patch is deep, in blocks, at its middle. A body's chest, and no more. */
    public static final int MAX_DEPTH=3;
    /** How far out the surrounding ground is asked whether it is saturated too, in blocks, and how many of the four
     *  points must say yes. The four IMMEDIATE neighbours, and three of them: that cuts an isolated column (none of its
     *  four) and a one-block-wide streak (two of its four) and keeps everything wider, including the two-block strip a
     *  river bar's band often is. At two blocks out it also cut most of the bars, which is a real landform and not
     *  confetti. */
    public static final int BODY_REACH=1,BODY_HELD=3;

    /** A quicksand column: which host put it there, how far in from the patch's edge it is (0 at the rim, 1 at the
     *  middle) and how many blocks deep the loose ground goes. */
    public record Patch(Host host,double t,int depth) {}

    /** The quicksand at this column, or null where there is none. The clauses are asked in the order that refuses the
     *  most columns for the least work: the grain, the freeze, the water and the channel straight off the sample; then
     *  the outline, four noise lookups; then the ground's own form, four more columns; then the host, one or two
     *  planet-field lookups; and last the body clause, which costs four columns and four more hosts and is only ever
     *  asked of a column everything else has already accepted. */
    public static Patch at(PlanetModel model,PlanetModel.Sample s,int x,int z) {
        int sea=model.config.seaLevel();
        var bare=bare(model,s,x,z,sea);
        return bare==null||!body(model,x,z,sea)?null:bare;
    }

    /** Every clause but the body: what this column is on its own. Asked in the order that refuses the most columns for
     *  the least work -- the grain, the freeze, the water and the channel straight off the sample; then the outline,
     *  four noise lookups; then the ground's own form, four more columns; then the host, one or two planet-field
     *  lookups. {@link #body} asks this of the four columns round it, so it is separate. */
    public static Patch bare(PlanetModel model,PlanetModel.Sample s,int x,int z,int sea) {
        if(!grain(s)||Freezing.freezesMovingWater(s.temperature())) return null;
        // Never under deep water, never in the channel itself, never below the sea floor's own country.
        if(Double.isFinite(s.water())&&s.water()-s.height()>DROWN) return null;
        if(s.channelDistance()<=BAR_NEAR) return null;
        if(s.height()<sea-DROWN) return null;
        double outline=outline(model.seed^SALT,x,z);
        if(outline<=OUTLINE_BAR) return null;
        var form=form(model,x,z,s.height());
        if(form[0]>SLOPE_GONE||form[1]>RISE_GONE) return null;
        var host=host(model,s,x,z,sea);
        if(host==null) return null;
        double t=Noise.clamp((outline-OUTLINE_BAR)/(OUTLINE_FULL-OUTLINE_BAR),0,1);
        return new Patch(host,t,Math.clamp(1+(int)(t*MAX_DEPTH),1,MAX_DEPTH));
    }

    /** Whether there is a BODY of quicksand here and not one column of it: at least {@link #BODY_HELD} of the four
     *  columns {@link #BODY_REACH} blocks away must pass every clause of {@link #bare} too.
     *
     *  One square metre of loose wet sand is damp sand; it takes a body of it to swallow anything. And several of the
     *  fields this rule reads are RAGGED at the block on purpose -- the wetland strength that draws a seep's band
     *  carries a block-scale ripple, which is what keeps a marsh's edge from being a drawn contour, and the surface the
     *  slope clause measures carries the sampler's own block-scale detail -- so without this clause the intersection of
     *  a smooth blob with those fields scatters confetti rather than laying patches. Measured on LARGE before it: 1,096
     *  patches with a median area of ONE column and a ninetieth percentile of two. A single dark square metre of a
     *  different surface, repeated across a tidal flat, is noise and reads as noise (R168).
     *
     *  It costs four columns and four more of everything {@link #bare} asks, and it is only ever asked of a column
     *  that has already passed all of it -- about one column in two thousand of land. */
    public static boolean body(PlanetModel model,int x,int z,int sea) {
        int held=0;
        for(int[] step:new int[][]{{BODY_REACH,0},{-BODY_REACH,0},{0,BODY_REACH},{0,-BODY_REACH}}) {
            int nx=x+step[0],nz=z+step[1];
            if(bare(model,model.column(nx,nz),nx,nz,sea)!=null) held++;
        }
        return held>=BODY_HELD;
    }

    /** Fine loose grain: sand, silt, or a playa's fine evaporite silt. */
    public static boolean grain(PlanetModel.Sample s) {
        return s.sediment()==Sediment.SAND||s.sediment()==Sediment.SILT||s.sediment()==Sediment.EVAPORITE;
    }

    /** Which host holds the water up here, or null where none does. Ordered by SPECIFICITY first and cost second: the
     *  river bar reads straight off the sample; the delta and the tidal flat are named ground and are asked before the
     *  seep, which is a condition that a delta plain also satisfies; then the playa; and the dune hollow last, because
     *  it is the only one that evaluates a regional noise stack. */
    public static Host host(PlanetModel model,PlanetModel.Sample s,int x,int z,int sea) {
        double above=s.height()-s.riverWater();
        if(s.riverWater()>0&&s.channelDistance()<=BAR_FAR&&above<=BAR_ABOVE&&above>=-BAR_UNDER
                &&s.sediment()!=Sediment.EVAPORITE) return Host.BAR;
        // Measured against the water the column ACTUALLY stands in, and the sea only where it stands in none. A delta
        // lobe in this model is mostly a drowned plain -- measured on MEDIUM, the lobes of the first unstarved delta
        // stand about a block and a half UNDER the still water of their own bay -- and a band measured off sea level
        // missed every one of them. The global clause above has already refused anything under more than
        // {@link #DROWN} blocks of water, so this cannot reach a plain a player would swim over.
        double stand=Double.isFinite(s.water())?s.water():sea;
        double overSea=s.height()-stand;
        // A PLACE before a CONDITION. A delta plain and a tidal flat are named ground, and the seep band is the state
        // the water table happens to be in; ask the two places first, or every delta on the planet answers SEEP, since
        // a delta plain is waterlogged by construction and its wetland strength is in the seep's band almost
        // everywhere. Measured: with the seep asked first, no preset carried a single delta column.
        if(overSea<=Math.max(DELTA_ABOVE,TIDE_ABOVE)&&overSea>=-Math.max(DELTA_UNDER,TIDE_UNDER)) {
            var point=model.grid.facePoint(x,z);
            if(overSea<=DELTA_ABOVE&&overSea>=-DELTA_UNDER) {
                double gx=(point.u()+1)*model.grid.n*.5-.5,gz=(point.v()+1)*model.grid.n*.5-.5;
                var lobe=model.deltas.place(point.face(),gx,gz);
                if(lobe!=null&&Math.max(lobe.presence(),lobe.bay())>=DELTA_BAR) return Host.DELTA;
            }
            // The sabkha's own rule, so quicksand on a sabkha is on the sabkha the game actually placed; failing that,
            // a silt flat at the level of the sea, which is a tidal flat and nothing else. Sand at that level is a
            // beach the surf has sorted and packed, so the grain clause is narrowed here rather than widened.
            if(overSea<=TIDE_ABOVE&&overSea>=-TIDE_UNDER
                    &&(SubBiomes.sabkha(model,s,x,z)||s.sediment()==Sediment.SILT)) return Host.TIDAL;
        }
        if(s.wetland()>=SEEP_BAR&&s.wetland()<Wetlands.MATERIAL_BAR&&!Double.isFinite(s.water())) return Host.SEEP;
        if(SubBiomes.saltFlat(model,s,x,z)) return Host.PLAYA;
        // A dune hollow: arid country inside a dune field (whose sand the sampler has laid on this column) where the field
        // itself has left the floor between its dunes, which is what an interdune flat IS -- the dunes are absent there
        // rather than something having been cut out of it. Read off the ground WITH the sand on it.
        if(s.height()>sea+1&&(s.sediment()==Sediment.SAND||s.sand()>0)) {
            double windSlope=model.relief(model.grid.cellAt(x,z))/(2*model.config.cellWidth());
            double arid=Dunes.aridity(s.moisture(),s.temperature(),windSlope);
            if(arid>=HOLLOW_ARID) {
                var dunes=model.dunes();
                if(dunes.strength(x,z)>DesertDunes.FLOOR&&dunes.sand(x,z)<=HOLLOW_DUNE) return Host.HOLLOW;
            }
        }
        return null;
    }

    /** The ground's own form at the column, from four samples eight blocks out: the gradient in rise per block, and how
     *  far the column stands above the lowest of the four. Both from the same four lookups, because a column that
     *  passes the outline pays for them and no other column ever asks. */
    public static double[] form(PlanetModel model,int x,int z,double h) {
        double px=model.column(x+8,z).height(),mx=model.column(x-8,z).height();
        double pz=model.column(x,z+8).height(),mz=model.column(x,z-8).height();
        double slope=Math.max(Math.abs(px-mx),Math.abs(pz-mz))/16;
        double low=Math.min(Math.min(px,mx),Math.min(pz,mz));
        return new double[]{slope,h-low};
    }

    /** The patch field. Two fields at fixed scales, {@link #SIZE_MIN} and {@link #SIZE_MAX} blocks, blended by a third
     *  that wanders over {@link #SIZE_WANDER} blocks, so one country grows patches of the small field's size and the
     *  country over the hill grows the large one's, with every size between.
     *
     *  The obvious way to write that -- one field whose SCALE is read per column -- is wrong, and wrong in a way that
     *  is invisible near the origin and total far from it. Dividing the WORLD coordinate by a scale that itself varies
     *  with the world coordinate differentiates to 1/size MINUS x times the scale's own gradient over size squared, and
     *  the second term grows with x: at x of seventy thousand blocks, which is ordinary on VERY_LARGE, the field's
     *  argument advanced about seven units per block and the field WAS white noise. Measured on a 640-block square: at
     *  the origin that form drew 190 patches of a median 28 columns, and at 70,000 it drew 13,906 patches of a median
     *  ONE. Blending two fixed scales has no such term and measures the same everywhere -- 190 and 171 patches, medians
     *  28 and 21. */
    public static double outline(long seed,int x,int z) {
        return Noise.lerp(blob(seed^0x51L,x,z,SIZE_MIN),blob(seed^0x52L,x,z,SIZE_MAX),mix(seed,x,z));
    }
    /** Which of the two scales this country draws its patches at, 0 for the small and 1 for the large. */
    public static double mix(long seed,int x,int z) {
        return .5+.5*Noise.value(seed^0x512EL,x/SIZE_WANDER,0,z/SIZE_WANDER);
    }
    /** One scale of the field: a value field warped by a second one and added to a third read on the turned axes, so
     *  the contours wander and a patch is a lobed blob rather than the rounded rectangle a plain value field draws on
     *  its own lattice (R168). The sulfur flats' blob in its own salt. */
    public static double blob(long seed,int x,int z,double size) {
        double wx=x+size*.38*Noise.value(seed^0x9A1L,x/size,0,z/size),wz=z+size*.38*Noise.value(seed^0x9A2L,x/size,0,z/size);
        double u=(wx+wz)*.7071,v=(wx-wz)*.7071;
        return .75*Noise.value(seed,wx/size,0,wz/size)+.45*Noise.value(seed^0x9A3L,u/(size*.45),0,v/(size*.45));
    }

    /** Whether a body standing in quicksand this deep may sink past its chest: only where the patch is drowned anyway,
     *  which the placement rule already keeps to under {@link #DROWN} blocks of water. Read by the block. */
    public static boolean drowned(double waterOverTop) {return waterOverTop>=DROWN;}
}
