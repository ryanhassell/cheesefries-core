package org.realisticworldgen.planet;

import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/** R392. Fynbos: the Cape's fire shrubland. Dense, fine-leaved, wiry scrub — proteas with heads the size of a fist,
 *  ericas by the hundred species, reed-like restios that are the ground layer of the whole formation — standing on
 *  white leached sand, with more different plants on one hillside than a forest holds in a county. And it burns. A
 *  fynbos that has not burnt in forty years is a dying fynbos: the proteas are senescent, the seed in the soil is
 *  ungerminated, and the ericas have been shaded out. The cycle is the plant community.
 *
 *  THE CAUSE, every clause a field the model already has, multiplied so none can carry the biome alone:
 *  <ul>
 *  <li>WARM-TEMPERATE, not tropical and not cool: the thermal coordinate the vegetation is placed by
 *      ({@link Ecoregions#thermal}) taken at sea level, in a BAND ({@link #WARM_LOW} to {@link #WARM_FULL}, full to
 *      {@link #WARM_TOP}, gone by {@link #WARM_GONE}) that straddles the cool/warm line. A ceiling as well as a floor,
 *      because the summer-dry subtropical margin is not the tropics and a fynbos in a jungle's climate is a lie.</li>
 *  <li>MARITIME: the stored continentalness low ({@link #SEA_LOW} to {@link #SEA_FULL}, out again by {@link #SEA_GONE}).
 *      Every Mediterranean climate on Earth is a coastal strip a hundred kilometres deep, because what makes one is the
 *      sea on one side and a dry interior on the other. This is R266's own axis read the other way up: that biome is the
 *      continental interior of its band and this is the ocean margin of its own.</li>
 *  <li>WET WINTER, DRY SUMMER — the seasonality, and the clause the whole biome turns on. The model's measure of
 *      seasonal air is {@link Winds#regime}, the field the dune seas already read: negative where the wind is BIMODAL,
 *      which is to say where the year has two wind regimes in it rather than one. That is exactly what a Mediterranean
 *      climate is — the subtropical high sits over the coast all summer and nothing comes off the sea, and in winter
 *      the westerly storm track swings down over the same ground and the rain arrives in fronts. A steady wind means an
 *      unbroken year and no fire season; the clause is {@link #SWING_LOW} to {@link #SWING_FULL} on the bimodal side of
 *      {@link Winds#STEADY_LOW}, which is the same threshold {@link Dunes} builds seif dunes at, so the fynbos and the
 *      dune field agree about the wind that made them both.</li>
 *  <li>SEMI-ARID, at the edge where a forest gives out: the aridity coordinate {@link Ecoregions#aridity} — the climate
 *      half of habitability, rainfall and shelter without the ground's own aspect or burn mosaic in it — in the band
 *      between the scrub line and the forest line ({@link #DRY_LOW} through {@link #DRY_FULL} and {@link #DRY_TOP} to
 *      {@link #DRY_GONE}). Drier than this is desert scrub and wetter is forest.</li>
 *  <li>NUTRIENT-POOR SANDSTONE SOIL, and this is the clause that decides where inside the climate it actually stands:
 *      the beds the soil weathers from are quartz sand -- {@link Lithology.Unit#SANDSTONE}, its unoxidised twin
 *      {@link Lithology.Unit#GREYWACKE}, or the iron-stained {@link Lithology.Unit#RED_SANDSTONE} -- read as the SHARE
 *      of the beds within {@link #SOIL_REACH} blocks of the ground ({@link #sandShare}).
 *      Nothing weathers off quartz sandstone but quartz sand: no clay to hold a nutrient, no calcium, nothing. The Cape
 *      fynbos is on Table Mountain Sandstone and the renosterveld on the shale beside it is a different formation
 *      entirely, in the same rain, three hundred metres away. Where the same climate stands on limestone or lava here,
 *      the zoning's own woodland grows and there is no fynbos.</li>
 *  <li>DRY GROUND: land over the sea, off standing water, off every channel, out of a wetland, under the treeline.</li>
 *  </ul>
 *  The coarse fields are read at a point warped by up to {@link #WARP} blocks and the product is MULTIPLIED by a
 *  two-octave field sized in metres, so nothing a clause gives nothing is ever lifted and the outline is neither a
 *  contour of the climate nor a cell edge (R168). The rock clause is read at the block, so the fynbos stops where the
 *  sand stops -- but over the beds round the ground and not the one bed at it. The first version asked only the exposed
 *  bed, and the MEDIUM aerial showed what that does on bedded rock: every thin mudstone interbed cut a stripe of forest
 *  along the contour through the shrubland, and wherever a dipping bed met a planar hillside the edge was a straight line
 *  hundreds of blocks long (R168). A soil is not one bed; it is the regolith of the slope, and this is read as one.
 *
 *  THE FIRE MOSAIC. A fynbos landscape is not one age. It is a quilt of patches each burnt in a different year — some
 *  three years old and half bare sand, some twelve and closed, some thirty and leggy — and that quilt is the thing a
 *  player sees from a ridge. {@link #patch} tessellates the ground into fire patches sixty-odd blocks across, and
 *  {@link #stage} gives each its age class. It is a TESSELLATION and not a scatter because a fire has an edge: it burns
 *  to a firebreak and stops, and the ground on the far side of that line is a different age. The lattice is hidden
 *  under a two-octave warp in metres, so no patch boundary is a straight line or a polygon edge a player can name.
 *
 *  ONE PATCH IS ALSO THE BOUND ON A RUNNING FIRE. Lightning on a dry summer lights one patch; the burn spreads through
 *  the fuel inside it and stops at its edge, because the spread rule refuses a column of a different patch. That, and
 *  the fact that the only fuel it will touch is this biome's own plants, is why a fire here cannot run away across the
 *  planet. The running fire itself lives in the fabric layer, where blocks are; what is HERE is the geometry it is
 *  bounded by, so the decoration, the census and the renders see the same patches the fire does.
 *
 *  Pure Java and read at a column. Built once per planet from the coarse grid, nothing saved. */
public final class Fynbos {
    /** Sea-level thermal coordinate at which the country is warm enough, fully warm, still warm, and too hot. The band
     *  edges it straddles are {@code Ecoregions.bandEdge(1)} = -.13 (the boreal line) and {@code bandEdge(3)} = .40. */
    public static final double WARM_LOW=-.04,WARM_FULL=.06,WARM_TOP=.32,WARM_GONE=.44;
    /** Stored continentalness at which the ground is maritime enough, fully maritime, still maritime, and interior. The
     *  upper figures reach past the coast itself into the first ranges behind it, as the Cape's own does -- the Cederberg
     *  fynbos stands two hundred kilometres from the sea -- and they were set there from the census: at .66 and .82 the
     *  MARITIME clause was the only one missing on three thousand of MEDIUM's quartz-sandstone cells, several times more
     *  than any other clause, which is a coastal strip drawn narrower than any Mediterranean climate on Earth. */
    public static final double SEA_LOW=.28,SEA_FULL=.38,SEA_TOP=.72,SEA_GONE=.90;
    /** {@link Winds#regime} at which the year starts to have two wind regimes in it and at which it fully has: on the
     *  bimodal side, so the ramp runs DOWN from {@link #SWING_LOW} to {@link #SWING_FULL}. */
    public static final double SWING_LOW=.10,SWING_FULL=-.20;
    /** Aridity at which the country carries more than desert scrub, fully does, and at which the rain is enough for a
     *  closed forest even on this sand and the band closes. {@link Ecoregions#positionEdge} puts the desert/scrub cut at
     *  .16, scrub/savanna at .255, savanna/forest at .365 and forest/perhumid at .475, so the band runs from the scrub
     *  well INTO the forest positions -- and that is the soil clause doing its work, not a loose number. A fynbos on the
     *  Table Mountain Sandstone takes two thousand millimetres of rain a year and stays a shrubland, because on quartz
     *  sand there is nothing for a forest to live on; the afromontane forest in the same rain is on the shale. So where
     *  the climate would grow forest on good ground, this sand grows fynbos, and the census counts the forest-climate
     *  ground it refuses on other rock.
     *
     *  The first figures (.185 to .455, full .25 to .375) stopped at the savanna line and found fynbos on .027% of
     *  SMALL's land, in six tracts of a few hundred square metres; the columns that did pass sat at the wet end of that
     *  window, which is the measurement that said where the band belonged. */
    public static final double DRY_LOW=.20,DRY_FULL=.27,DRY_TOP=.46,DRY_GONE=.56;
    /** Metres under the treeline the shrubland's ceiling lies: a fynbos climbs a mountain, but the ground above a
     *  treeline is the montane series' and R254's, not this one's. */
    public static final double BELOW_TREELINE=40;
    /** Habitat at which a column is fynbos, and at which its stand is at its thickest for its age. */
    public static final double FYNBOS=.20,DENSE=.58;
    /** Blocks the coarse fields are read off a column, at most. */
    public static final double WARP=28;
    /** Blocks up and down from the ground the soil's parent beds are read over, and the step: seven beds' worth of a
     *  metre-thick sequence, which is more than any one interbed and less than a hillside. */
    public static final int SOIL_REACH=16,SOIL_STEP=4;
    /** Share of those beds that are quartz sand at which the soil is poor enough to start being fynbos ground, and at which
     *  it fully is; and how far the height the beds are read at wanders, so a bed crossing a planar slope is not a line. */
    public static final double SAND_LOW=.36,SAND_FULL=.64,SOIL_WANDER=7;

    /** How far apart the fire patches are and how far a patch's site may wander off the lattice: sixty-odd blocks
     *  across, which is a burn a player can walk round in a minute and see the whole edge of. A fynbos fire on the Cape
     *  runs to thousands of hectares; at that scale in this world a player could never see a boundary between two ages,
     *  and the mosaic is the requirement. */
    public static final int PATCH_CELL=64;
    public static final double PATCH_JITTER=.44;
    /** The warp that takes the patch lattice off its axes, in blocks, at two wavelengths. Sized in metres, so the
     *  raggedness of a burn's edge is the same on every preset. */
    public static final double PATCH_WARP=15,PATCH_WARP_FINE=5;

    /** How old a patch's stand is, which is to say how long ago it last burnt. Three, because R392 names three and
     *  because three is what a fynbos actually shows: the open flowering ground of the first few years, the closed
     *  stand of the next decade, and the leggy overgrown thicket of the decades after that. */
    public enum Stage {
        /** Two to five years after a fire: half bare sand, low, with the rootstocks that survived still visible among
         *  the seedlings that came up out of the ash, and everything in flower, because that is what fynbos does in the
         *  years it has the light. */
        YOUNG,
        /** Eight to fifteen years: closed, waist high, the proteas up and heading, the ericas at their thickest. */
        MATURE,
        /** Thirty years and more: taller, darker, leggy, with dead standing wood in it and a litter floor, and fewer
         *  kinds of plant than either of the others, because the tall ones have shaded the small ones out. */
        OVERGROWN;
        public String id() {return name().toLowerCase(java.util.Locale.ROOT);}
    }
    private static final Stage[] STAGES=Stage.values();
    /** The share of patches in each stage. Weighted the way a fire regime weights them: a fifteen-year mean return
     *  interval spends a fifth of it young, half of it mature and the rest growing over, and the overgrown share is not
     *  small because plenty of ground goes two intervals without a strike. */
    private static final double YOUNG_SHARE=.22,MATURE_SHARE=.48;

    private final PlanetModel model;
    private final PlanetGrid grid;
    private final long seed;
    private final int sea;
    /** Per coarse cell: the climate's four clauses (warm, maritime, seasonal, semi-arid) multiplied. Nothing else is
     *  stored; the rock and the ground are read per column. */
    private final float[] climate;

    /** The fynbos of a planet, built once on first use and held on the planet itself, so it is collected with it. */
    public static Fynbos of(PlanetModel planet) {
        var built=planet.derived(Fynbos.class);
        if(built!=null) return built;
        // A race can build this twice, which is wasted work and nothing worse: the answer is deterministic.
        built=new Fynbos(planet);
        return planet.derive(Fynbos.class,built);
    }
    Fynbos(PlanetModel model) {
        this.model=model;grid=model.grid;seed=model.seed;sea=model.config.seaLevel();
        climate=new float[grid.count];
        var eco=model.ecoregions();
        for(int i=0;i<grid.count;i++) {
            if(model.height(i)<=sea) continue;
            int face=grid.face(i);double u=grid.u(i),v=grid.v(i);
            double warm=band(eco.thermal(face,u,v,sea),WARM_LOW,WARM_FULL,WARM_TOP,WARM_GONE);
            if(warm<=0) continue;
            double maritime=band(model.continental(i),SEA_LOW,SEA_FULL,SEA_TOP,SEA_GONE);
            if(maritime<=0) continue;
            double swing=ramp(-Winds.regime(model,face,u,v),-SWING_LOW,-SWING_FULL);
            if(swing<=0) continue;
            double dry=band(eco.aridity(face,u,v,model.moisture(i),model.continental(i)),DRY_LOW,DRY_FULL,DRY_TOP,DRY_GONE);
            climate[i]=(float)(warm*maritime*swing*dry);
        }
    }
    static double ramp(double value,double low,double full) {return Noise.smooth(Noise.clamp((value-low)/(full-low),0,1));}
    /** A window on a coordinate: in from {@code low} to {@code full}, out from {@code top} to {@code gone}. */
    static double band(double value,double low,double full,double top,double gone) {
        return ramp(value,low,full)*(1-ramp(value,top,gone));
    }

    /** The climate's four clauses over the coarse grid, for the census and locate. */
    public float[] climateField() {return climate;}
    /** The four clauses at one coarse cell, {warm, maritime, seasonal, semi-arid}, each 0..1: for the census, which has
     *  to say which of them is short where the biome is rare. Not on the biome path. */
    public double[] clauses(int cell) {
        var eco=model.ecoregions();
        int face=grid.face(cell);double u=grid.u(cell),v=grid.v(cell);
        return new double[]{
                band(eco.thermal(face,u,v,sea),WARM_LOW,WARM_FULL,WARM_TOP,WARM_GONE),
                band(model.continental(cell),SEA_LOW,SEA_FULL,SEA_TOP,SEA_GONE),
                ramp(-Winds.regime(model,face,u,v),-SWING_LOW,-SWING_FULL),
                band(eco.aridity(face,u,v,model.moisture(cell),model.continental(cell)),DRY_LOW,DRY_FULL,DRY_TOP,DRY_GONE)};
    }

    /** Whether a unit is the leached quartz sand a fynbos stands on: the same sand whether it is oxidised, unoxidised
     *  or iron-stained, because what matters is that it is quartz and holds nothing. */
    public static boolean sand(Lithology.Unit unit) {
        return unit==Lithology.Unit.SANDSTONE||unit==Lithology.Unit.GREYWACKE||unit==Lithology.Unit.RED_SANDSTONE;
    }
    /** The rock unit exposed at the ground of a column. */
    public Lithology.Unit unit(PlanetModel.Sample s,int blockX,int blockZ) {
        return model.lithology.profile(blockX,blockZ).at(Math.floor(s.height()));
    }
    /** Share of the beds within {@link #SOIL_REACH} of the ground that are quartz sand, 0 to 1: the parent rock of the
     *  soil here. Read at a height that wanders a few blocks over a few tens, so where a bed crosses a hillside the edge
     *  of the sand bends rather than running as a straight line along the intersection of two planes. */
    public double sandShare(PlanetModel.Sample s,int blockX,int blockZ) {
        var profile=model.lithology.profile(blockX,blockZ);
        double h=Math.floor(s.height())+SOIL_WANDER*field(0xF17B041L,blockX,blockZ,37,.93);
        int n=0,sand=0;
        for(int dy=-SOIL_REACH;dy<=SOIL_REACH;dy+=SOIL_STEP) {n++;if(sand(profile.at(Math.floor(h+dy)))) sand++;}
        return (double)sand/n;
    }
    /** Whether a column is dry land a shrubland could stand on at all: the cheap gates, before any field is read. */
    public boolean candidate(PlanetModel.Sample s) {
        return s.height()>sea+1&&!Double.isFinite(s.water())&&s.channelDistance()>=1.5&&s.wetland()<Wetlands.BIOME_BAR;
    }

    /** The factors at a column, read once. */
    public record Factors(double climate,double sand,double below,double edge,Ecoregions.Region region) {
        public double product() {return climate*sand*below;}
    }
    public static final Factors NONE=new Factors(0,0,0,0,null);
    public Factors factors(PlanetModel.Sample s,int blockX,int blockZ) {
        if(!candidate(s)) return NONE;
        var p=warped(blockX,blockZ);
        double climate=Noise.clamp(grid.interpolateCubic(this.climate,p.face(),p.u(),p.v()),0,1);
        if(climate<=0) return NONE;
        // The soil's parent beds, at the block. A contact between a sandstone district and a shale one is still sharp at
        // the scale of the landscape; what the share takes away is the stripe every thin interbed used to cut.
        double sand=ramp(sandShare(s,blockX,blockZ),SAND_LOW,SAND_FULL);
        if(sand<=0) return NONE;
        var region=model.ecoregions().at(blockX,blockZ,s);
        // Only a lattice formation, and never the montane series over the treeline, a river corridor, badlands or a
        // wetland: those are placed by something other than the climate and this may not take their ground.
        if(!region.zone().lattice()) return NONE;
        // Nor the perhumid end of a band -- the swamp forest of the warm band, the old growth of the cool one. MEDIUM's
        // census found a hundred samples of warm swamp taken; on that much rain a forest closes even over sand.
        if(region.zone().pos>=Ecoregions.POSITIONS-1) return NONE;
        double below=ramp(-region.treeline(),0,BELOW_TREELINE);
        if(below<=0) return NONE;
        return new Factors(climate,sand,below,edge(blockX,blockZ),region);
    }
    /** The habitat at a column: the cause, its edge broken by a field that multiplies it. */
    public double habitat(PlanetModel.Sample s,int blockX,int blockZ) {
        var f=factors(s,blockX,blockZ);
        double cause=f.product();
        return cause<=0?0:Math.min(1,cause*f.edge());
    }
    public double habitat(int blockX,int blockZ) {return habitat(model.column(blockX,blockZ),blockX,blockZ);}
    double edge(int blockX,int blockZ) {
        return 1+.36*field(0xF17B011L,blockX,blockZ,61,.71)+.17*field(0xF17B012L,blockX,blockZ,17,2.33);
    }
    /** Whether a column is fynbos: the biome source's claim and the census's shrubland. */
    public boolean fynbos(PlanetModel.Sample s,int blockX,int blockZ) {return habitat(s,blockX,blockZ)>=FYNBOS;}
    public boolean fynbos(int blockX,int blockZ) {return fynbos(model.column(blockX,blockZ),blockX,blockZ);}
    /** How thick the stand at a column is for its age, 0..1, from the shrubland's line to {@link #DENSE}. */
    public static double density(double habitat) {return Noise.clamp((habitat-FYNBOS)/(DENSE-FYNBOS),0,1);}
    /** The biome's claim at a block: its column is fynbos, and the block is no more than eight under that column's
     *  ground, so a cave beneath keeps the biome the depth parameter or a cave claim gives it. */
    public boolean claims(int blockX,int blockY,int blockZ) {
        var s=model.column(blockX,blockZ);
        return blockY>=s.height()-8&&fynbos(s,blockX,blockZ);
    }

    // ---- The fire mosaic ----

    /** The fire patch a column belongs to: the key of the nearest jittered site, read at a point warped in metres so
     *  the boundary between two ages is a ragged curve rather than a polygon edge. Two columns answer the same key if
     *  and only if they are in the same patch, which is the whole of what a running fire needs from this. */
    public long patch(int blockX,int blockZ) {
        double wx=blockX+PATCH_WARP*field(0xF17B021L,blockX,blockZ,47,.41)+PATCH_WARP_FINE*field(0xF17B023L,blockX,blockZ,13,1.87);
        double wz=blockZ+PATCH_WARP*field(0xF17B022L,blockX,blockZ,47,1.29)+PATCH_WARP_FINE*field(0xF17B024L,blockX,blockZ,13,2.71);
        int baseX=(int)Math.floor(wx/PATCH_CELL),baseZ=(int)Math.floor(wz/PATCH_CELL);
        long best=0;double nearest=Double.MAX_VALUE;
        for(int oz=-1;oz<=1;oz++) for(int ox=-1;ox<=1;ox++) {
            int cx=baseX+ox,cz=baseZ+oz;
            long key=Noise.mix(seed^0xF17B0A7CL^(long)cx*0x9E3779B97F4A7C15L^(long)cz*0xC2B2AE3D27D4EB4FL);
            double sx=(cx+.5)*PATCH_CELL+PATCH_CELL*PATCH_JITTER*(2*Noise.unit(key^1)-1);
            double sz=(cz+.5)*PATCH_CELL+PATCH_CELL*PATCH_JITTER*(2*Noise.unit(key^2)-1);
            double d=(wx-sx)*(wx-sx)+(wz-sz)*(wz-sz);
            if(d<nearest) {nearest=d;best=key;}
        }
        return best;
    }
    /** How long ago a patch last burnt, as an age class. A draw on the patch's own key and nothing the ground decides:
     *  which year the lightning found a given hillside is not a property of the hillside. */
    public static Stage stage(long patch) {
        double draw=Noise.unit(Noise.mix(patch^0x5A1EL));
        return draw<YOUNG_SHARE?Stage.YOUNG:draw<YOUNG_SHARE+MATURE_SHARE?Stage.MATURE:Stage.OVERGROWN;
    }
    /** The stage at a column: what the decoration lays there and what a player reads off the plants. */
    public Stage stage(int blockX,int blockZ) {return stage(patch(blockX,blockZ));}
    public static Stage stageOf(int ordinal) {return STAGES[Math.clamp(ordinal,0,STAGES.length-1)];}

    /** Where the leached quartz sand shows at the surface instead of the grey podzol over it, per stage. A young burn
     *  is mostly sand -- the fire took the organic layer off and nothing has covered it again, which is the pale ground
     *  a player sees between the seedlings -- and an overgrown stand has buried almost all of it under its own litter.
     *  So the ground itself is a third way to read the stage, beside the plants' height and density. */
    public static final double BLEACH_YOUNG=-.06,BLEACH_MATURE=.30,BLEACH_OVERGROWN=.58;
    /** Whether the surface pass lays bleached sand rather than podzol at a fynbos column. Three octaves at the scale of a
     *  few blocks, so the sand lies in scuffed patches between the plants and not as one contour.
     *
     *  The first figures laid a young burn almost wholly as sand, which on the eye-level render read as a beach with a
     *  few plants on it, and with two octaves the patches had straight parallelogram sides a block or two long -- the
     *  lattice of the coarser octave showing through. The young bar came up, and a third octave at a block and a bit
     *  breaks the edges. */
    public boolean bleached(int blockX,int blockZ) {
        double bar=switch(stage(blockX,blockZ)) {case YOUNG->BLEACH_YOUNG;case MATURE->BLEACH_MATURE;case OVERGROWN->BLEACH_OVERGROWN;};
        return .56*field(0xF17B2A1L,blockX,blockZ,7.5,.57)+.28*field(0xF17B2A2L,blockX,blockZ,2.6,2.03)
                +.16*field(0xF17B2A3L,blockX,blockZ,1.15,1.21)>bar;
    }

    private CubeProjection.FacePoint warped(int blockX,int blockZ) {
        double wx=WARP*field(0xF17B031L,blockX,blockZ,83,.33),wz=WARP*field(0xF17B032L,blockX,blockZ,83,1.23);
        return grid.facePoint(blockX+wx,blockZ+wz);
    }
    /** Value noise read in coordinates turned by {@code angle} radians and scaled by {@code scale} blocks, each octave
     *  on its own turn so none shares the lattice's axes or the blocks'. */
    double field(long salt,int blockX,int blockZ,double scale,double angle) {
        double c=Math.cos(angle),sn=Math.sin(angle);
        return Noise.value(seed^salt,(blockX*c-blockZ*sn)/scale,0,(blockX*sn+blockZ*c)/scale);
    }
    public PlanetModel model() {return model;}
    public long seed() {return seed;}
    public int sea() {return sea;}
}
