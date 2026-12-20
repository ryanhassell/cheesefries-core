package org.realisticworldgen.planet;

import java.util.*;

/** R254. The páramo: the wet tropical grassland that stands between the top of the montane forest and the snow, on the
 *  Andes of Colombia, Ecuador and Venezuela — Sumapaz, Chingaza, El Ángel — and nowhere else on Earth at any size. Mist
 *  most of the day, tussock grass to the knee, peat under it, black tarns in the hollows the ice left, and standing over
 *  all of it the frailejones: rosettes of thick white woolly leaves on stubby trunks built out of their own dead ones,
 *  a hillside of them like a crowd standing still.
 *
 *  THE CAUSE. Every clause is a field the model already holds, and they are MULTIPLIED, so no one of them can carry the
 *  biome on its own:
 *  <ul>
 *  <li>TROPICAL, twice read: the thermal coordinate at
 *      SEA LEVEL ({@link Ecoregions#thermal}) in the climate table's hot band ({@link #WARM_LOW} to
 *      {@link #WARM_FULL}), and the column's own stored temperature taken back down to the sea
 *      ({@link #SEA_WARM_LOW} to {@link #SEA_WARM_FULL}), so a coast a cold current chills holds
 *      none. A páramo is a LATITUDE before it is an altitude: the same height at forty degrees is alpine tundra, which is
 *      the montane series' own ground and stays it.</li>
 *  <li>WET. The region is not arid before any mountain touches its air ({@link PlanetModel#regionalMoisture},
 *      {@link #REGIONAL_WET_LOW} to {@link #REGIONAL_WET_FULL}), and the column's own moisture is
 *      high ({@link #WET_LOW} to {@link #WET_FULL}). This is the clause that separates a páramo from a PUNA: the dry high
 *      grassland of the Altiplano is the same latitude and the same altitude with the rain taken away, and it stays the
 *      montane meadow the zoning already gives it.</li>
 *  <li>WINDWARD, but not a band of it. Full on the windward ({@link #LIFT_LOW} to {@link #LIFT_FULL}); off the
 *      windward it keeps {@link #LEE_KEEP} of it, because a páramo caps a cordillera and
 *      runs over the crest and down the back of it; and only the rain shadow proper ({@link #LEE_GONE} to
 *      {@link #LEE_FULL}) loses it altogether, which is where a puna would be instead.</li>
 *  <li>ABOVE THE FOREST'S CEILING. The floor is {@link #head}, the line over which this model's air will
 *      not hold a closed mountain forest: the lower of the treeline and the frost line. This biome fades IN across
 *      {@link #RISE_FADE} metres over it.</li>
 *  <li>UNDER THE SNOW ({@link #RISE_MAX}, ragged, fading over {@link #RISE_TOP_FADE}). The páramo gives out where the frost
 *      becomes permanent and the ground goes to rock and snow — the superpáramo — which is the montane series' own top two
 *      steps and is left to them. The limit is lower in the hollows, where snow lies late, and higher on the spurs, which
 *      blow clear.</li>
 *  <li>ON A CORDILLERA ({@link #RELIEF_LOW} to {@link #RELIEF_FULL} of relief within the mountain's
 *      reach, {@link #relief}). A tropical knoll that pokes over a locally low treeline is
 *      not a páramo, and without this clause it would be one.</li>
 *  <li>GROUND, not a coast, a river or a marsh: over the sea, off every channel and wetland. STANDING water is the one
 *      exception and it is the requirement — a tarn IS páramo, so a lake in the biome's own hollows is claimed with it.</li>
 *  </ul>
 *  WHAT THE GROUND IS, once the biome holds ({@link #ground}): open tussock grassland, CUSHION BOG where the water cannot
 *  run off ({@link #mire} — a hollow, on gentle ground, worth more again where the planet's own drainage could not empty
 *  the cell at all), or the TARN itself, which is water the lake model already stands in the hollow and not water this
 *  class puts anywhere.</li>
 *  The coarse fields are read at a point warped by up to {@link #WARP} blocks and the product is broken along its edge by a
 *  field that MULTIPLIES it, so nothing the cause gives nothing can hold grass and the outline is neither a contour between
 *  cell centres nor the line where one factor ends (R168).
 *
 *  Pure Java and read at a column: the biome source's claim, the decoration's stand ({@link ParamoStands}), the census and
 *  the renders all ask this same question. Built once per planet from the coarse grid, nothing saved. */
public final class Paramos {
    /** Sea-level thermal coordinate at which the mountain's foot is warm enough and at which it is fully tropical: the
     *  climate table's hot band opens at .40. */
    public static final double WARM_LOW=.28,WARM_FULL=.44;
    /** Stored temperature taken back to sea level (the elevation lapse added back) at which it starts and is full. */
    public static final double SEA_WARM_LOW=.15,SEA_WARM_FULL=.30;
    /** Regional moisture (before any barrier redistributes it) at which the air is wet enough, and full. */
    public static final double REGIONAL_WET_LOW=.43,REGIONAL_WET_FULL=.53;
    /** Orographic lift at which the slope is windward enough, and full. */
    public static final double LIFT_LOW=.015,LIFT_FULL=.12;
    /** The stored temperature over which the air is frost-free: well clear of the -.45 at which the model freezes moving
     *  water ({@link Freezing#MOVING_WATER}). The column's temperature falls at {@link PlanetModel#LAPSE_PER_METRE} with
     *  height, so this is a CEILING in metres as much as a line in temperature. */
    public static final double FROST_EDGE=-.32;
    /** Metres from the reach's foot to its crest at which the ground is a mountain rather than a hill, and full: a rise a
     *  hundred metres high does not carry a páramo on its top. */
    public static final double RELIEF_LOW=140,RELIEF_FULL=230;
    /** The column's own moisture at which the air is wet enough to be páramo rather than puna, and at which it is full.
     *  The air has already rained part of itself out climbing the windward slope under it. */
    public static final double WET_LOW=.66,WET_FULL=.84;
    /** Orographic lift at which the ground is in a rain shadow outright and holds no páramo, and at which the shadow is
     *  gone. Deliberately straddling zero rather than sitting over it: a páramo is not a windward band. */
    public static final double LEE_GONE=-.14,LEE_FULL=.00;
    /** How much of its climate a páramo keeps off the windward slope ({@link #LIFT_LOW} to {@link #LIFT_FULL}): away from
     *  the windward it keeps this much, so the belt carries over the crest and down the back of a cordillera instead of
     *  stopping dead on the ridge, and only the rain shadow proper loses it. */
    public static final double LEE_KEEP=.22;
    /** Metres over the forest's ceiling ({@link #head}) at which this grassland is full. */
    public static final double RISE_FADE=8;
    /** Metres over that ceiling the grassland reaches before the snow, before its own ragged edge, and the fade across it.
     *  Sized against the mountains this model actually builds rather than against the Andes' 1,700 m: at seed 847 a
     *  tropical range's crest stands 36 to 188 m over the ceiling, so a belt of this depth caps the tropical ranges and
     *  leaves the highest ground of the highest of them to the montane snow and rock. */
    public static final double RISE_MAX=150,RISE_TOP_FADE=26;
    /** Habitat over which a column is páramo, and at which its stand is at its densest. */
    public static final double PARAMO=.22,DENSE=.62;
    /** Habitat from which the ground cover thins in toward the biome's line. */
    public static final double FRINGE=.12;
    /** Blocks the coarse fields are read off a column, at most. */
    public static final double WARP=24;
    /** Blocks either side a hollow is read over, for the ragged snow line: a corrie snow lies late in, a spur that blows clear. */
    static final int HOLLOW_REACH=14;
    /** Metres of water over a column at which the tarn is deep enough to be open water rather than the bog round its edge. */
    public static final double TARN_DEPTH=1.5;
    /** The mire. Metres the ring of ground {@link #HOLLOW_REACH} blocks out has to stand over a column before the water
     *  cannot run off it, and at which it fully cannot; the surface gradient at which it runs off whatever the shape of
     *  the ground is; how much a cell the priority flood could not empty is worth on top; and the bar the product has to
     *  pass, broken by a field that multiplies it so the mire's edge is ragged and never an offset curve round the water. */
    public static final double HOLLOW_LOW=-1.5,HOLLOW_FULL=2.5,MIRE_SLOPE=.42,MIRE_FILL=1.4,MIRE_BAR=.26;

    private final PlanetModel model;
    private final PlanetGrid grid;
    private final long seed;
    private final int sea;
    /** Per coarse cell: the climate's clauses (tropical, sea-warm, regionally wet, out of the rain shadow) multiplied; the
     *  metres the priority flood had to add before the cell could route out, which is what a hollow the ice scooped and
     *  left IS; and the lowest and highest ground within the mountain's reach. */
    private final float[] climate,fill,foot,crest;

    /** The páramos of a planet, built once on first use and held on the planet itself, so it is collected with it. */
    public static Paramos of(PlanetModel planet) {
        var built=planet.derived(Paramos.class);
        if(built!=null) return built;
        // Resolve the model-lock dependency before any other caller can wait on this build.
        planet.ecoregions();
        return planet.deriveOnce(Paramos.class,()->new Paramos(planet));
    }

    Paramos(PlanetModel model) {
        this.model=model;grid=model.grid;seed=model.seed;sea=model.config.seaLevel();
        int count=grid.count;
        climate=new float[count];fill=new float[count];foot=new float[count];crest=new float[count];
        mountainBounds(grid,model::height,foot,crest);
        var eco=model.ecoregions();
        for(int i=0;i<count;i++) {
            fill[i]=(float)PeatBogs.fill(model,i);
            if(model.height(i)<=sea) continue;
            int face=grid.face(i);double u=grid.u(i),v=grid.v(i);
            double warm=ramp(eco.thermal(face,u,v,sea),WARM_LOW,WARM_FULL);
            if(warm<=0) continue;
            double seaWarm=ramp(model.temperature(i)+Math.max(0,model.height(i)-sea)*PlanetModel.LAPSE_PER_METRE,
                    SEA_WARM_LOW,SEA_WARM_FULL);
            double wet=ramp(model.regionalMoisture(face,u,v,model.continental(i)),REGIONAL_WET_LOW,REGIONAL_WET_FULL);
            double lift=model.orographicLift(i);
            // Full on the windward; off it LEE_KEEP of it, so the belt carries over the crest.
            double wind=Math.max(ramp(lift,LIFT_LOW,LIFT_FULL),LEE_KEEP*ramp(lift,LEE_GONE,LEE_FULL));
            climate[i]=(float)(warm*seaWarm*wet*wind);
        }
    }
    /** The mountain's reach in coarse cells: a fixed fraction of the planet, so it asks the same question of every preset. */
    static int reach(PlanetGrid grid) {return Math.max(2,grid.n/40);}

    @FunctionalInterface
    interface Height {float at(int cell);}

    /** Exactly the original 9 by 9 stencil. Min and max separate by axis, so every horizontal
     *  range can serve all nine vertical offsets. Keep just one column of ranges per face. */
    static void mountainBounds(PlanetGrid grid,Height height,float[] foot,float[] crest) {
        int n=grid.n,sea=grid.config.seaLevel(),reach=reach(grid);
        boolean cube=grid.config.topology()==PlanetConfig.Topology.CUBE;
        int[] offsets=new int[9];int count=0;
        for(int d=-4;d<=4;d++) {
            int offset=d*reach/4;
            if(count==0||offsets[count-1]!=offset) offsets[count++]=offset;
        }
        float[] low=new float[n],high=new float[n];
        for(int face=0;face<grid.config.faces();face++) for(int x=0;x<n;x++) {
            for(int z=0;z<n;z++) {
                int cell=grid.index(face,x,z);
                float lo=Float.MAX_VALUE,hi=-Float.MAX_VALUE;
                for(int j=0;j<count;j++) {
                    float h=height.at(grid.neighbor(cell,offsets[j],0));
                    lo=Math.min(lo,h);hi=Math.max(hi,h);
                }
                low[z]=lo;high[z]=hi;
            }
            for(int z=0;z<n;z++) {
                int cell=grid.index(face,x,z);
                float lo=Float.MAX_VALUE,hi=-Float.MAX_VALUE;
                for(int k=0;k<count;k++) {
                    int row=z+offsets[k];
                    if(row<0||row>=n) {
                        // A folded cube edge can rotate the row, and folding twice at a corner
                        // may select a different cell. Resolve both offsets together there.
                        if(cube) {
                            for(int j=0;j<count;j++) {
                                float h=height.at(grid.neighbor(cell,offsets[j],offsets[k]));
                                lo=Math.min(lo,h);hi=Math.max(hi,h);
                            }
                            continue;
                        }
                        row=grid.z(grid.neighbor(cell,0,offsets[k]));
                    }
                    lo=Math.min(lo,low[row]);hi=Math.max(hi,high[row]);
                }
                foot[cell]=Math.max(lo,sea);crest[cell]=hi;
            }
        }
    }

    static double ramp(double value,double low,double full) {return Noise.smooth(Noise.clamp((value-low)/(full-low),0,1));}

    /** The climate's clauses over the coarse grid, for the census and for locate's gate. */
    public float[] climateField() {return climate;}
    /** Metres from the mountain's foot to its crest at a coarse cell. */
    public double relief(int cell) {return crest[cell]-foot[cell];}
    /** Where a column sits on its mountain: metres of higher ground over it within the reach, and metres it stands over the
     *  reach's foot. Read at its own warped point, apart from the biome's, so the reach's outline is not the biome's. */
    public record Relief(double above,double below) {}
    public Relief relief(PlanetModel.Sample s,int blockX,int blockZ) {
        double wx=WARP*field(0x7C10D21L,blockX,blockZ,79,.37),wz=WARP*field(0x7C10D22L,blockX,blockZ,79,1.19);
        var p=grid.facePoint(blockX+wx,blockZ+wz);
        return new Relief(grid.interpolate(crest,p.face(),p.u(),p.v())-s.height(),s.height()-grid.interpolate(foot,p.face(),p.u(),p.v()));
    }
    /** Metres a column stands under the FOREST'S CEILING: the line over which this model's air will not hold a closed
     *  mountain forest, positive below it and negative above. The lower of two, because either alone is a lie on some
     *  mountain:
     *  <ul>
     *  <li>the TREELINE the vegetation model already draws ({@link Ecoregions#treeline}, reported by a region as metres
     *      above itself);</li>
     *  <li>the FROST LINE, {@link #FROST_EDGE}. The column's temperature falls at {@link PlanetModel#LAPSE_PER_METRE} with
     *      height, so this is a height as much as a temperature -- and on a tropical mountain it is the one that binds.</li>
     *  </ul> */
    public static double head(PlanetModel.Sample s,Ecoregions.Region region) {
        return Math.min(-region.treeline(),(s.temperature()-FROST_EDGE)/PlanetModel.LAPSE_PER_METRE);
    }
    /** Metres the priority flood had to add to a cell before it could route out: zero on ground that drains, positive in a
     *  hollow the ice scooped and left, which is where a tarn stands and a cushion bog grows. */
    public double fill(int cell) {return fill[cell];}

    /** Whether a column is ground the páramo could stand on at all: the cheap gates, before any field is read. Standing
     *  water passes — a tarn is páramo, and the biome has to be able to name its own water — but a channel does not. */
    public boolean candidate(PlanetModel.Sample s) {
        return s.height()>sea+2&&s.channelDistance()>=1.5&&s.wetland()<Wetlands.BIOME_BAR
                &&!(Double.isFinite(s.riverWater())&&s.riverWater()>s.height());
    }
    /** The factors at a column, read once, with {@code rise}, the metres it stands OVER the forest's ceiling, and the
     *  region whose treeline that ceiling was read through. */
    public record Factors(double climate,double wet,double mountain,double bottom,double top,double rise,Ecoregions.Region region) {
        public double product() {return climate*wet*mountain*bottom*top;}
    }
    public static final Factors NONE=new Factors(0,0,0,0,0,0,null);
    public Factors factors(PlanetModel.Sample s,int blockX,int blockZ) {
        if(!candidate(s)) return NONE;
        // R381. A tepui's cap is not a páramo: it is bare quartzite with its own plants on it.
        if(model.tepuis.place(blockX,blockZ).band()!=Tepuis.Band.NONE) return NONE;
        var p=warped(blockX,blockZ);
        double climate=Noise.clamp(grid.interpolateCubic(this.climate,p.face(),p.u(),p.v()),0,1);
        if(climate<=0) return NONE;
        double wet=ramp(s.moisture(),WET_LOW,WET_FULL);
        if(wet<=0) return NONE;
        var reach=relief(s,blockX,blockZ);
        double mountain=ramp(reach.above()+reach.below(),RELIEF_LOW,RELIEF_FULL);
        if(mountain<=0) return NONE;
        var region=model.ecoregions().at(blockX,blockZ,s);
        // A corridor, a badland or a wetland keeps its own ground here: what a páramo
        // replaces is the country the climate grows, whether the zoning has called it forest or already called it montane.
        if(region.zone()==Ecoregions.Zone.RIPARIAN||region.zone()==Ecoregions.Zone.BADLANDS
                ||region.zone().band==Ecoregions.WETLAND) return NONE;
        // Metres over the forest's ceiling.
        double rise=-head(s,region);
        double bottom=ramp(rise,0,RISE_FADE);
        if(bottom<=0) return NONE;
        // The snow line, ragged at two wavelengths and lower in the hollows, where snow lies late, than on the spurs, which
        // blow clear. Without the noise this would be a contour drawn round every mountain at one height, which is the
        // machine-made edge R168 forbids.
        double around=(model.column(blockX+HOLLOW_REACH,blockZ).height()+model.column(blockX-HOLLOW_REACH,blockZ).height()
                +model.column(blockX,blockZ+HOLLOW_REACH).height()+model.column(blockX,blockZ-HOLLOW_REACH).height())/4;
        double ceiling=RISE_MAX+34*field(0x9A12001L,blockX,blockZ,760,.29)+15*field(0x9A12002L,blockX,blockZ,205,1.61)
                +Noise.clamp((s.height()-around)*1.5,-30,26);
        double top=ramp(ceiling-rise,0,RISE_TOP_FADE);
        if(top<=0) return NONE;
        return new Factors(climate,wet,mountain,bottom,top,rise,region);
    }
    /** The habitat at a column: the cause, its edge broken by a field that multiplies it. */
    public double habitat(PlanetModel.Sample s,int blockX,int blockZ) {
        var f=factors(s,blockX,blockZ);
        double cause=f.product();
        return cause<=0?0:Math.min(1,cause*edge(blockX,blockZ));
    }
    public double habitat(int blockX,int blockZ) {return habitat(model.column(blockX,blockZ),blockX,blockZ);}
    double edge(int blockX,int blockZ) {
        return 1+.34*field(0x9A12011L,blockX,blockZ,61,.83)+.16*field(0x9A12012L,blockX,blockZ,17,2.07);
    }
    /** Whether a column is páramo: the biome source's claim, the census's ground. */
    public boolean paramo(PlanetModel.Sample s,int blockX,int blockZ) {return habitat(s,blockX,blockZ)>=PARAMO;}
    public boolean paramo(int blockX,int blockZ) {return paramo(model.column(blockX,blockZ),blockX,blockZ);}
    /** How dense the stand at a column is, 0..1, from the biome's line to {@link #DENSE}. */
    public static double density(double habitat) {return Noise.clamp((habitat-PARAMO)/(DENSE-PARAMO),0,1);}

    /** What the ground at a páramo column is: open grassland, the cushion bog round a hollow, or the tarn's own water.
     *  Read from the model's own drainage and its own lakes and never drawn: a tarn is water the lake model already
     *  stands here, and a bog is the rim of a hollow the priority flood had to fill before it could route out. */
    public enum Ground {GRASS,BOG,TARN}
    public Ground ground(PlanetModel.Sample s,int blockX,int blockZ) {
        double water=s.water();
        if(Double.isFinite(water)&&water>=s.height()+TARN_DEPTH) return Ground.TARN;
        // The edge of a tarn, where the water is a spit deep and the cushion grows out over it, is bog and not water.
        if(Double.isFinite(water)&&water>s.height()) return Ground.BOG;
        return mire(s,blockX,blockZ)>=MIRE_BAR?Ground.BOG:Ground.GRASS;
    }
    /** How strongly a column is mire, 0..1: a hollow the water cannot run out of, on ground gentle enough to hold it,
     *  and worth more again where the planet's own drainage could not empty the cell at all. Read at BLOCK scale as well
     *  as at cell scale, because a cushion bog is tens of metres across and a coarse cell is 64 m on the smallest preset:
     *  a mire keyed on closed COARSE basins alone measured zero of 341 páramo samples at seed 847, which is a bog model
     *  that says there are no bogs. */
    public double mire(PlanetModel.Sample s,int blockX,int blockZ) {
        double around=(model.column(blockX+HOLLOW_REACH,blockZ).height()+model.column(blockX-HOLLOW_REACH,blockZ).height()
                +model.column(blockX,blockZ+HOLLOW_REACH).height()+model.column(blockX,blockZ-HOLLOW_REACH).height())/4;
        double hollow=ramp(around-s.height(),HOLLOW_LOW,HOLLOW_FULL);
        if(hollow<=0) return 0;
        double gentle=1-Noise.smooth(Noise.clamp(model.surfaceSlope(blockX,blockZ)/MIRE_SLOPE,0,1));
        if(gentle<=0) return 0;
        var p=warped(blockX,blockZ);
        double filled=Noise.clamp(grid.interpolate(fill,p.face(),p.u(),p.v()),0,1);
        double edge=1+.42*field(0x9A12021L,blockX,blockZ,31,1.13)+.20*field(0x9A12022L,blockX,blockZ,11,2.41);
        return Math.min(1,hollow*gentle*(1+MIRE_FILL*filled)*edge);
    }
    /** The biome's claim at a block: its column is páramo, and the block lies from eight under that column's ground to the
     *  air over the tarn, so a cave beneath keeps the biome the depth parameter or a cave claim gives it and the mist over
     *  the grass stays the páramo's. */
    public boolean claims(int blockX,int blockY,int blockZ) {
        var s=model.column(blockX,blockZ);
        if(blockY<s.height()-8) return false;
        double water=s.water();
        double top=Double.isFinite(water)?Math.max(s.height(),water):s.height();
        return blockY<=top+24&&paramo(s,blockX,blockZ);
    }

    private CubeProjection.FacePoint warped(int blockX,int blockZ) {
        double wx=WARP*field(0x9A12031L,blockX,blockZ,83,.41),wz=WARP*field(0x9A12032L,blockX,blockZ,83,1.27);
        return grid.facePoint(blockX+wx,blockZ+wz);
    }
    /** Value noise read in coordinates turned by {@code angle} radians and scaled by {@code scale} blocks, each octave on its
     *  own turn so none shares the lattice's axes or the blocks'. */
    double field(long salt,int blockX,int blockZ,double scale,double angle) {
        double c=Math.cos(angle),s=Math.sin(angle);
        return Noise.value(seed^salt,(blockX*c-blockZ*s)/scale,0,(blockX*s+blockZ*c)/scale);
    }
    PlanetModel model() {return model;}
    long seed() {return seed;}
}
