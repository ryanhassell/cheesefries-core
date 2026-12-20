package org.realisticworldgen.planet;

import java.util.Collections;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;

/** R388. Lomas: the fog oases of the Peruvian and Namib coasts. Hills that are bare desert everywhere else on them and
 *  turn green in a BAND at exactly the height the fog reaches, with bare rock above the band and bare desert below it,
 *  watered by nothing but the fog that rolls in off the cold upwelling water.
 *
 *  THIS IS R387's DESERT, and the pair is the point. A lomas is not a wet place beside a dry one; it is one strip of a
 *  hyperarid coast where a fog bank happens to touch the ground, and it exists only because the coast is hyperarid --
 *  if it rained here the whole hillside would be green and there would be no band. So the first clause of this rule is
 *  {@link Hyperarid#strength}, the desert's own cause read at the column, and a player walking inland out of the green
 *  walks straight into ground where nothing grows at all, because that ground is the thing this one is made of.
 *
 *  THE FOG IS ALREADY BUILT and nothing here invents a second one. The atmosphere lane's coast fog (R377, in
 *  {@code WaterAir}) decides, per column, whether the bank lies there, and it decides it with the numbers in
 *  {@link CoastalFog}: the bank comes in at dusk on a cool coast, it lies on ground standing between the waterline and
 *  {@link CoastalFog#RISE} metres over the sea, it is {@link CoastalFog#DEPTH} blocks deep on the ground it reaches, and
 *  it comes ashore where there is open water within {@link CoastalFog#LOOK} metres to windward. Those constants now
 *  live in one place and both lanes read them, so the band's ceiling IS the fog's ceiling by construction: move
 *  {@link CoastalFog#RISE} and the green moves with it.
 *
 *  THE BAND, then, is four statements and not one:
 *  <ul>
 *  <li>ITS CEILING is the fog's: {@code sea + RISE}, faded over the bank's own {@link CoastalFog#DEPTH} and heaving down
 *      into that depth, because the top of a fog bank is a rolling layer and not a line. Over it the air is above the inversion,
 *      dry and bright, and the hill is bare rock -- which is the clause {@link #head} then INSISTS on: there must be
 *      ground within reach that stands over the fog, or this is a summit in cloud and not a band on a hillside.</li>
 *  <li>ITS FLOOR is the INTERCEPTION. Fog does not water ground by lying over it; it waters ground that combs it, and
 *      what combs a fog bank is a slope driving it up. So the band needs the ground to be CLIMBING
 *      ({@link #RISE_LOW} to {@link #RISE_FULL} of gradient, {@link PlanetModel#surfaceSlope}), and the flat coastal
 *      plain under the same bank takes nothing and stays the desert it is. This is why the green is a band on the
 *      scarp with bare desert below it, and it is the one clause that is a physical statement rather than a height.</li>
 *  <li>ITS REACH is the fog's: the bank must be able to GET here, which means unbroken ground under the inversion
 *      between this column and open water ({@link #reaches}). A ridge standing over {@link CoastalFog#RISE} between
 *      here and the sea stops the bank, exactly as the client's rule says it pours over the FIRST ridge it meets and
 *      no further; the march steps {@link CoastalFog#LOOK} metres at a time, which is the client's own look.</li>
 *  <li>ITS WATER is the cold upwelling sea. {@link Hyperarid#ashore}, the rising water carried onto the land and
 *      normalised against this planet's own coasts, past {@link #LIFT_LOW}: no upwelling, no cold water, no fog bank,
 *      no lomas. This is the clause that puts the oases on one coast of an ocean and not on the other.</li>
 *  </ul>
 *  Multiplied, with the edge broken by a field that multiplies the product, so no factor that is zero is ever lifted
 *  and the band's upper and lower contours interfinger rather than following a level line (R168).
 *
 *  Never the beach: the band starts over {@link Shores#BERM}, so R227's shore keeps the ground the waves work, and a
 *  lomas is a hillside above it. Never a wetland, a channel or standing water, none of which exist on this coast
 *  anyway.
 *
 *  WHAT GROWS is {@link LomasStands}, and it is the other half of the requirement: the tillandsias, which have no
 *  roots at all and lie on bare sand drinking the fog, and the herb flush on the thin soil the densest stands have
 *  made under themselves. Built once per planet and held beside it, as {@link Paramos} is. */
public final class Lomas {
    /** The hyperarid coast's own potential ({@link Hyperarid#strength}) at which a lomas can stand at all, and at which
     *  that clause is whole. It opens over {@link Hyperarid#CLAIM}, the line the desert claims its own ground at, and
     *  that is the requirement rather than a tuning choice: R388 says the band must be THE ONLY GREEN IN SIGHT, and the
     *  only way a band of grass is the only green in sight is if the country round it is R387's ground, where nothing
     *  grows because the surface pass has taken the soil away.
     *
     *  The first pass opened this at .16, on the reasoning that the band lives on the seaward edge of the desert where
     *  the cause is coming on. The plan render of the first site it found is what refused it: a green sheet filling
     *  two thirds of a 256-block window, because the ground round the band was ordinary soil-bearing coast with grass
     *  on it, and the band was a slightly greener part of a green hillside. The transect agreed -- moisture rose from
     *  .21 at the band to .39 a few hundred blocks inland, which is a dry coast and not an Atacama. */
    public static final double DESERT_LOW=.36,DESERT_FULL=.60;
    /** Rising water off this coast, as a share of {@link KelpForests#upwellingScale}, at which the fog has an engine and
     *  at which the clause is whole. Stricter than {@link Hyperarid#LIFT_LOW}, because the desert only needs the coast
     *  to be cool and the fog needs it to be cold. */
    public static final double LIFT_LOW=.18,LIFT_FULL=.55;
    /** The gradient at which a hillside starts to comb the fog out of the air, and at which it fully does: rise over
     *  run, so .30 is about seventeen degrees. Under {@link #RISE_LOW} the ground is the coastal plain and the bank
     *  drifts over it without wetting it. */
    public static final double RISE_LOW=.07,RISE_FULL=.30;
    /** Metres of ground that must stand OVER the fog's ceiling within {@link #HEAD_REACH} blocks, and the span to
     *  whole: without it the fog is not a band on a hillside, it is a cap on a low island, and R388 asks for a band
     *  with bare rock above it. */
    public static final double HEAD_LOW=6,HEAD_FULL=40;
    public static final int HEAD_REACH=96;
    /** Habitat at which the band is GREEN rather than grey -- the line its density is measured from -- and at which its
     *  stand is at its densest. */
    public static final double LOMAS=.24,DENSE=.60;
    /** Habitat from which the tillandsias begin, and at which the BIOME claims a column: the grey fringe of rootless
     *  plants on bare ground round the green, which is what the edge of a real lomas is.
     *
     *  The biome's edge is here and not at {@link #LOMAS} because R387 says nothing lives on its ground. Claimed at the
     *  green line, the fringe fell to the hyperarid desert and its tillandsias were plants lying on dead ground; the
     *  lomas owns its own grey edge now, and the desert begins where the last tillandsia is. */
    public static final double FRINGE=.11;
    /** Blocks the coarse fields are read off a column, at most. */
    public static final double WARP=18;
    /** How many of the bank's own depths its rolling top may dip into it: the band's upper edge is read against that. */
    public static final double HEAVE=2.2;
    /** How far the march to the sea may go before the bank is held to have run out: {@link #MARCH} steps of
     *  {@link CoastalFog#LOOK} metres, each of which is one of the client's own looks to windward. Sixteen rays, so a
     *  column is asked whether the water is anywhere it could come from rather than in one direction. */
    public static final int MARCH=24,RAYS=16;

    private final PlanetModel model;
    private final PlanetGrid grid;
    private final Hyperarid desert;
    private final long seed;
    private final int sea;
    /** Per cell, whether a lomas could stand anywhere near it: the cheap gate the sampler-free claim opens with. */
    private final boolean[] near;
    private final String census;
    private final int cells;

    public static Lomas of(PlanetModel planet) {
        var built=planet.derived(Lomas.class);
        if(built!=null) return built;
        return planet.deriveOnce(Lomas.class,()->new Lomas(planet));
    }

    Lomas(PlanetModel model) {
        this.model=model;grid=model.grid;seed=model.seed;sea=model.config.seaLevel();
        // Construction only reads the desert's completed fields. Its claim consults Lomas
        // at query time, so calling that claim here would create a construction cycle.
        desert=Hyperarid.of(model);
        int count=grid.count;
        near=new boolean[count];
        int coastal=0,lifted=0,banded=0;
        var possible=new boolean[count];
        for(int i=0;i<count;i++) {
            // The cheap coarse gate: a cell whose own ground can hold the fog's band, on a coast the desert reaches,
            // with water rising off it. Everything finer is asked per column.
            if(desert.cellPotential(i)<=0&&!desert.nearCell(i)) continue;
            coastal++;
            if(desert.rising(i)<LIFT_LOW) continue;
            lifted++;
            // The cell's own ground has to come near the band: a cell whose whole 3x3 stands far over the fog carries
            // none of it. Read on the coarse height, with the cell's relief as the margin, because the sampler's
            // column can stand well off its cell's mean.
            float low=Float.MAX_VALUE;
            for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) low=Math.min(low,model.height(grid.neighbor(i,dx,dz)));
            if(low>sea+CoastalFog.RISE+model.relief(i)) continue;
            banded++;possible[i]=true;
        }
        for(int i=0;i<count;i++) if(possible[i]) for(int dz=-2;dz<=2;dz++) for(int dx=-2;dx<=2;dx++) near[grid.neighbor(i,dx,dz)]=true;
        cells=banded;
        census=String.format(Locale.ROOT,
                "%d cells whose ground reaches the fog's band from %d on or beside the hyperarid coast, "
                        +"%d with cold water rising off them",banded,coastal,lifted);
    }

    public String census() {return census;}
    /** Coarse cells whose ground reaches the fog's band on a cold upwelling hyperarid coast. */
    public int bandCells() {return cells;}
    public boolean nearCell(int cell) {return near[cell];}
    /** The rising water at a coarse cell, as {@link Hyperarid#ashore} carried it. */
    public double rising(int cell) {return desert.rising(cell);}

    /** Whether a column is ground a lomas could stand on at all: the cheap gates, before any field is read. Over the
     *  berm, so R227's shore keeps the strip the waves work; under the fog's ceiling plus its own depth, which is the
     *  highest the bank ever reaches; dry, off channels and wetlands. */
    public boolean candidate(PlanetModel.Sample s) {
        return s.height()>sea+Shores.BERM&&s.height()<=sea+CoastalFog.RISE+CoastalFog.DEPTH
                &&!Double.isFinite(s.water())&&s.channelDistance()>=1.5&&s.wetland()<Wetlands.BIOME_BAR;
    }

    /** The factors at a column, read once. {@code head} is the metres of ground standing over the fog's ceiling within
     *  {@link #HEAD_REACH}; {@code under} is the metres this column stands under that ceiling. */
    public record Factors(double desert,double rising,double band,double intercept,double reach,double head,double under) {
        public double product() {return desert*rising*band*intercept*reach*head;}
    }
    public static final Factors NONE=new Factors(0,0,0,0,0,0,0);

    public Factors factors(PlanetModel.Sample s,int blockX,int blockZ) {
        if(!candidate(s)) return NONE;
        var p=warped(blockX,blockZ);
        if(!near[grid.index(p.face(),(int)Math.floor((p.u()+1)*.5*grid.n-.5),(int)Math.floor((p.v()+1)*.5*grid.n-.5))]) return NONE;
        double dry=ramp(desert.strength(blockX,blockZ),DESERT_LOW,DESERT_FULL);
        if(dry<=0) return NONE;
        double rising=ramp(desert.rising(p),LIFT_LOW,LIFT_FULL);
        if(rising<=0) return NONE;
        // The ceiling, which is the fog's own: whole under it and gone over the bank's depth, so the band's top edge is
        // the top of the layer rather than a level line drawn through it.
        double under=sea+CoastalFog.RISE-s.height();
        // The top of a fog bank is not a level line: the inversion it lies under heaves, and the bank's upper surface
        // rolls within its own depth. The oblique render of the first band showed its top edge as a clean contour
        // across two thirds of a hillside, which is a level drawn through a slope (R168). So the edge is read against
        // a ceiling that wanders DOWN into the bank by up to {@link #HEAVE} of its own depth -- never over the fog's
        // RISE, so the band is still wholly inside the layer the atmosphere lane draws. At one depth the plan still
        // showed the contact against the pavement as a line a hundred and fifty blocks long on a uniform scarp.
        double heave=.5+.5*(.62*field(0x10A5021L,blockX,blockZ,64,.47)+.38*field(0x10A5022L,blockX,blockZ,19,1.91));
        double band=ramp(under-HEAVE*CoastalFog.DEPTH*Noise.clamp(heave,0,1),-CoastalFog.DEPTH,0);
        if(band<=0) return NONE;
        double intercept=ramp(model.surfaceSlope(blockX,blockZ),RISE_LOW,RISE_FULL);
        if(intercept<=0) return NONE;
        double head=ramp(head(blockX,blockZ),HEAD_LOW,HEAD_FULL);
        if(head<=0) return NONE;
        double reach=reaches(blockX,blockZ,s)?1:0;
        return new Factors(dry,rising,band,intercept,reach,head,under);
    }

    /** How high the ground within {@link #HEAD_REACH} stands OVER the fog's ceiling, in metres: the bare rock the band
     *  has to have above it. Eight bearings at two ranges, which is enough to find the hill this column is on the side
     *  of without walking a disc of columns. */
    public double head(int blockX,int blockZ) {
        double top=sea+CoastalFog.RISE,best=0;
        for(int k=0;k<8;k++) {
            double a=k*Math.PI/4,dx=Math.cos(a),dz=Math.sin(a);
            for(int r=HEAD_REACH/2;r<=HEAD_REACH;r+=HEAD_REACH/2) {
                double h=model.column((int)Math.round(blockX+dx*r),(int)Math.round(blockZ+dz*r)).height();
                best=Math.max(best,h-top);
            }
        }
        return best;
    }

    /** Whether the bank can reach this column: whether there is a way from here to open water along which the ground
     *  never rises over the fog's ceiling. A fog bank is a layer under an inversion flowing inland off the sea, so a
     *  ridge standing out of it is a wall to it -- which is what the client's rule means when it says the bank pours
     *  over the FIRST ridge it meets. Sixteen rays, each stepping {@link CoastalFog#LOOK} metres, which is the client's
     *  own look to windward, up to {@link #MARCH} steps; a ray that meets ground over the ceiling is abandoned and a
     *  ray that meets water has found the sea. */
    public boolean reaches(int blockX,int blockZ,PlanetModel.Sample s) {
        double ceiling=sea+CoastalFog.RISE+CoastalFog.DEPTH;
        for(int k=0;k<RAYS;k++) {
            double a=k*2*Math.PI/RAYS,dx=Math.cos(a),dz=Math.sin(a);
            for(int step=1;step<=MARCH;step++) {
                int r=step*CoastalFog.LOOK;
                var at=model.column((int)Math.round(blockX+dx*r),(int)Math.round(blockZ+dz*r));
                // The SEA, as R227's shore reads it: water at the sea's own level off every channel, so a river mouth or a
                // flooded hollow is not the open water a bank comes in over.
                if(Shores.sea(at,sea)) return true;
                if(at.height()>ceiling) break;
            }
        }
        return false;
    }

    /** How strongly a column is lomas, 0 to 1: the cause, with its edge broken by a field that multiplies it. The two
     *  evaporite claims whose own band lies under this one -- R229's salt flat and R204's sabkha -- are refused here
     *  and not merely ordered around, so a column is one or the other or neither whichever rule is asked first. They
     *  are asked LAST, after the cause has already given nothing almost everywhere, because each walks a planet's worth
     *  of pans. */
    public double habitat(PlanetModel.Sample s,int blockX,int blockZ) {
        double cause=factors(s,blockX,blockZ).product();
        if(cause<=0) return 0;
        if(SubBiomes.saltFlat(model,s,blockX,blockZ)||SubBiomes.sabkha(model,s,blockX,blockZ)) return 0;
        return Math.min(1,cause*edge(blockX,blockZ));
    }
    public double habitat(int blockX,int blockZ) {return habitat(model.column(blockX,blockZ),blockX,blockZ);}
    double edge(int blockX,int blockZ) {
        return 1+.36*field(0x10A5011L,blockX,blockZ,49,.83)+.17*field(0x10A5012L,blockX,blockZ,14,2.37);
    }
    /** Whether a column is lomas, its grey fringe included: the biome source's claim, the desert's refusal and the
     *  census's band. */
    public boolean lomas(PlanetModel.Sample s,int blockX,int blockZ) {return habitat(s,blockX,blockZ)>=FRINGE;}
    public boolean lomas(int blockX,int blockZ) {return lomas(model.column(blockX,blockZ),blockX,blockZ);}
    /** How dense the stand at a column is, 0..1, from the biome's line to {@link #DENSE}. */
    public static double density(double habitat) {return Noise.clamp((habitat-LOMAS)/(DENSE-LOMAS),0,1);}
    /** The biome's claim at a block: its column is lomas, and the block is no more than eight under that column's
     *  ground, so a cave beneath keeps the biome the depth parameter or a cave claim gave it, and the air a player
     *  stands in on the band -- which is the air the fog is in -- stays the lomas's. */
    public boolean claims(int blockX,int blockY,int blockZ) {
        // No band means an empty near mask. Every candidate is strictly above the berm.
        if(cells==0||blockY<=sea+Shores.BERM-8||blockY>sea+CoastalFog.RISE+24) return false;
        var s=model.column(blockX,blockZ);
        return blockY>=s.height()-8&&lomas(s,blockX,blockZ);
    }

    private CubeProjection.FacePoint warped(int blockX,int blockZ) {
        double wx=WARP*field(0x10A5001L,blockX,blockZ,71,.29),wz=WARP*field(0x10A5002L,blockX,blockZ,71,1.43);
        return grid.facePoint(blockX+wx,blockZ+wz);
    }
    public double field(long salt,double blockX,double blockZ,double scale,double angle) {
        double c=Math.cos(angle),s=Math.sin(angle);
        return Noise.value(seed^salt,(blockX*c-blockZ*s)/scale,0,(blockX*s+blockZ*c)/scale);
    }
    public PlanetModel model() {return model;}
    public Hyperarid desert() {return desert;}
    public long seed() {return seed;}
    /** The fog's ceiling in metres above the datum, for the census, the section renders and the report: the one line
     *  the band is drawn against. */
    public double fogCeiling() {return sea+CoastalFog.RISE;}
    private static double ramp(double value,double low,double full) {return Noise.smooth(Noise.clamp((value-low)/(full-low),0,1));}
}
