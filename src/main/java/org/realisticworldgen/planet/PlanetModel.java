package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import java.io.*;
import org.realisticworldgen.planet.riverform.ChannelLayer;
import org.realisticworldgen.planet.riverform.OwnerScan;
import org.realisticworldgen.planet.riverform.RiverFeatures;
import org.realisticworldgen.planet.riverform.RiverFormOptions;
import org.realisticworldgen.planet.riverform.ValleyFloorOptions;

/** Immutable, bounded global fields. Construct once; safely publish before sampling. */
public final class PlanetModel {
    /** 242. Test the bank behind scoured shores and improve convergence in dry aquifers.
     *  241. Trim steep flanks within individual block-field boulders to a two-block step.
     *  240. Exposed clay on warm cut banks. Mobs adds dryland ant clearings and hot spring nesting scrapes.
     *  239. Volcanoes form groups and gaps along the arc crest and snow builds up in layers.
     *  238. A fallen tree in sable country may have a hollow trunk when Mobs is installed.
     *  Keep new decoration separate from the solid logs of version 237. */
    public static final int ALGORITHM_VERSION=243;
    /** R384. Metres under the salar clause's own height bar at which the sampler still asks the pan rule, so a column
     *  the plane would RAISE onto a datum is asked as well as one it would cut. The bar is read on the cells and the
     *  gate here on the column, and a pan's own floor sits below its cells' mean by exactly this sort of margin. */
    static final double SALAR_SLACK=26;
    /** Terrain bounds in Minecraft Y. The planet runs a doubled column: the dimension type spans min_y -64
     * for 768 blocks, so the world ceiling is 703 and peaks stop 31 short of it, leaving room for snow
     * layers, a summit tree, an outpost tower and player building above the tallest natural block. The floor
     * clears the bedrock shell. Must stay consistent with PlanetChunkGenerator.WORLD_MIN_Y/WORLD_HEIGHT. */
    public static final int MIN_TERRAIN_Y=-48,MAX_TERRAIN_Y=672;
    /** R478: the world floor is approached, not struck. A sampled column that the terrain's own terms would take under
     *  {@code MIN_TERRAIN_Y+FLOOR_KNEE} is compressed at the final clamp instead of cut off flat against it ("Ground pressed
     *  against a world limit is the clamp deciding the terrain, not the model", PlayableColumnTests). It is the identity above
     *  the knee, which sits below every ordinary sea floor (the deepest SMALL floor over seeds 1 to 20 is -37, the knee -40), and
     *  it is logarithmic rather than bounded so ground 10 to 30 m under the floor keeps a slope.
     *
     *  <p>It is applied to the SAMPLED height only (the sampler and the regional surface rivers grade on), not to the coarse
     *  field, on purpose. Applied to the coarse cells too it moved the eroded and routed landscape on all 20 planets measured:
     *  0.25% of samples by over a centimetre, 0.05% by over a metre, one by 83 m. Applied here, over 20 SMALL planets and
     *  180,000 samples it changes exactly one, the pinned one, from -48.00 to -45.77. What it cannot do is give the pit a
     *  bowl: SMALL seed 8's deep basin has coarse cells clamped at the floor already (its unclamped ground runs to -57 at the
     *  column and -73 at its deepest cell), so its bottom stays flat, about two metres above the clamp, and what stops being
     *  true is that ground is pinned to the world limit. */
    public static final double FLOOR_KNEE=8,FLOOR_SOFT=3;
    /** The saturating floor: h itself above the knee, a logarithmic approach to {@code MIN_TERRAIN_Y} under it. C1 at the knee. */
    public static double floorSoft(double h) {
        double knee=MIN_TERRAIN_Y+FLOOR_KNEE;
        if(h>=knee) return h;
        return Math.max(MIN_TERRAIN_Y,knee-FLOOR_SOFT*Math.log1p((knee-h)/FLOOR_SOFT));
    }
    /** Height of the lowest continental lowland above the sea, before age and noise add to it.
     *
     *  Raised from 16 m at algorithm 32 because too much land sat on the waterline. Raising the INTERIOR is the
     *  lever, not lifting the coast: a steep coastal lift was tried first and it put exactly the cells beside the
     *  sea up on bluffs — block-level shore walkability on LARGE fell to 71% — while raising the interior base
     *  gets nearly the same reduction in waterline land and keeps 75% of the coast walkable. */
    static final double LOWLAND_BASE=32;
    /** Metres of broad regional rise a collision belt carries under its massifs (R240; was 155 when the swell
     *  was the whole of a range's body). */
    static final double UPLIFT_SWELL=90;
    /** R405. Model metres of rock uplift the erosion counts per metre of structural relief a tectonic landform raised; see
     *  where the erosion is called. */
    static final double STRUCTURAL_UPLIFT=3;
    /** The share of that swell a massif's high ground gives up to its body (R240, second pass). */
    static final double SWELL_UNDER_MASSIF=0;
    /** The coarse field is the pedestal a range stands on, never its summit: the regional model builds the
     * crest above it. Without this knee the orographic exponential saturates a whole massif at one elevation
     * and the fold relief has nowhere to go but the clamp, which is what made mountains read as domes. */
    static double pedestal(double elevation,int seaLevel) {
        double pedestal=seaLevel+elevation,knee=seaLevel+110,span=95;
        return pedestal>knee ? knee+span*Math.tanh((pedestal-knee)/span) : pedestal;
    }
    public final long seed;
    // The world's generator owns this sampling choice. It is independent of coarse lake shaping
    // and cannot be deduced from an otherwise identical planet manifest or snapshot.
    private final boolean alpineLakeBeds;
    public boolean alpineLakeBeds() {return alpineLakeBeds;}
    // Stored on the generator, independent of both lake choices and the coarse field fingerprint.
    private final boolean coastalKarst;
    public boolean coastalKarst() {return coastalKarst;}
    // Generator-owned. Neither an old snapshot nor its absence may opt an existing world in.
    private final double[] stackCrowns;
    // Derived only for generators that explicitly saved the raised-shore choice.
    final RaisedShores terraces;
    public boolean raisedShores() {return terraces!=null;}
    public boolean taperedSeaStacks() {return stackCrowns!=null;}
    public final PlanetConfig config;
    public final PlanetGrid grid;
    public final PlateSystem tectonics;
    private final float[] height,temperature,moisture,age,continental,uplift,regionalHeight,channelness,floodplain;
    /** Derived immediately after the river network, before any landform samples the model. */
    private final float[] overbankSupply;
    /** The model is immutable after construction, so its O(grid) authority digest is computed at most once. */
    private volatile boolean fingerprintReady;
    private long cachedFingerprint;
    private int fingerprintComputations;
    /** Local relief per cell, the range across its 3x3 neighbourhood. Retained rather than recomputed
     *  because the sampler needs a SLOPE to know where wind can pile sand, and a slope read from a smoothly
     *  interpolated field is continuous where one read from the rounded cell would step. */
    private final float[] relief;
    /** Mean coarse relief over land, in metres. Exposed because more than one field has to ask "is this flat
     *  FOR THIS PLANET", and neither metres nor a grade answers that: relief does not scale with the preset
     *  the way distance does, so a range standing 300 m is a few kilometres across on SMALL and tens of
     *  kilometres on VERY_LARGE, and the coarse neighbourhood this field measures is 128 m across on one and
     *  2 km on the other. A fixed metre bar and a fixed grade bar were both tried and both split the presets:
     *  70 m gave 1.85% of land as wetland on SMALL against 0.67% on LARGE, and a 0.42 grade reversed it to
     *  0.62% against 1.31%. Dividing by this makes the same question mean the same thing on each. */
    public final double typicalRelief;
    // --- tectonic landforms: fold-ridge amplitude factor, persisted because the sampler reads it ---
    private final float[] foldScale;
    /** R406 and R410: metres of sediment the rivers laid down in each cell, and metres of failed rock resting at the foot
     *  of a slope, as the landscape evolution left them ({@link FluvialErosion}). Persisted: they are outputs of the
     *  erosion, and the stored height is the ground after it and after the craters, ice and carves that follow, from
     *  which neither could be rediscovered. Read at a block through {@link #depositAt} and {@link #talusAt}. */
    private final float[] deposit,talus;
    /** RT-3. The R406 sediment transport as the coarse erosion routed it: {@code load} arrived at each reach and
     *  {@code carry} could be passed on at its own drop (see {@link FluvialErosion.Result}). Persisted (snapshot FORMAT 2)
     *  because a loaded planet runs no erosion; read through {@link #sedimentLoad}, {@link #sedimentCarry} and
     *  {@link #saturation}. No generation reads them yet. */
    private final float[] load,carry;
    /** R405: how the erosion's lowering of a cell was shared between the ground the regional relief stands on and that
     *  relief itself (see {@link #splitRelief}). {@code reliefKeep} is the share of the cell's resolved regional relief
     *  that survived (1 where the pedestal took all of it, the whole planet but a few hundred cells), and
     *  {@code reliefLift} the metres by which the sampler reads the relief at a higher pedestal than the one it stands on
     *  -- the one that built it -- so a cut relief is the built one scaled down rather than the relief of lower ground.
     *  Persisted with the height: neither can be rediscovered from the eroded field. */
    private final float[] reliefKeep,reliefLift;
    /** Cells within reach of the sampler's 4x4 spline of a cell whose relief was cut: nowhere else reads the two fields
     *  above, so the rest of the planet samples exactly as it would without them. Derived. */
    private final boolean[] reliefCut;
    /** R408: the rock the erosion met, and the rock Geology and Lithology paint. Derived on both paths from the
     *  continentality, age, uplift and boundary fields, which nothing after the plate model writes. */
    private final RockStrength strength;
    public final OceanCirculation circulation;
    public final Deltas deltas;
    /** RR-1: the river-form build options (RIVER-REALISM 6.7), fixed to {@link RiverFormOptions#PRODUCTION} outside tests. */
    public final RiverFormOptions riverForm;
    /** RR-1: the channel facade, built in stage 1 right after {@link #deltas} on both constructor paths. */
    public final ChannelLayer channels;
    /** RR-1: whether {@link #channels} existed when {@link #landmarks} was constructed (it must, on both paths). */
    public final boolean channelsBeforeLandmarks;
    /** RR-1: construction time of the {@link RiverNetwork} and of the {@link ChannelLayer} stage 1, for the build-cost bound of
     *  ReachIndexEquivalenceTests (the index build is at most 10% of the network build). */
    public final long riverNetworkNanos,channelsNanos;
    /** RIVER-TYPES-V2 VF-2a: the per-reach valley-floor tables, built in BOTH constructors after {@link #deltas} and before
     *  {@link #channels} when {@link RiverFormOptions#valleyFloors()} is on, else null. Nothing in generation reads them yet. */
    public final ValleyFloors valleyFloors;
    /** VF-2a: construction time of {@link #valleyFloors}, nanoseconds (0 when off). */
    public final long valleyFloorsNanos;
    public final AlluvialFans fans;
    /** What the impacts cut, for reporting and tests. A RESTORED planet reports none: the craters are
     *  already baked into its stored height, and re-running the selection against that cratered field
     *  would not reproduce the same set â€” the terrain it screens on is no longer the terrain it screened. */
    public final java.util.List<Craters.Crater> craters;
    /** What the ice did, for reporting and tests. Empty on a RESTORED planet for the same reason the crater
     *  list is: the work is already in the stored height and cannot be rediscovered from it. */
    public final Glaciation.Report glaciation;
    /** What the landscape evolution did (R405-R410), for reporting and tests. Empty on a RESTORED planet for the crater
     *  list's reason: the work is in the stored height, and the deposit and talus it left are stored beside it. */
    public final FluvialErosion.Report erosion;
    /** The planet's named great landforms. These ARE carried through a save, unlike the craters and the ice
     *  above, and the difference is that something asks where they are: {@code /planet locate wonder} has to
     *  answer on a world that was loaded rather than generated. Re-deriving them on load is not an option for
     *  exactly the reason the crater list gives — selection screens the terrain as it was BEFORE the carve,
     *  and the stored height is the terrain after it — so the sites are written into the snapshot. */
    public final java.util.List<Wonders.Wonder> wonders;
    /** R440. The volcanoes the plates build: arc stratovolcanoes and calderas, hotspot shields, rift cinder fields. Sited
     *  once on the coarse height before erosion and drainage, their bodies added to it, and their records written into the
     *  snapshot for the wonders' reason: the siting screened a height a reload never sees. */
    public final Volcanoes volcanoes;
    private final short[] plate,structuralEdge;
    private final RegionalTerrain regional;
    /** R240: the massif envelope of the collision and arc belts; its body is in the coarse height, its peaks in the sampler. */
    private final Orogens orogens;
    /** Which country the bedding transform applies to, derived from the rock provinces on both paths. */
    private final StrataField strata;
    /** Escarpment retreat: the outliers and talus around a plateau rim, derived from persisted fields. */
    private final ScarpRim scarp;
    /** R381. The tepuis: table mountains standing on the oldest, most resistant, wettest columns the model has. Built from
     *  the coarse fields alone, because the sampler reads it. */
    public final Tepuis tepuis;
    /** R382. Tower karst: the flat corrosion plains of a thick carbonate platform worn down to its own water table, and the
     *  hundreds of residual towers standing on them. Built from the coarse fields alone, for the tepuis' reason. */
    public final TowerKarst towerKarst;
    private final byte[] boundary,sediment;
    public final Drainage drainage;
    public final LakeGraph lakes;
    /** BASE LEVEL: per lake, whether its basin is closed (ClosedBasins) -- a river running into it ends at its shore. */
    private final boolean[] closedLakes;
    /** Blocks a lake must stand over the COARSE ground under it to own the water over a river's core inside it, rather than
     *  the river's own plane. See the BASE LEVEL note in sampleFace for what this measures and why it is this deep.
     *  Gate-clean from 11 up (ConfluenceTests on SMALL and CUBE is numerically identical to the old clamp); 12 keeps a block
     *  of margin. {@code -Drwg.lakeDepth=} overrides it for waterReport and waterPictures, where a huge value reproduces the
     *  old always-clamp for a before picture; the world never sets it. */
    static final double LAKE_OWNS_RIVER_DEPTH=Double.parseDouble(System.getProperty("rwg.lakeDepth","12"));
    public final RiverNetwork rivers;
    public final Geology geology;
    /** What rock each region is actually made of and in what order its beds lie: R176 and R177. Derived from
     *  the province and the seed alone, so a restored planet rebuilds it identically and none of it is saved. */
    public final Lithology lithology;
    public final Landmarks landmarks;
    public final OceanFloor oceanFloor;
    public final SedimentTransport transport;
    // --- coasts package: stamped shore forms and coast classification ---
    public final ShoreForms shoreForms;
    public final Coasts coasts;
    /** Drowned valleys and island crater lakes cut into the coarse field; empty on a restored planet. */
    public final CoastalCarve.Report coastalCarve;
    /** Where a sulfur crust may sit, if the chunk has a void under it. Derived from geology alone, so a
     *  restored planet rebuilds it identically. */
    public final Fumaroles fumaroles;
    // --- end coasts ---
    private static final Sediment[] SEDIMENTS=Sediment.values();
    public final long creationNanos;
    public final boolean restored;
    private final ColumnCache columns=new ColumnCache(ColumnCache.configuredSize());
    /** RR-11a: the bed depth law the owner function reads for the winning entry (a legacy entry is its reach). */
    private final OwnerScan.Depth depthLaw=(entry,t,width)->channelDepth(ChannelLayer.reachOf(entry),t,width);
    public record Sample(double height,double water,double temperature,double moisture,double continental,
                         double age,double uplift,double flow,int basin,int plate,Sediment sediment,
                         double currentX,double currentZ,double channelDistance,double riverWater,double fallingWater,
                         double spray,double rapid,double upwelling,double productivity,double wetland,double sand) {
        // sand: R385's aeolian layer, metres of wind-blown sand the sampler laid on the finished ground at this column
        // (the height over the ground under it), zero off every sand body. What the surface pass lays in sand.
        /** A column with no wind-blown sand on it, for a test's hand-made column. */
        public Sample(double height,double water,double temperature,double moisture,double continental,
                      double age,double uplift,double flow,int basin,int plate,Sediment sediment,
                      double currentX,double currentZ,double channelDistance,double riverWater,double fallingWater,
                      double spray,double rapid,double upwelling,double productivity,double wetland) {
            this(height,water,temperature,moisture,continental,age,uplift,flow,basin,plate,sediment,currentX,currentZ,
                    channelDistance,riverWater,fallingWater,spray,rapid,upwelling,productivity,wetland,0);
        }
        /** The top solid block the density leaves in this column: floor(height + .5), since the surface term is
         *  (height + .5 - y) / 12 (PlanetDensity). Not floor(height), which is a block under the real ground wherever the
         *  height's fraction is a half or more (R231: 2,043 of 4,227 columns on SMALL at seed 847). */
        public int top() {return (int)Math.floor(height+.5);}
        /** Whether the chunk generator rebuilds this column to the model's exact envelope -- bed to floor(height), air
         *  over it -- as it does every column within two and a half half-widths of a surface channel (fillSurfaceWater). */
        public boolean channelBuilt(int sea) {return channelDistance<2.5&&(riverWater>sea||Double.isFinite(water));}
        /** The top solid block the generator leaves in this column: the channel's exact bed where it rebuilds one, and
         *  otherwise the density's {@link #top()}. What a feature that builds on the ground, digs into it or lays water
         *  over it has to measure from. */
        public int top(int sea) {return channelBuilt(sea)?(int)Math.floor(height):top();}
    }
    /** A map-scale reading from the planet's completed coarse fields. Unlike {@link #column(int, int)}, this does not
     *  build fine-erosion tiles or resolve local landforms, so an atlas can preview thousands of revealed cells without
     *  competing with chunk generation. Recorded, explored chunks still replace these readings in the atlas. */
    public record Overview(double height,double water,double temperature,double moisture,double age,double uplift,
                           double flow,int basin,int plate,Sediment sediment,double currentX,double currentZ,
                           int province,int boundary,boolean river,boolean lake) {}
    public enum SprayBand {NONE,FROZEN,COOL,LUSH,ARID}
    /** Frozen mist rimes, temperate mist mosses, arid mist evaporates. */
    public static SprayBand sprayBand(double spray,double temperature,double moisture) {
        if(spray<.15)return SprayBand.NONE;
        if(Freezing.freezesMovingWater(temperature))return SprayBand.FROZEN;
        if(temperature<.05)return SprayBand.COOL;
        return moisture>=.45?SprayBand.LUSH:SprayBand.ARID;
    }
    public PlanetModel(long seed,PlanetConfig config) { this(seed,config,s -> {}); }
    public PlanetModel(long seed,PlanetConfig config,Consumer<String> progress) { this(seed,config,progress,RiverFormOptions.PRODUCTION); }
    /** Explicit per-world alpine bed selection. Existing constructors retain the original bed. */
    public PlanetModel(long seed,PlanetConfig config,Consumer<String> progress,boolean alpineLakeBeds) {
        this(seed,config,progress,RiverFormOptions.PRODUCTION,true,alpineLakeBeds);
    }
    public PlanetModel(long seed,PlanetConfig config,Consumer<String> progress,boolean alpineLakeBeds,boolean coastalKarst) {
        this(seed,config,progress,alpineLakeBeds,coastalKarst,false);
    }
    public PlanetModel(long seed,PlanetConfig config,Consumer<String> progress,boolean alpineLakeBeds,boolean coastalKarst,boolean taperedSeaStacks) {
        this(seed,config,progress,alpineLakeBeds,coastalKarst,taperedSeaStacks,false);
    }
    public PlanetModel(long seed,PlanetConfig config,Consumer<String> progress,boolean alpineLakeBeds,boolean coastalKarst,boolean taperedSeaStacks,boolean raisedShores) {
        this(seed,config,progress,RiverFormOptions.PRODUCTION,true,alpineLakeBeds,coastalKarst,taperedSeaStacks,raisedShores);
    }
    /** RR-1: a test builds both river-form variants in one JVM; production uses {@link RiverFormOptions#PRODUCTION}. */
    public PlanetModel(long seed,PlanetConfig config,Consumer<String> progress,RiverFormOptions riverForm) {
        this(seed,config,progress,riverForm,true);
    }
    // Snapshot recovery alone may need to reproduce a planet made before the lake shelf pass.
    PlanetModel(long seed,PlanetConfig config,Consumer<String> progress,RiverFormOptions riverForm,boolean shapeLakes) {
        this(seed,config,progress,riverForm,shapeLakes,false);
    }
    PlanetModel(long seed,PlanetConfig config,Consumer<String> progress,RiverFormOptions riverForm,boolean shapeLakes,boolean alpineLakeBeds) {
        this(seed,config,progress,riverForm,shapeLakes,alpineLakeBeds,false);
    }
    PlanetModel(long seed,PlanetConfig config,Consumer<String> progress,RiverFormOptions riverForm,boolean shapeLakes,boolean alpineLakeBeds,boolean coastalKarst) {
        this(seed,config,progress,riverForm,shapeLakes,alpineLakeBeds,coastalKarst,false);
    }
    PlanetModel(long seed,PlanetConfig config,Consumer<String> progress,RiverFormOptions riverForm,boolean shapeLakes,boolean alpineLakeBeds,boolean coastalKarst,boolean taperedSeaStacks) {
        this(seed,config,progress,riverForm,shapeLakes,alpineLakeBeds,coastalKarst,taperedSeaStacks,false);
    }
    PlanetModel(long seed,PlanetConfig config,Consumer<String> progress,RiverFormOptions riverForm,boolean shapeLakes,boolean alpineLakeBeds,boolean coastalKarst,boolean taperedSeaStacks,boolean raisedShores) {
        this.coastalKarst=coastalKarst;
        this.alpineLakeBeds=alpineLakeBeds;
        long start=System.nanoTime();this.seed=seed;this.config=config;this.riverForm=riverForm;grid=new PlanetGrid(config);restored=false;
        tectonics=new PlateSystem(seed,config);int count=grid.count;
        height=new float[count];temperature=new float[count];moisture=new float[count];age=new float[count];
        continental=new float[count];uplift=new float[count];
        plate=new short[count];structuralEdge=new short[count];regionalHeight=new float[count];boundary=new byte[count];sediment=new byte[count];
        double[] weights=new double[config.plates()];
        // R472: the loading screen draws the planet from these arrays as this constructor writes them.
        if(progress instanceof PlanetProgress published) published.planet(grid,height,plate,boundary,temperature,moisture,sediment);
        stage(progress,PlanetProgress.Stage.PLATES);
        progress.accept("Building "+config.plates()+" tectonic plates across "+count+" cells");
        // --- tectonic landforms: the relief is sized in metres of ground, so it waits for the mapped elevation ---
        float[] landformShift=new float[count],landformFill=new float[count],landformLevel=new float[count];foldScale=new float[count];
        for(int i=0;i<count;i++) {
            var field=tectonics.sample(grid.face(i),grid.u(i),grid.v(i),weights);
            height[i]=(float)field.potential();age[i]=(float)field.age();continental[i]=(float)field.continental();
            uplift[i]=(float)field.uplift();plate[i]=(short)field.plate();boundary[i]=(byte)field.boundary().ordinal();structuralEdge[i]=(short)field.structuralEdge();
            var landform=field.relief();
            landformShift[i]=(float)landform.shift();landformFill[i]=(float)landform.fill();landformLevel[i]=(float)landform.level();foldScale[i]=(float)landform.fold();
        }
        orogens=new Orogens(seed,grid,uplift,continental);
        float[] quantiles=height.clone();Arrays.sort(quantiles);
        int q=Math.clamp((int)(count*config.oceanFraction()),1,count-1);
        double threshold=(quantiles[q-1]+quantiles[q])*.5;
        for(int i=0;i<count;i++) {
            double raw=height[i]-threshold;
            // Continentalness decides the shoreline, not the height of every continental interior.
            // Old crust supports lowlands; active uplift produces separate regional mountain belts.
            double lowlands=LOWLAND_BASE+55*Math.pow(1-age[i],2)+48*Math.max(0,fieldNoise(seed+101,grid.face(i),grid.u(i),grid.v(i),12));
            // R240: the belt's regional swell stays in the orography, but a range's body is built by Orogens and
            // added past the pedestal knee, which would otherwise fold a massif back into the plain it rises from.
            // R240, second pass: under a massif's own high ground most of the swell gives way to the body. The belt's
            // swell held a range's ground near 180 m above the sea, a third of the column, before the massif or a
            // single peak had any of it; trading that base height is what lets the summits stand over their shoulders.
            double orography=lowlands+UPLIFT_SWELL*(1-Math.exp(-Math.max(0,uplift[i])/90))
                    *(1-SWELL_UNDER_MASSIF*Noise.smooth(Noise.clamp(orogens.envelope(i)/.9,0,1)));
            double ramp=raw>=0 ? 1-Math.exp(-raw/32) : 0;
            double elevation=raw>=0 ? ramp*orography*config.relief() : 104*Math.tanh(raw/95);
            elevation*=raw>=0 ? 1-config.erosion()*.18 : 1;
            double body=ramp*orogens.body(i)*config.relief();
            // Raised after the structural landforms, so a plateau fill or a foothill shift under a massif is part
            // of the ground its body stands on rather than something piled on top of the budget.
            height[i]=(float)Noise.clamp(Orogens.raise(TectonicLandforms.apply(pedestal(elevation,config.seaLevel()),
                    landformShift[i],landformFill[i],landformLevel[i],config.seaLevel()),body,config.seaLevel(),config.relief()),MIN_TERRAIN_Y,MAX_TERRAIN_Y);
        }
        // R440. The volcanoes, sited on the ground the plates built and before anything shapes it further: the regional
        // relief is damped under every edifice, whose flank is its own surface, and each body is then added to the coarse
        // height so erosion, breaching, lakes, drainage and rivers all find the mountain there.
        progress.accept("Raising the volcanoes the plates build");
        volcanoes=Volcanoes.site(seed,config,grid,tectonics,height,continental,age,uplift,boundary,structuralEdge);
        if(progress instanceof PlanetProgress published) published.volcanoes(volcanoes);
        regional=new RegionalTerrain(seed,grid,tectonics,structuralEdge,foldScale,orogens);
        // Only resolved wavelengths enter global runoff. The sampler adds the continuous residual below this grid.
        double resolved=RegionalTerrain.resolvedShare(config);
        for(int i=0;i<count;i++) {
            // Drainage does not exist yet, so the coarse pass carves without channel attenuation and carries no
            // ravines: they read the catchment of the very field this builds (R404, RegionalTerrain.bindDrainage).
            // The coarse valleys are FluvialErosion's to cut; the sampler adds the ravines below them, mean-free.
            // Zero texturing: the metre-scale grain is sub-cell at every preset and would only alias into
            // the field drainage is routed on. See RegionalTerrain.displacement's eight-argument form.
            double displacement=regional.displacement(grid.face(i),grid.u(i),grid.v(i),height[i],uplift[i],age[i],0,0)*resolved
                    *(1-volcanoes.damping(i));
            regionalHeight[i]=(float)(Noise.clamp(height[i]+displacement,MIN_TERRAIN_Y,MAX_TERRAIN_Y)-height[i]);
            height[i]+=regionalHeight[i];
        }
        // --- landscape evolution: the coarse field is a sum of smooth fields until something erodes it ---
        // Runs on the built relief and before every stage that reads coarse height, so craters, breaching,
        // lakes, climate, drainage and the rivers all see the eroded landscape rather than the summed one.
        // R408: the rock it meets. R409: the rain it is driven by, from a climate derived on the uneroded ground by the same
        // method that derives the climate after it -- without the ocean's maritime delivery, which needs the circulation
        // and so the finished coastline, and moves moisture by at most .16 near the coast.
        // R405: the rock uplift the equilibrium balances is the plates' uplift field plus the structural relief the tectonic
        // landforms raised on top of it -- rift shoulders, domes, fault blocks, foothills -- which the uplift field does not
        // carry, and a rift's subsidence does not cancel its shoulders. Without it the shoulders graded as passive lowland
        // and were cut below the ground round them (TectonicCausalityTests on LARGE: shoulder against its ring -5.2 m, where
        // the transient had left 27.5); the relief counted once, -2.8 m. A flexural shoulder is raised as fast as a belt,
        // so its relief counts three times over (STRUCTURAL_UPLIFT): +23.5 m.
        stage(progress,PlanetProgress.Stage.EROSION);
        float[] rockUplift=new float[count];
        for(int i=0;i<count;i++) rockUplift[i]=(float)(Math.max(0,uplift[i])+STRUCTURAL_UPLIFT*Math.max(0,landformShift[i]));
        strength=new RockStrength(seed,grid,continental,age,uplift,boundary);
        deriveClimate();
        float[] built=height.clone();
        var result=FluvialErosion.carve(grid,height,rockUplift,strength.field(),moisture,temperature,config.seaLevel());
        deposit=result.deposit();talus=result.talus();erosion=result.report();
        load=result.load();carry=result.carry();
        reliefKeep=new float[count];reliefLift=new float[count];
        splitRelief(built,height,regionalHeight,reliefKeep,reliefLift,config.seaLevel());
        reliefCut=reliefReach(grid,reliefKeep);
        progress.accept(erosion.summary());
        // R440. The edifices are younger than the landscape they stand on, so their bodies go in after its long erosion, and
        // after the split of what it cut between the pedestal and the regional relief (R405), which is the landscape's alone,
        // and before everything that routes water: breaching, lakes, drainage and rivers find the cones standing there, a
        // river they block ponds behind them, and their own flanks are cut by the sampler's gullies and by the channels that
        // rise on them. Added before the erosion, a cone laid over a big valley had the valley's river routed over it and
        // pinned to grade, and a straight trench a cell wide was cut through the caldera it crossed.
        float[] edifices=volcanoes.body();
        for(int i=0;i<count;i++) if(edifices[i]!=0) height[i]=(float)Noise.clamp(height[i]+edifices[i],MIN_TERRAIN_Y,MAX_TERRAIN_Y);
        // Before breaching, deliberately. The breaching pass incises an outlet through depressions up to
        // 28 m deep, and most craters are deeper than that, so a crater keeps its rim and stays a closed
        // basin for the lake model to find â€” while a shallow one gets an outlet cut like any other hollow.
        // Which craters hold water is therefore decided by the same rule as every other depression on the
        // planet, rather than by a flag on the crater.
        progress.accept("Cutting impact craters");
        craters=Craters.carve(seed,grid,height);
        progress.accept("Incising outlets through shallow depressions");
        DrainageBreaching.carve(grid,height);
        LakeBasins.carve(grid,height,age,continental,uplift,seed);
        stage(progress,PlanetProgress.Stage.CLIMATE);
        progress.accept("Deriving climate and ocean currents");
        deriveClimate();
        // After a climate pass and before everything hydrological, which is the only window that works. It
        // has to be AFTER one, because a fjord is a glacial form and needs to know where the cold coasts are,
        // and temperature does not exist until the loop above has run. It has to be BEFORE the hydrology,
        // because a wonder is required to reshape drainage — the rift fills with a chain of lakes, the fjord
        // floods from the sea, the inland sea reaches the ocean through its strait — and all of that is
        // solved downstream from the coarse height field. Cut it later and the hydrology never learns any of
        // these places exist.
        progress.accept("Raising the world's great landforms");
        wonders=Wonders.carve(seed,grid,height,temperature,uplift,continental,age,shapeLakes);
        // --- coasts package: rias, fjords and narrow inlets drowned into the coarse field, and the rare island
        // summit crater deep enough to hold a lake. A lowering, so before hydrology; an elevation change, so
        // before climate is derived again. ---
        progress.accept("Drowning coastal valleys");
        coastalCarve=CoastalCarve.carve(seed,grid,height,regionalHeight,moisture,temperature,continental,wonders);
        // --- end coasts ---
        // And then climate is derived AGAIN, because the first pass is now describing terrain that no longer
        // exists. Temperature carries a lapse rate and moisture carries orographic lift, so both are
        // functions of an elevation these carves have just moved by as much as three hundred metres — a
        // tepui summit was left at the temperature of the plain it stands on, which is a 1.4 step in a field
        // whose contract allows 0.35, caught by SamplerContractTests. Recomputing is the honest fix rather
        // than patching the lapse term for the delta: every elevation-dependent term goes stale together, so
        // one of them would have been corrected and the others left wrong.
        //
        // This is cheap — a single pass of noise lookups — and it is why the climate loop is a method. The
        // first pass survives only as the thing the fjord was sited against, which is legitimate: a coast
        // cold enough for ice is cold before the fjord is cut and after it.
        deriveClimate();
        // Ice carves before water routes, which is the order the ground experienced it: a glaciated valley
        // is the valley the river is given, not one the river cut and ice later visited. Drainage, lakes and
        // rivers then inherit the troughs, the rock basins and the ground behind a moraine without any of
        // them knowing a glacier exists.
        //
        // It also has to run before the CIRCULATION, and that is a correctness constraint rather than a
        // preference. Circulation is derived from the stored height on load rather than persisted, so it
        // must be computed from the same height a reload will see. Carving ice after it meant a fresh
        // planet solved its currents on pre-glacial ground and a reloaded one on post-glacial ground, and
        // the two disagreed in the sixth decimal — caught by the test that samples a saved planet against
        // a freshly built one.
        progress.accept("Grinding glacial troughs and dropping moraines");
        glaciation=Glaciation.carve(seed,grid,height,temperature,moisture);
        // Shape large inland basins before routing water. The resulting shore, climate and drainage
        // are stored together. Loading an existing snapshot never moves its shoreline.
        if(shapeLakes) LakeShelves.shape(grid,height,moisture,temperature);
        // Ice was driven by the climate of the ground it found. The climate the rivers and player
        // inherit must instead describe the carved troughs and raised moraines, including their
        // changed lapse and rain shadow. Rebuild the base once, before adding ocean delivery.
        deriveClimate();
        // Circulation is solved on the finished height field rather than inside the climate loop, because a
        // gyre is a property of a whole basin: it needs the coastline that the loop is still writing.
        circulation=new OceanCirculation(seed,grid,height);
        // The ocean moves heat, and that heat reaches the land. Applying it AFTER the base bands is what
        // lets one coast be temperate and the opposite coast at the same latitude be a foggy desert -- the
        // difference between them is entirely which way the current runs and whether it upwells. Both terms
        // read fields that already decay smoothly inland, so neither puts a step in the climate at the
        // waterline; an earlier version applied them to water only and seamed every coast.
        for(int i=0;i<count;i++) {
            temperature[i]=(float)Noise.clamp(temperature[i]+circulation.warmth(i),-1,1);
            // Onshore wind over warm water is how a coast gets its rain, and a cold current beside a shore
            // is how a coastal desert happens. The maritime factor carries both inland and fades.
            double delivery=circulation.maritime(i)*(.55+.45*Noise.clamp(circulation.warmth(i)/.5,-1,1));
            moisture[i]=(float)Noise.clamp(moisture[i]+.16*delivery,.04,1);
        }
        stage(progress,PlanetProgress.Stage.RIVERS);
        progress.accept("Routing precipitation, lake spillways and sediment");
        // BASE LEVEL: routed to the OPEN sea, so ground under the waterline inland is a hollow its lake fills; and the lakes
        // of dry, warm basins closed, their inflow evaporated (ClosedBasins) -- before anything reads the discharge.
        drainage=new Drainage(grid,height,moisture,config.seaLevel(),true);
        var basins=new LakeGraph(grid,height,drainage,config.seaLevel());
        ClosedBasins.close(grid,drainage,basins,height,moisture,temperature,config.seaLevel());
        if(volcanoes!=null) volcanoes.bindMoisture(moisture);// VO-17b: the bare line reads the rain
        geology=new Geology(seed,grid,height,continental,age,uplift,boundary,moisture,temperature,drainage,strength,volcanoes);fumaroles=new Fumaroles(seed,grid,geology);lithology=new Lithology(seed,grid,geology,uplift,strength);
        if(progress instanceof PlanetProgress published) published.geology(geology);
        scarp=new ScarpRim(seed,grid,height,foldScale,config.seaLevel());// --- escarpment retreat ---
        strata=new StrataField(seed,grid,lithology,foldScale,scarp);// --- bedding terrane: which country is layered ---
        lithology.bind(this::rockHeat,cell->strata.terrane(grid.face(cell),grid.u(cell),grid.v(cell)),cell->height[cell]);// R246: the painter reads climate and stepped country
        regional.bindDrainage(drainage,height,regionalHeight,moisture,geology);// R404: the ravines read catchment, climate and rock, before any river grades on them
        channelness=channelField(grid,drainage,basins,geology);orogens.bindChannels(RiverNetwork.channels(grid,drainage,basins,geology),drainage);
        progress.accept("Tracing river reaches and solving hydraulic grades");
        long riverStart=System.nanoTime();
        rivers=new RiverNetwork(seed,grid,drainage,basins,geology,temperature,moisture,uplift,age,boundary,riverTerrain(),riverForm.headwaters(),riverForm.confluence());// RR-7 ramp: the headwaters switch; CONFLUENCE
        riverNetworkNanos=System.nanoTime()-riverStart;
        progress.accept("Settling lake surfaces and floodplains");
        lakes=basins.withHydraulicGrades(rivers.nodeGrades(),height);floodplain=floodplainField(grid,rivers);closedLakes=closedLakes(grid,lakes,drainage);
        overbankSupply=overbankSupplyField();
        if(progress instanceof PlanetProgress published) published.hydrology(rivers,lakes);
        stage(progress,PlanetProgress.Stage.LANDFORMS);
        progress.accept("Shaping the sea floor and placing landmarks");
        // Applied by the sampler only: the coarse height field keeps feeding drainage, geology, sediment and
        // the land/ocean classification exactly as before, so bathymetry cannot move a coastline. It is built
        // before landmarks because submarine forms must be sized against the floor the sampler will actually
        // produce, which the remap raises well above the coarse value in deep water.
        oceanFloor=new OceanFloor(seed,grid,tectonics,height,continental,age,boundary,temperature,circulation,drainage,rivers,regionalHeight);
        deltas=new Deltas(seed,grid,drainage,rivers,lakes,height,this::macroSurface);
        long channelStart=System.nanoTime();
        channels=ChannelLayer.build(grid,rivers,riverForm,drainage.accumulation);// RR-1 build: stage 1, after the last wideScan writer (deltas) and before landmarks
        channelsNanos=System.nanoTime()-channelStart;
        fans=new AlluvialFans(grid,drainage,rivers,lakes,height);
        relief=reliefField(grid,height);typicalRelief=meanLandRelief(grid,relief,height,config.seaLevel());
        channelsBeforeLandmarks=channels!=null;
        landmarks=new Landmarks(seed,grid,drainage,lakes,geology,rivers,oceanFloor,height,moisture,uplift,continental,age,relief,orogens);
        // R381. The tepuis, beside the landmarks and for the same reason: a form the sampler raises, sited from coarse
        // fields alone so it can never ask the sampler for a column while the sampler is asking it for a height.
        tepuis=new Tepuis(this,height,moisture,temperature,uplift,age,relief,drainage,lakes,rivers);
        // R382. The tower karst, beside the tepuis and for the same reason: the sampler plans its plain and raises its
        // towers, so it too is sited from coarse fields alone and can never ask the sampler for a column.
        towerKarst=new TowerKarst(this,height,moisture,temperature,uplift,relief,rivers,lakes);
        stage(progress,PlanetProgress.Stage.ROCK);
        progress.accept("Weathering rock provinces and sorting sediment from land to the ocean floor");
        // --- coasts package: exposure feeds wave energy into sediment, which the coast classes then read ---
        float[] exposure=Coasts.exposure(grid,height);
        shoreForms=new ShoreForms(seed,grid,tectonics,height,exposure,temperature,circulation,geology,drainage,rivers,deltas,oceanFloor,landmarks);
        transport=new SedimentTransport(grid,drainage,geology,height,moisture,temperature,circulation,oceanFloor,exposure,shoreForms,deltas);
        coasts=new Coasts(seed,grid,height,exposure,temperature,moisture,geology,drainage,rivers,deltas,transport,shoreForms,oceanFloor);
        stackCrowns=taperedSeaStacks?landmarks.stackCrowns(this):null;
        terraces=raisedShores?new RaisedShores(this):null;
        // --- end coasts ---
        for(int i=0;i<count;i++) {
            sediment[i]=(byte)transport.sediment(i).ordinal();
        }
        // VF-2a/2b: the valley-floor tables, in both paths, once the landforms the uncarved ground is made of exist (the build-order guard of
        // the UNCARVED reader: fans, shore forms and coasts come after the channel layer). Nothing reads the tables during construction.
        long floorsStart=System.nanoTime();
        valleyFloors=riverForm.valleyFloors()?buildValleyFloors(ValleyFloorOptions.DEFAULT,null):null;
        valleyFloorsNanos=valleyFloors==null?0:System.nanoTime()-floorsStart;
        enableSmallMeanders();// RT-25a: the L1 meander cache of small streams, on the floors just built
        if(riverForm.headwaters()) channels.registerSource(new org.realisticworldgen.planet.riverform.Headwaters(seed,grid,drainage,rivers,moisture,this::groundForProfile));// RR-8b: the rills above the heads
        channels.finish(grid,config.cellWidth(),(f,u,v)->uncarved(f,u,v,true));// RR-8a: stage 2, the LAST statement before the model is ready; the uncarved ground can be sampled
        rivers.attachBraid(()->BraidPlan.build(this));// RT-19: the braid plan, built on the first braided column from the finished planet (stored fields only)
        creationNanos=System.nanoTime()-start;
        if(progress instanceof PlanetProgress published) published.planetDone();
        progress.accept("Planet ready in "+Math.round(creationNanos/1e6)+" ms");
    }
    /** R472: the model moving to its next stage, where its progress goes to a loading screen. */
    private static void stage(Consumer<String> progress,PlanetProgress.Stage stage) {
        if(progress instanceof PlanetProgress published) published.planetStage(stage);
    }
    /** R472: a restored planet hands the loading screen what a built one hands it as it goes. */
    public void publish(PlanetProgress progress) {
        progress.planet(grid,height,plate,boundary,temperature,moisture,sediment);
        progress.hydrology(rivers,lakes);
        progress.volcanoes(volcanoes);progress.geology(geology);
    }
    /** R472: the landforms built lazily over the finished ground that have been built so far, by name, for the loading
     *  screen's count of them. Reads the fields as they stand, from any thread; builds nothing. */
    public List<String> landformsBuilt() {
        Object[] built={sodaLakes,sulfurFlats,blueHoles,brinePools,travertineTerraces,hotSprings,limnicLakes,tiankengs,anchialineCaves,
                stoneForests,patternedGround,thermokarst,beaverColonies,otterHolts,
                prairiePotholes!=null&&prairiePotholes.placed()?prairiePotholes:null,termiteMounds,glaciers,
                mudVolcanoes,crystalCaves,frozenFalls,lavaTubes,obsidianFlows,peatBogs,saltCaves,bioBays,hydrothermalVents,
                rainbowMountains,geyserBasins,yardangs,gypsumDunes,salars,slotCanyons,volcanoes.lakesWarm()?volcanoes:null};
        var names=new ArrayList<String>();
        for(int k=0;k<built.length;k++) if(built[k]!=null) names.add(LANDFORM_NAMES[k]);
        return names;
    }
    /** How many landforms {@link #landformsBuilt} can name. */
    public static int landformCount() {return LANDFORM_NAMES.length;}
    private static final String[] LANDFORM_NAMES={"soda lakes","sulfur flats","blue holes","brine pools","travertine terraces","hot springs",
            "limnic lakes","tiankengs","anchialine caves","stone forests","patterned ground","thermokarst","beaver colonies",
            "otter holts","prairie potholes","termite mounds","glaciers","mud volcanoes","crystal caves","frozen falls","lava tubes",
            "obsidian flows","peat bogs","salt caves","bioluminescent bays","hydrothermal vents","rainbow mountains","geyser basins","yardangs",
            "gypsum dunes","salars","slot canyons","crater lakes"};
    PlanetModel(DataInput in,long seed,PlanetConfig config) throws IOException { this(in,seed,config,RiverFormOptions.PRODUCTION); }
    PlanetModel(DataInput in,long seed,PlanetConfig config,RiverFormOptions riverForm) throws IOException {
        this(in,seed,config,riverForm,false);
    }
    PlanetModel(DataInput in,long seed,PlanetConfig config,RiverFormOptions riverForm,boolean alpineLakeBeds) throws IOException {
        this(in,seed,config,riverForm,alpineLakeBeds,false);
    }
    PlanetModel(DataInput in,long seed,PlanetConfig config,RiverFormOptions riverForm,boolean alpineLakeBeds,boolean coastalKarst) throws IOException {
        this(in,seed,config,riverForm,alpineLakeBeds,coastalKarst,false);
    }
    PlanetModel(DataInput in,long seed,PlanetConfig config,RiverFormOptions riverForm,boolean alpineLakeBeds,boolean coastalKarst,boolean taperedSeaStacks) throws IOException {
        this(in,seed,config,riverForm,alpineLakeBeds,coastalKarst,taperedSeaStacks,false);
    }
    PlanetModel(DataInput in,long seed,PlanetConfig config,RiverFormOptions riverForm,boolean alpineLakeBeds,boolean coastalKarst,boolean taperedSeaStacks,boolean raisedShores) throws IOException {
        this.coastalKarst=coastalKarst;
        this.alpineLakeBeds=alpineLakeBeds;
        long start=System.nanoTime();this.seed=seed;this.config=config;this.riverForm=riverForm;grid=new PlanetGrid(config);restored=true;
        tectonics=new PlateSystem(seed,config);
        int count=in.readInt();if(count!=grid.count) throw new IOException("Stored planet resolution does not match settings");
        height=readField(in,count,MIN_TERRAIN_Y,MAX_TERRAIN_Y);temperature=readField(in,count,-1,1);moisture=readField(in,count,0,1);
        age=readField(in,count,0,1);continental=readField(in,count,0,1);uplift=readField(in,count,-1000,1000);
        // regionalHeight is written as clamp(height+displacement,MIN,MAX)-height with height itself already
        // clamped into that range, so it spans exactly +/-(MAX-MIN). Deriving the bound from the constants
        // keeps a legitimately written snapshot loadable when the terrain range moves; the former literal
        // was left over from an earlier ceiling and was already four metres too tight.
        regionalHeight=readField(in,count,MIN_TERRAIN_Y-MAX_TERRAIN_Y,MAX_TERRAIN_Y-MIN_TERRAIN_Y);
        plate=new short[count];structuralEdge=new short[count];boundary=new byte[count];sediment=new byte[count];
        for(int i=0;i<count;i++) {
            plate[i]=in.readShort();boundary[i]=in.readByte();sediment[i]=in.readByte();structuralEdge[i]=in.readShort();
            if(plate[i]<0||plate[i]>=config.plates()||boundary[i]<0||boundary[i]>=PlateSystem.Boundary.values().length||
                    sediment[i]<0||sediment[i]>=Sediment.values().length||structuralEdge[i]<0||structuralEdge[i]>=tectonics.edges().size()) throw new IOException("Invalid stored classification at "+i);
        }
        foldScale=readField(in,count,0,1);
        deposit=readField(in,count,0,MAX_TERRAIN_Y-MIN_TERRAIN_Y);talus=readField(in,count,0,MAX_TERRAIN_Y-MIN_TERRAIN_Y);
        reliefKeep=readField(in,count,0,1);reliefLift=readField(in,count,0,MAX_TERRAIN_Y-MIN_TERRAIN_Y);
        load=readField(in,count,0,SEDIMENT_FIELD_MAX);carry=readField(in,count,0,SEDIMENT_FIELD_MAX);// RT-3
        reliefCut=reliefReach(grid,reliefKeep);
        strength=new RockStrength(seed,grid,continental,age,uplift,boundary);
        orogens=new Orogens(seed,grid,uplift,continental);
        regional=new RegionalTerrain(seed,grid,tectonics,structuralEdge,foldScale,orogens);
        craters=java.util.List.of();// already cut into the stored height; see the field's note
        glaciation=new Glaciation.Report(0,0,0,0,0,0,0,0);
        erosion=FluvialErosion.Report.none(count);
        coastalCarve=CoastalCarve.NONE;// already cut into the stored height, like the craters
        // Circulation is DERIVED from the stored height rather than stored alongside it. The heat and
        // moisture it moved are already baked into the temperature and moisture fields read above, so
        // rebuilding it here reproduces the same currents without re-applying those effects, and there is
        // one definition of a current rather than a written copy that can drift from the code that made it.
        circulation=new OceanCirculation(seed,grid,height);
        drainage=new Drainage(in,count);
        wonders=readWonders(in,count);
        volcanoes=Volcanoes.read(in,grid,seed);// R440: already raised into the stored height; the records are what it was
        // BASE LEVEL: the same closed basins as the planet that was built, and the discharge summed afresh the same way.
        var basins=new LakeGraph(grid,height,drainage,config.seaLevel());
        ClosedBasins.close(grid,drainage,basins,height,moisture,temperature,config.seaLevel());
        if(volcanoes!=null) volcanoes.bindMoisture(moisture);// VO-17b: the bare line reads the rain
        geology=new Geology(seed,grid,height,continental,age,uplift,boundary,moisture,temperature,drainage,strength,volcanoes);fumaroles=new Fumaroles(seed,grid,geology);lithology=new Lithology(seed,grid,geology,uplift,strength);
        scarp=new ScarpRim(seed,grid,height,foldScale,config.seaLevel());// --- escarpment retreat ---
        strata=new StrataField(seed,grid,lithology,foldScale,scarp);// --- bedding terrane: which country is layered ---
        lithology.bind(this::rockHeat,cell->strata.terrane(grid.face(cell),grid.u(cell),grid.v(cell)),cell->height[cell]);// R246: the painter reads climate and stepped country
        regional.bindDrainage(drainage,height,regionalHeight,moisture,geology);// R404: the ravines read catchment, climate and rock, before any river grades on them
        channelness=channelField(grid,drainage,basins,geology);orogens.bindChannels(RiverNetwork.channels(grid,drainage,basins,geology),drainage);
        long riverStart=System.nanoTime();
        rivers=new RiverNetwork(seed,grid,drainage,basins,geology,temperature,moisture,uplift,age,boundary,riverTerrain(),riverForm.headwaters(),riverForm.confluence());// RR-7 ramp: the headwaters switch; CONFLUENCE
        riverNetworkNanos=System.nanoTime()-riverStart;
        lakes=basins.withHydraulicGrades(rivers.nodeGrades(),height);floodplain=floodplainField(grid,rivers);closedLakes=closedLakes(grid,lakes,drainage);
        overbankSupply=overbankSupplyField();
        // Applied by the sampler only: the coarse height field keeps feeding drainage, geology, sediment and
        // the land/ocean classification exactly as before, so bathymetry cannot move a coastline. It is built
        // before landmarks because submarine forms must be sized against the floor the sampler will actually
        // produce, which the remap raises well above the coarse value in deep water.
        oceanFloor=new OceanFloor(seed,grid,tectonics,height,continental,age,boundary,temperature,circulation,drainage,rivers,regionalHeight);
        deltas=new Deltas(seed,grid,drainage,rivers,lakes,height,this::macroSurface);
        long channelStart=System.nanoTime();
        channels=ChannelLayer.build(grid,rivers,riverForm,drainage.accumulation);// RR-1 build: stage 1, after the last wideScan writer (deltas) and before landmarks
        channelsNanos=System.nanoTime()-channelStart;
        fans=new AlluvialFans(grid,drainage,rivers,lakes,height);
        relief=reliefField(grid,height);typicalRelief=meanLandRelief(grid,relief,height,config.seaLevel());
        channelsBeforeLandmarks=channels!=null;
        landmarks=new Landmarks(seed,grid,drainage,lakes,geology,rivers,oceanFloor,height,moisture,uplift,continental,age,relief,orogens);
        // R381. The tepuis, beside the landmarks and for the same reason: a form the sampler raises, sited from coarse
        // fields alone so it can never ask the sampler for a column while the sampler is asking it for a height.
        tepuis=new Tepuis(this,height,moisture,temperature,uplift,age,relief,drainage,lakes,rivers);
        // R382. The tower karst, beside the tepuis and for the same reason: the sampler plans its plain and raises its
        // towers, so it too is sited from coarse fields alone and can never ask the sampler for a column.
        towerKarst=new TowerKarst(this,height,moisture,temperature,uplift,relief,rivers,lakes);
        // --- coasts package: derived on load from persisted height, temperature and moisture alone ---
        float[] exposure=Coasts.exposure(grid,height);
        shoreForms=new ShoreForms(seed,grid,tectonics,height,exposure,temperature,circulation,geology,drainage,rivers,deltas,oceanFloor,landmarks);
        transport=new SedimentTransport(grid,drainage,geology,height,moisture,temperature,circulation,oceanFloor,exposure,shoreForms,deltas);
        coasts=new Coasts(seed,grid,height,exposure,temperature,moisture,geology,drainage,rivers,deltas,transport,shoreForms,oceanFloor);
        stackCrowns=taperedSeaStacks?landmarks.stackCrowns(this):null;
        terraces=raisedShores?new RaisedShores(this):null;
        // --- end coasts ---
        // VF-2a/2b: the valley-floor tables, in both paths, once the landforms the uncarved ground is made of exist (the build-order guard of
        // the UNCARVED reader: fans, shore forms and coasts come after the channel layer). Nothing reads the tables during construction.
        long floorsStart=System.nanoTime();
        valleyFloors=riverForm.valleyFloors()?buildValleyFloors(ValleyFloorOptions.DEFAULT,null):null;
        valleyFloorsNanos=valleyFloors==null?0:System.nanoTime()-floorsStart;
        enableSmallMeanders();// RT-25a: the L1 meander cache of small streams, on the floors just built
        if(riverForm.headwaters()) channels.registerSource(new org.realisticworldgen.planet.riverform.Headwaters(seed,grid,drainage,rivers,moisture,this::groundForProfile));// RR-8b: the rills above the heads
        channels.finish(grid,config.cellWidth(),(f,u,v)->uncarved(f,u,v,true));// RR-8a: stage 2, the LAST statement before the model is ready; the uncarved ground can be sampled
        rivers.attachBraid(()->BraidPlan.build(this));// RT-19: the braid plan, built on the first braided column from the finished planet (stored fields only)
        creationNanos=System.nanoTime()-start;
    }
    private static float[] readField(DataInput in,int count,float min,float max) throws IOException {
        float[] field=new float[count];
        for(int i=0;i<count;i++) {
            field[i]=in.readFloat();
            if(!Float.isFinite(field[i])||field[i]<min||field[i]>max) throw new IOException("Invalid stored field value at "+i);
        }
        return field;
    }
    /** Bounded decoding, like every other field in the snapshot: a corrupt or hostile file must be refused
     *  rather than allocate on a length it chose or index an array with a number it chose. There is at most
     *  one wonder per kind by construction, so the count has a hard ceiling to check against. */
    private static java.util.List<Wonders.Wonder> readWonders(DataInput in,int count) throws IOException {
        int n=in.readInt();
        var kinds=Wonders.Kind.values();
        if(n<0||n>kinds.length) throw new IOException("Invalid stored wonder count "+n);
        var wonders=new java.util.ArrayList<Wonders.Wonder>(n);
        for(int w=0;w<n;w++) {
            int kind=in.readByte(),cell=in.readInt();
            if(kind<0||kind>=kinds.length||cell<0||cell>=count) throw new IOException("Invalid stored wonder at "+w);
            double halfLength=in.readDouble(),halfWidth=in.readDouble(),bearing=in.readDouble();
            double drop=in.readDouble(),rise=in.readDouble();
            if(!(halfLength>0)||!(halfWidth>0)||!Double.isFinite(bearing)||!Double.isFinite(drop)||!Double.isFinite(rise))
                throw new IOException("Invalid stored wonder geometry at "+w);
            wonders.add(new Wonders.Wonder(kinds[kind],cell,halfLength,halfWidth,bearing,drop,rise));
        }
        return java.util.List.copyOf(wonders);
    }
    void writeFields(DataOutput out) throws IOException {
        out.writeInt(grid.count);
        for(float[] field:new float[][]{height,temperature,moisture,age,continental,uplift,regionalHeight})
            for(float value:field) out.writeFloat(value);
        for(int i=0;i<grid.count;i++) {out.writeShort(plate[i]);out.writeByte(boundary[i]);out.writeByte(sediment[i]);out.writeShort(structuralEdge[i]);}
        for(float value:foldScale) out.writeFloat(value);// tectonic landforms
        for(float value:deposit) out.writeFloat(value);// R406
        for(float value:talus) out.writeFloat(value);// R410
        for(float value:reliefKeep) out.writeFloat(value);// R405, the relief the erosion cut
        for(float value:reliefLift) out.writeFloat(value);
        for(float value:load) out.writeFloat(value);// RT-3, the sediment that arrived at each reach
        for(float value:carry) out.writeFloat(value);// RT-3, what the reach could pass on
        drainage.write(out);
        // A handful of records, written in full rather than re-derived, because the selection that produced
        // them screened the height field as it was BEFORE they were cut and the field above is the one after.
        out.writeInt(wonders.size());
        for(var wonder:wonders) {
            out.writeByte(wonder.kind().ordinal());out.writeInt(wonder.cell());
            out.writeDouble(wonder.halfLength());out.writeDouble(wonder.halfWidth());out.writeDouble(wonder.bearing());
            out.writeDouble(wonder.drop());out.writeDouble(wonder.rise());
        }
        volcanoes.write(out);// R440
    }
    /** Metres of cooling per metre of elevation. Exposed because it is baked into the temperature field and
     *  so has to be subtracted back out by anything checking that field for smoothness; a test holding its
     *  own copy of this number tests the climate the model used to have. */
    public static final double LAPSE_PER_METRE=.0045;
    /** Base temperature and precipitation from the CURRENT height field.
     *
     *  Idempotent and safe to run more than once, which it has to be: both fields depend on elevation, so
     *  anything that moves the coarse terrain afterwards leaves them describing ground that is no longer
     *  there. Ocean warmth and maritime delivery are deliberately NOT here — they are applied once, later,
     *  on top of whatever this produced, and running them twice would double their effect. */
    /** Base temperature before the field is clamped and before the ocean moves any heat.
     *
     *  Public and recomputed rather than stored, because it answers a question the stored field cannot: the
     *  lapse rate spans 2.7 units across the terrain range and the field is only 2 units wide, so high cold
     *  ground CLIPS at -1 and the stored value there no longer carries the full lapse. Anything reasoning
     *  about the lapse — the smoothness contract in SamplerContractTests is the one that does — has to be
     *  able to tell a clipped cell from an unclipped one, and after the ocean adds its warmth the stored
     *  value is back inside the range and looks untouched. Recomputing from stored height rather than
     *  recording a flag means this works identically on a reloaded planet. */
    public double baseTemperature(int cell) {
        return regionalTemperature(grid.face(cell),grid.u(cell),grid.v(cell))
                -Math.max(0,height[cell]-config.seaLevel())*LAPSE_PER_METRE;
    }
    /** True where the lapse drove the base past the field's floor or ceiling, so the stored temperature does
     *  not carry the whole elevation response and the residual identity does not hold. */
    public boolean lapseClipped(int cell) {
        double base=baseTemperature(cell);return base<=-1||base>=1;
    }
    private void deriveClimate() {
        for(int i=0;i<grid.count;i++) {
            double u=grid.u(i),v=grid.v(i);int face=grid.face(i);
            temperature[i]=(float)Noise.clamp(baseTemperature(i),-1,1);
            // Orographic lift and its shadow. The magnitude is deliberately large — a real rain shadow across
            // a major range is close to total, which is how the Atacama and the Great Basin exist — but it
            // has to be EARNED by a barrier. Dividing by 70 saturated this term at about 38 m of rise across
            // the upwind sample, which on a large preset is a kilometre, so a one-and-a-half percent grade
            // already cast a full desert shadow and slope aspect decided the climate of every hill. Requiring
            // roughly a hundred metres of barrier keeps the drama where a mountain range earns it.
            moisture[i]=(float)Noise.clamp(regionalMoisture(face,u,v,continental[i])+orographicLift(i),.04,1);
        }
    }
    private double fieldNoise(long s,int face,double u,double v,double frequency) { return fieldNoise(config,s,face,u,v,frequency); }
    /** Coherent noise over the planet's surface, seamless across cube faces and across a wrapped world's
     *  edges. Public and static because {@link MaterialBoundary} needs the SAME construction: a second copy
     *  would put a straight seam back along every face edge, which is the artefact it exists to remove. */
    public static double fieldNoise(PlanetConfig config,long s,int face,double u,double v,double frequency) {
        if(config.topology()==PlanetConfig.Topology.CUBE) {
            Vec3 p=CubeProjection.direction(face,u,v);
            return Noise.value(s,p.x()*frequency,p.y()*frequency,p.z()*frequency);
        }
        if(config.topology()==PlanetConfig.Topology.WRAPPED) {
            // Flat-torus noise: value and slope match at opposite edges, and nothing mirrors across the middle.
            // The two-term embedding it replaced was blind to the sign of one axis per term, and ran at pi times
            // the bounded plane's feature frequency; this one keeps the bounded scale (PeriodicNoise).
            return PeriodicNoise.torus(s,u,v,frequency);
        }
        return Noise.value(s,u*frequency,0,v*frequency);
    }
    public Sample sample(double blockX,double blockZ) {return sample(blockX,blockZ,null);}
    /** {@link #sample(double,double)} that also writes the column's owner slot (the winning channel entry, or
     *  {@link ChannelLayer#NO_OWNER}) into {@code ownerOut[0]}; the {@code ColumnCache} stores it beside the sample. */
    Sample sample(double blockX,double blockZ,long[] ownerOut) {
        // TOPOLOGY: a cube's six faces sit in block space as a net, and ground outside the net is the unfolded
        // neighbouring face (CubeAtlas.column). A bounded or wrapped plane is face 0 throughout.
        if(config.topology()==PlanetConfig.Topology.CUBE) {var p=CubeAtlas.columnCentre(config.side(),blockX,blockZ);return sampleFace(p.face(),p.u(),p.v(),true,true,true,true,ownerOut);}
        // Match ColumnCache on integer columns. Dividing before wrapping can round
        // two copies of a block differently on a non-power-of-two world.
        if(config.topology()==PlanetConfig.Topology.WRAPPED&&blockX==(int)blockX&&blockZ==(int)blockZ) {
            blockX=grid.wrapBlock((int)blockX);
            blockZ=grid.wrapBlock((int)blockZ);
        }
        return sampleFace(0,blockX*2/config.side(),blockZ*2/config.side(),true,true,true,true,ownerOut);
    }
    /** Least ratio of a column's distance to the PRE-MIGRATION body of any reach in range (below 1: inside such a body).
     *  Pure; called only for a ChannelBeltProbe observation. */
    private double beltLegacyRatio(int face,double gx,double gz) {
        double best=Double.POSITIVE_INFINITY;
        var span=channels.legacyCandidates(face,(int)Math.round(gx),(int)Math.round(gz));
        int[] cells=span.cells();
        for(int k=span.from();k<span.to();k++) {
            int from=cells[k];if(!rivers.contains(from))continue;
            // A migrated reach is judged on the legacy reference line Big keeps fixed (legacyPoint); a reach migration never touched keeps
            // the body it is served with (small-stream meanders included), which is what a neighbouring channel really occupies.
            boolean grown=rivers.migrated(from);
            long p=grown?rivers.legacyProject(from,gx,gz):rivers.project(from,gx,gz);
            double distance=StrictMath.sqrt(RiverNetwork.distanceSquared(p))*config.cellWidth(),t=RiverNetwork.parameter(p);
            double width=grown?rivers.effectiveWidth(from,rivers.legacyChannelWidth(from,t,distance))
                    :rivers.sampledEnvelope(from,t,rivers.channelWidth(from,t,distance));
            if(width>0)best=Math.min(best,distance/width);
        }
        return best;
    }
    /** R413: where a block column sits on its hillslope -- crest, midslope or foot, as continuous weights -- for the
     *  surface materials (R411). See {@link RegionalTerrain.Hillslope}. The same face, u and v the sampler reads, and the
     *  same coarse inputs it passes the regional displacement. */
    public RegionalTerrain.Hillslope hillslope(double blockX,double blockZ) {
        int face=0;double u=blockX*2/config.side(),v=blockZ*2/config.side();
        if(config.topology()==PlanetConfig.Topology.CUBE) {
            var p=CubeAtlas.columnCentre(config.side(),blockX,blockZ);
            var c=CubeProjection.canonical(p.face(),p.u(),p.v());face=c.face();u=c.u();v=c.v();
        } else if(config.topology()==PlanetConfig.Topology.WRAPPED) {u-=2*Math.floor((u+1)/2);v-=2*Math.floor((v+1)/2);}
        double macro=grid.interpolateCubic(height,face,u,v)-grid.interpolateCubic(regionalHeight,face,u,v);
        double up=grid.interpolate(uplift,face,u,v),old=grid.interpolate(age,face,u,v),channel=grid.interpolate(channelness,face,u,v);
        int cell=roundedCell(face,u,v);
        // R440: under an edifice the regional relief is damped by the edifice's own share, and its slope and ravines with it:
        // the flank is the volcano's.
        double keep=1-(volcanoes.reaches(cell)?volcanoes.at(cell,blockX,blockZ)[2]:0);
        RegionalTerrain.Hillslope h;
        if(!reliefCut[cell]) h=regional.hillslope(face,u,v,macro,up,old,channel);
        else {
            // R405: where the erosion cut the relief, read as the sampler reads it (relief): at the pedestal that built it, its
            // metres scaled by the share left. The position and its weights are shares and stand as they are.
            keep*=Noise.clamp(grid.interpolateCubic(reliefKeep,face,u,v),0,1);
            double lift=Math.max(0,grid.interpolateCubic(reliefLift,face,u,v));
            h=regional.hillslope(face,u,v,macro+lift,up,old,channel);
        }
        if(keep>=1) return h;
        return new RegionalTerrain.Hillslope(h.position(),h.crest(),h.midslope(),h.foot(),h.slope()*keep,h.ravineDepth()*keep,h.ravine()*keep);
    }
    /** Rock hardness at a block, interpolated across the coarse grid. Geology.at(x,z) answers with the CELL's
     *  rock, which is what a block-placing decision wants and the wrong thing to SHAPE ground with: a value that
     *  steps at a cell boundary prints that boundary into the terrain as a straight edge, and a straight edge is
     *  exactly what R168 forbids. Anything that turns hardness into relief reads it through here. */
    public double hardnessAt(double blockX,double blockZ) {
        if(config.topology()==PlanetConfig.Topology.CUBE) {
            var p=CubeAtlas.columnCentre(config.side(),blockX,blockZ);
            return grid.interpolate(geology.hardnessField(),p.face(),p.u(),p.v());
        }
        return grid.interpolate(geology.hardnessField(),0,blockX*2/config.side(),blockZ*2/config.side());
    }
    /** Deep cave springs remain native; shallow springs may feed an existing pool, never a free falling sheet. */
    public boolean acceptsWaterSpring(int x,int y,int z) {
        // R198: the river is the only water in a river cave. A spring in its walls pours a sheet across the dry
        // bank a player walks on, which is the floor of water this requirement exists to remove.
        var cave=caveRivers().column(x,z);
        if(cave!=null&&cave.carves()&&y>=cave.minY-2&&y<=cave.maxY+2) return false;
        // R242: nor in the walls of the recess behind a fall, which would pour a second sheet down its back.
        if(FallBlocks.recessed(this,x,y,z)) return false;
        var s=column(x,z);
        return y<=config.seaLevel()||y<s.height()-12||Double.isFinite(s.water())&&y<=Math.min(s.water(),s.riverWater())&&y>s.height();
    }
    /** Pool-riffle alternation at the observed ~6-width spacing, deepened at meander apexes, tapered at reach
     * joins so neighbouring reaches never disagree about the bed. Never shallower than a navigable channel.
     *
     * R414. The alternation was value noise at six half-widths, which pools and shallows at random rather than in turn,
     * and was read at the projection parameter that jumps at a polyline vertex. Now it is the reach's own rhythm: a pool
     * every five to seven channel widths where the wandering thalweg lies against a bank, a riffle where it crosses
     * (RiverNetwork.poolRiffle), boulder steps with a plunge pool under each on a steep reach (RiverNetwork.stepPool),
     * over the same range of depth as before, read at the non-jumping parameter by the caller. Only the bed moves, and
     * never shallower than the floor below, which is what keeps the core of a traced channel wet. A fall reach keeps
     * the old noise exactly: every plunge-pool formula is written against its bed. */
    private double channelDepth(int from,double t,double width) {return channelDepth(from,t,width,true);}
    /** {@code rhythm} false reads the bed as if the pool-riffle, step and thalweg factors were all 1 (tests: what the rhythm added). */
    private double channelDepth(int from,double t,double width,boolean rhythm) {
        double along=t*rivers.reachLength(from);
        double join=Noise.smooth(Noise.clamp(Math.min(t,1-t)/.08,0,1));
        // Inside a rapid's window the old alternation stands as it was, as on a fall reach: the rapid's rough bed, its
        // shallowing and its boulders (R396) are all written against it (RiverNetwork.rapidCalm).
        double noise=Noise.lerp(1,.62+.5*(1+Noise.value(seed*1013L+from*389L,along/(6*width),0,0)),join);
        double riffle=rivers.waterfall(from)!=null?noise
                :!rhythm?1:Noise.lerp(noise,Noise.lerp(1,rivers.poolRiffle(from,t)*rivers.stepPool(from,t),rivers.rhythmJoin(from,t)),rivers.rapidCalm(from,t));
        // The discharge and hydraulic width change by reach. Ease their depth terms over the
        // same final 8% as the noise fade. At a shared vertex both sides then use the receiving
        // section, even where the integer water surface drops by a block. Keep the continuous
        // pool and bend profiles at the actual station. Leave falls and rapid beds alone.
        double section=rivers.depthLimit(from),floor=channelDepthFloor(from);
        if(t>.92 && rivers.waterfall(from)==null && rivers.rapidCalm(from,1)==1) {
            int next=rivers.stemSuccessor(from);
            if(next>=0 && rivers.waterfall(next)==null && rivers.rapidCalm(next,0)==1) {
                double keep=1-(1-join)*rivers.rapidCalm(from,t);
                section=Noise.lerp(rivers.depthLimit(next),section,keep);
                floor=Noise.lerp(channelDepthFloor(next),floor,keep);
            }
        }
        double shaped=section*riffle*(1+.45*rivers.bend(from,t));
        double depth=Math.max(floor,shaped)+rivers.plungeDepth(from,t);
        // [rivers] A head fades in rather than starting as a pool: at the very top of an unfed reach the section
        // is one block of water over the bed, and it deepens to the full profile over the reach's first stretch.
        // RR-7 depth: with the headwaters switch on a head's depth follows its discharge, d ~ Q^.4 (3.5), instead of the fade.
        if(riverForm.headwaters()) return depth*rivers.headDepthFactor(from,t,depth);
        return Noise.lerp(Math.min(depth,RiverNetwork.HEAD_DEPTH),depth,rivers.headFade(from,t));
    }
    private double channelDepthFloor(int from) {
        return Math.min(2.8,.7+.32*Math.log1p(drainage.accumulation[from]));
    }
    /** Final depth used by the surface sampler at one non-fall river section, including its rapid shallowing.
     * Package authority for derived hydrology; keeping this beside {@link #channelDepth} prevents a second copy of the
     * bed formula drifting from generated terrain. */
    double riverChannelDepth(int from,double t,double width,double rapid) {return riverChannelDepth(from,t,width,rapid,true);}
    double riverChannelDepth(int from,double t,double width,double rapid,boolean rhythm) {
        double depth=channelDepth(from,t,width,rhythm);
        return rapid>0?Math.max(1.2,depth*(1-.55*rapid)):depth;
    }
    /** Local height range over a cell's neighbourhood; landmark suitability reads terrain roughness from it. */
    private static double meanLandRelief(PlanetGrid grid,float[] relief,float[] height,int seaLevel) {
        double total=0;int land=0;
        for(int i=0;i<relief.length;i++) if(height[i]>seaLevel) {total+=relief[i];land++;}
        return land>0?total/land:1;
    }
    private static float[] reliefField(PlanetGrid grid,float[] height) {
        float[] field=new float[grid.count];
        for(int i=0;i<grid.count;i++) {
            float low=Float.POSITIVE_INFINITY,high=Float.NEGATIVE_INFINITY;
            for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
                float h=height[grid.neighbor(i,dx,dz)];low=Math.min(low,h);high=Math.max(high,h);
            }
            field[i]=high-low;
        }
        return field;
    }
    /** Floodplain extent as a smooth cell field: bilinear interpolation keeps it continuous where the
     * nearest-reach winner flips, which a per-reach lookup cannot be. */
    private static float[] floodplainField(PlanetGrid grid,RiverNetwork rivers) {
        float[] field=new float[grid.count];
        for(int i=0;i<grid.count;i++) if(rivers.contains(i)) field[i]=(float)rivers.floodiness(i);
        return field;
    }
    /** Sediment-supported overbank deposition is a continuous cell field, like floodplain extent.
     * The network's immutable measured shoulder relief supplies confinement, as it already does
     * for hydraulic geometry. ValleyFloors cannot be an input: their ground reader can sample the
     * river bank while constructing landforms. This complete field therefore precedes those readers,
     * with the same authority during construction and after it. No live curve/cache is read. */
    private float[] overbankSupplyField() {
        float[] field=new float[grid.count];
        for(int from=0;from<grid.count;from++) if(rivers.contains(from))
            field[from]=(float)RiverNetwork.leveeSupport(load[from],carry[from],deposit[from],
                    RiverNetwork.leveeOpenFraction(rivers.relief(from),uplift[from]));
        return field;
    }
    /** Package-visible for bank diagnostics; bilinear interpolation has no nearest-owner switch. */
    double overbankSupport(int face,double u,double v) {return grid.interpolate(overbankSupply,face,u,v);}
    /** Active reaches replace gully dissection: creases must grade into the river valley, never undercut its water grade. */
    private static float[] channelField(PlanetGrid grid,Drainage drainage,LakeGraph lakes,Geology geology) {
        float[] channel=new float[grid.count];boolean[] traced=RiverNetwork.channels(grid,drainage,lakes,geology);
        for(int i=0;i<grid.count;i++) {
            int to=drainage.downstream(i);
            if(traced[i]) {channel[i]=1;channel[to]=1;}
        }
        return channel;
    }
    /** VF-2a. Builds the valley-floor tables from the fields fixed before the channel layer ({@code order} null is ascending slot
     *  order; any permutation gives the same tables). Both constructors call it; tests and tools call it again to compare. */
    /** RT-25a. TEST/TOOL SWITCH (the before side of the pictures, the revert proofs): false builds the planet with the legacy swing only. */
    public static volatile boolean smallMeanders=true;
    /** RT-R11. TEST/TOOL SWITCH: false is RT-25a alone (its width gate and slope gate, no width law); true serves the L1 run on every reach up to
     *  {@code SmallMeanders.roundedWidth} (rounded corners, irregular low bends, the width law). Read when the cache is built. */
    public static volatile boolean roundedChannels=true;
    /** RT-25a. Turns on the per-segment L1 cache of small-stream meanders (design 4.1a) in {@link RiverNetwork}; needs the valley-floor
     *  tables (the floor edge F is one of L1's four field terms). Reads stored fields only, so a reloaded planet serves the same bends. */
    private void enableSmallMeanders() {
        if(!smallMeanders||valleyFloors==null) return;
        var tables=valleyFloors;int n=grid.n;double cw=config.cellWidth();
        java.util.function.ToDoubleBiFunction<float[],double[]> read=(field,at)->grid.interpolate(field,0,(at[0]/cw+.5)*2/n-1,(at[1]/cw+.5)*2/n-1);
        float[] hard=geology.hardnessField();
        rivers.enableSmallMeanders(new SmallMeanders.Bank() {
            public double hardness(double x,double z) {return read.applyAsDouble(hard,new double[]{x,z});}
            public double deposit(double x,double z) {return read.applyAsDouble(deposit,new double[]{x,z});}
            public double moisture(double x,double z) {return read.applyAsDouble(moisture,new double[]{x,z});}
            public double temperature(double x,double z) {return (read.applyAsDouble(temperature,new double[]{x,z})+1)*.5;}
            public double sedimentSupply(double x,double z) {
                double[] at={x,z};return FluvialErosion.saturation(read.applyAsDouble(load,at),read.applyAsDouble(carry,at));
            }
        },(cell,t,side)->{
            int slot=tables.slotOf(cell);if(slot<0) return 0;
            double at=Noise.clamp(t,0,1)*(ValleyFloors.STATIONS-1);int low=Math.min(ValleyFloors.STATIONS-2,(int)at);
            return Noise.lerp(tables.f(slot,low,side),tables.f(slot,low+1,side),at-low);
        });
    }
    ValleyFloors buildValleyFloors(ValleyFloorOptions options,int[] order) {
        return buildValleyFloors(options,order,ValleyFloors.READER);
    }
    ValleyFloors buildValleyFloors(ValleyFloorOptions options,int[] order,ValleyFloors.Reader reader) {
        return ValleyFloors.build(valleyFloorInputs(reader),options,order);
    }
    /** VF-2a/2b: what the floor tables read, with the production reader (tests and tools build walkers and indexes from the same inputs). */
    ValleyFloors.Inputs valleyFloorInputs() {
        return valleyFloorInputs(ValleyFloors.READER);
    }
    ValleyFloors.Inputs valleyFloorInputs(ValleyFloors.Reader reader) {
        var terrain=reader==ValleyFloors.Reader.UNCARVED?uncarvedTerrain():riverTerrain();
        return new ValleyFloors.Inputs(grid,drainage,rivers,lakes,terrain,geology.hardnessField(),deposit,uplift,height,load,carry);
    }
    /** VF-2b: the ground before any river valley is cut ({@link #uncarved}) as the floor walk's reader. It is made of landforms that are
     *  built after the channel layer, so reading it earlier than the end of construction is a build-order error and throws (as the
     *  RRF 3.4 order guard does). */
    private RiverNetwork.Terrain uncarvedTerrain() {
        return uncarvedTerrain(()->fans!=null&&shoreForms!=null&&coasts!=null&&landmarks!=null);
    }
    RiverNetwork.Terrain uncarvedTerrain(java.util.function.BooleanSupplier landformsBuilt) {
        return (face,u,v)->{
            if(!landformsBuilt.getAsBoolean())
                throw new IllegalStateException("ValleyFloors UNCARVED reader used before the landforms were built (build-order guard)");
            return uncarved(face,u,v,true);
        };
    }
    /** The surface the rivers grade on, and where their heads begin: Orogens places a head on its massif's flank, the
     *  same place its valley cut is centred on (R240, second pass). */
    private RiverNetwork.Terrain riverTerrain() {
        return new RiverNetwork.Terrain() {
            @Override public double height(int face,double u,double v) {return regionalSurface(face,u,v);}
            @Override public double[] headStart(int cell,double gx,double gz,double tx,double tz) {return orogens.headStart(cell,gx,gz,tx,tz);}
        };
    }
    /** R252. The macro surface with the sea floor the bathymetry makes of it, less the regional relief: what a delta's
     *  channel is traced over. At the waterline the regional displacement is all but zero (RegionalTerrain calms the coast
     *  band), so this finds the same water as the full surface at a fraction of the cost, which matters for a pass that
     *  reads it at every step of every channel of every delta; and it carries the shelf, or a channel traced to the coarse
     *  field's depth runs on as a groove across a floor the remap has raised to a metre of water. */
    double macroSurface(int face,double u,double v) {
        double macro=grid.interpolateCubic(height,face,u,v)-grid.interpolateCubic(regionalHeight,face,u,v);
        return macro+oceanFloor.relief(face,u,v,macro);
    }
    double regionalSurface(int face,double u,double v) {
        double macro=grid.interpolateCubic(height,face,u,v)-grid.interpolateCubic(regionalHeight,face,u,v);
        double gx=(u+1)*grid.n*.5-.5,gz=(v+1)*grid.n*.5-.5;
        // R440: with the edifice, so a river graded off a cone grades on the cone the sampler draws.
        return Noise.clamp(floorSoft(macro+ground(roundedCell(face,u,v),face,u,v,gx,gz,macro,grid.interpolate(uplift,face,u,v),grid.interpolate(age,face,u,v),
                grid.interpolate(channelness,face,u,v),1)[0]),MIN_TERRAIN_Y,MAX_TERRAIN_Y);
    }
    /** R440. Whether a column inside a lava field is a kipuka: ground the plain flowed round because it stood higher than
     *  the level the lava flooded to. It keeps the soil and the plants its climate gives it. */
    public boolean kipuka(double blockX,double blockZ) {
        var p=grid.facePoint(blockX,blockZ);int face=p.face();double u=p.u(),v=p.v();
        double gx=(u+1)*grid.n*.5-.5,gz=(v+1)*grid.n*.5-.5;
        int cell=grid.index(face,(int)Math.round(gx),(int)Math.round(gz));
        if(!volcanoes.reaches(cell)) return false;
        double[] block=grid.block(face,gx,gz),edifice=volcanoes.at(cell,block[0],block[1]);
        if(edifice[4]<=.5) return false;
        double macro=grid.interpolateCubic(height,face,u,v)-grid.interpolateCubic(regionalHeight,face,u,v);
        double ground=relief(cell,face,u,v,macro,grid.interpolate(uplift,face,u,v),grid.interpolate(age,face,u,v),
                grid.interpolate(channelness,face,u,v),1)*(1-edifice[2]);
        return ground>edifice[3]+.5;
    }
    /** The ground over the macro surface: the regional relief (R405's, where the erosion cut it), and on a volcano the edifice
     *  with that relief damped under it (R440). {offset, damping}: the metres to add to the macro surface and the share of
     *  the regional relief the edifice replaced, which the landmark, scarp and bedding terms below it are damped by too.
     *  Continuous: the edifice's form and its damping are, and the body it subtracts is the same cubic interpolation of the
     *  same field the coarse height carries. */
    private double[] ground(int cell,int face,double u,double v,double gx,double gz,double macro,double up,double old,double channel,double texturing) {
        double displacement=relief(cell,face,u,v,macro,up,old,channel,texturing);
        if(!volcanoes.reaches(cell)) return new double[]{displacement,0};
        double[] block=grid.block(face,gx,gz),edifice=volcanoes.at(cell,block[0],block[1]);
        double ground=displacement*(1-edifice[2]),body=grid.interpolateCubic(volcanoes.body(),face,u,v);
        // A lava field floods the regional relief to its sheet and leaves what stands higher poking through it.
        if(edifice[4]>0) ground+=edifice[4]*Noise.clamp(edifice[3]-ground,0,Volcanoes.FIELD_FILL);
        return new double[]{ground+edifice[0]-body,edifice[2]};
    }
    /** How strongly the bedding transform steps the column at these block coordinates: 0 is smooth rock and
     *  1 is full bench-and-riser country, the mesa and badlands form. Continuous in x and z — it is built from
     *  interpolated fields, never from a per-cell class — so a biome placed on a threshold of it has a smooth
     *  edge rather than a cell wall, and the biome mask and the terrain form agree by construction (R169). */
    public double beddingStrength(double blockX,double blockZ) {
        return beddingStrength(blockX,blockZ,sample(blockX,blockZ).height());
    }
    /** The same field for a caller that already has the column's surface height, which is every caller in a
     *  hot path: the biome source asks this of a column it has just sampled, and the resample above is the
     *  single most expensive thing in the model. One definition either way - the height is the only thing
     *  the two forms differ by, and it is the height of the same column. */
    public double beddingStrength(double blockX,double blockZ,double height) {
        int face=0;double u,v;
        if(config.topology()==PlanetConfig.Topology.CUBE) {
            var p=CubeAtlas.columnCentre(config.side(),blockX,blockZ);face=p.face();u=p.u();v=p.v();
        } else {u=blockX*2/config.side();v=blockZ*2/config.side();}
        // R440: damped under an edifice exactly as the sampler damps the benches there, so the mask and the form agree.
        int cell=grid.cellAt(blockX,blockZ);
        double damping=volcanoes.reaches(cell)?volcanoes.at(cell,blockX,blockZ)[2]:0;
        return regional.beddingStrength(height,config.seaLevel(),strata.terrane(face,u,v)*(1-damping));
    }
    public Sample column(int x,int z) { return columns.get(x,z,this); }
    /** RR-11a, 5.1: the channel entry that owns the block column (the winner of the one owner scan), read from the owner slot
     *  beside the cached sample, or {@link ChannelLayer#NO_OWNER}. A legacy entry is its reach id. */
    public long channelOwner(int x,int z) { return columns.owner(x,z,this); }
    /** Whether the column lies at least {@code widths} channel widths from every channel. For a legacy winner the reported
     *  {@code channelDistance} is the true ratio at any size, so the test is exact. An overlay winner reports at most
     *  {@link ChannelLayer#REPORT_CAP} (5.4), so for {@code widths} above the cap, once the report reaches the cap, the answer is the
     *  distance from the column to the winner's built box ({@link ChannelLayer#boxDistanceMetres}) against {@code widths} of its widest
     *  effective width. RR-11a decision for {@code ObsidianFlows}, the one reader found testing a threshold (8) above the cap. */
    public boolean channelClear(int x,int z,double widths) {
        var s=column(x,z);double reported=s.channelDistance();
        if(reported>=widths) return true;
        if(reported<ChannelLayer.REPORT_CAP) return false;// below the cap the report is the true ratio
        long e=columns.owner(x,z,this);
        if(e==ChannelLayer.NO_OWNER||!ChannelLayer.overlay(e)) return false;// a legacy winner reports the true ratio: exact
        if(RiverFeatures.isRill(e)) return false;// a rill key is a feature tag, not an index entry: it has no box (and reports below the cap)
        var p=grid.facePoint(x,z);
        double gx=(p.u()+1)*grid.n*.5-.5,gz=(p.v()+1)*grid.n*.5-.5;
        return channels.boxDistanceMetres(e,gx,gz,config.cellWidth())>=widths*channels.index().maxWidth(e);
    }
    /** Fast atlas overview at a block column. The relief and climate are interpolated from the final global fields, while
     *  the river test still follows the traced centreline closely enough to draw a line rather than a whole coarse cell. */
    public Overview overview(double blockX,double blockZ) {
        var point=grid.facePoint(blockX,blockZ);
        int face=point.face();double u=point.u(),v=point.v();
        double gx=(u+1)*grid.n*.5-.5,gz=(v+1)*grid.n*.5-.5;
        int cell=grid.index(face,(int)Math.round(gx),(int)Math.round(gz));
        double h=Noise.clamp(grid.interpolateCubic(height,face,u,v),MIN_TERRAIN_Y,MAX_TERRAIN_Y);
        var channel=overviewChannel(face,gx,gz);
        double water=h<=config.seaLevel()?config.seaLevel():Double.NEGATIVE_INFINITY;
        boolean river=channel.ratio()<1.25&&channel.water()>config.seaLevel();
        if(channel.ratio()<1&&channel.water()>h) water=Math.max(water,channel.water());
        double lakeWater=lakes.water(grid,face,gx,gz,h);
        if(Double.isFinite(lakeWater)&&lakeWater>h) water=Math.max(water,lakeWater);
        boolean lake=!river&&Double.isFinite(lakeWater)&&lakeWater>h&&lakeWater>config.seaLevel();
        int material=MaterialBoundary.cell(grid,seed,face,gx,gz);
        return new Overview(h,water,grid.interpolate(temperature,face,u,v),grid.interpolate(moisture,face,u,v),
                grid.interpolate(age,face,u,v),grid.interpolate(uplift,face,u,v),channel.flow(),drainage.basin[cell],
                plate[cell],SEDIMENTS[sediment[material]],grid.interpolate(circulation.currentXField(),face,u,v),
                grid.interpolate(circulation.currentZField(),face,u,v),geology.province(material).ordinal(),boundary[cell],river,lake);
    }
    private record OverviewChannel(double ratio,double water,double flow) {}
    private OverviewChannel overviewChannel(int face,double gx,double gz) {
        // RR-11a: the same owner function as the sampler, in its thin form (argmin, the winner's water and discharge).
        var o=OwnerScan.scan(channels,face,(int)Math.round(gx),(int)Math.round(gz),gx,gz,config.cellWidth(),seed,0,0,false);
        double water=o.found?Math.floor(channels.gradeAt(o.entry,o.projection,gx,gz)):Double.NEGATIVE_INFINITY;
        return new OverviewChannel(o.nearest,water,o.flow);
    }
    /** The shared column cache, exposed for its size and hit counters; see ColumnCache for configuration. */
    public ColumnCache columnCache() { return columns; }
    /** The biome field at landscape scale. Built lazily and once: it costs one pass over the coarse grid and
     *  two float arrays, which is wasted on a planet nothing ever asks a biome of - the map renderers, the
     *  benchmark and most of the terrain tests never do. Nothing here changes any height, water or material,
     *  so a planet that never calls this generates exactly the terrain it did before. */
    private volatile Ecoregions ecoregions;
    /** R246. How hot and arid a coarse cell's country is for its rock, 0 to 1: {@link Lithology#heat} of the ecoregion
     *  thermal coordinate at sea level (a range is not made of different rock because it is tall) and of its aridity
     *  from the stored moisture. Read once per cell by the lithology, on first use. */
    double rockHeat(int cell) {
        var eco=ecoregions();int face=grid.face(cell);double u=grid.u(cell),v=grid.v(cell);
        return Lithology.heat(eco.thermal(face,u,v,config.seaLevel()),eco.aridity(face,u,v,moisture[cell],continental[cell]));
    }
    public Ecoregions ecoregions() {
        Ecoregions built=ecoregions;
        if(built==null) synchronized(this) {
            built=ecoregions;
            // A race can build this twice, which is wasted work and nothing worse: it is derived
            // deterministically from fields that are already final, so both copies answer identically.
            if(built==null) ecoregions=built=timed("Ecoregions",()->new Ecoregions(this));
        }
        return built;
    }
    /** R198. The underground rivers of karst country. Lazy for the same reason the ecoregions are, and built tile
     *  by tile on demand inside that: a river is walked from terrain samples, which costs milliseconds, and only
     *  the ground a player actually visits should pay it. Derived from fields a restored planet rebuilds
     *  identically, so none of it is saved, and nothing here moves a column the sampler returns. */
    private volatile CaveRivers caveRivers;
    // WaterTable may be building on another thread under the lithology lock. Its first rock
    // profile calls rockHeat -> ecoregions, which needs the model monitor. Never wait for
    // either dependency while holding that monitor.
    private final Object caveRiversLock=new Object();
    public CaveRivers caveRivers() {
        CaveRivers built=caveRivers;
        if(built==null) synchronized(caveRiversLock) {
            built=caveRivers;
            if(built==null) caveRivers=built=timed("CaveRivers",()->new CaveRivers(this));
        }
        return built;
    }
    /** R203 and R229. Which lakes are soda lakes, and the form each takes: the shelf and basin of its bed, its shore
     *  band and the cone islands of a volcanic one. Lazy for the ecoregions' reason, but held on its own lock,
     *  because the sampler reads it: a thread building the ecoregions under the model's lock samples columns, and
     *  a column must not wait on that lock for this. Built from final coarse fields and the unformed surface
     *  ({@link #sampleUnformed}), never from {@link #column}, so building it cannot recurse into itself. */
    private volatile SodaLakes sodaLakes;
    private final Object sodaLock=new Object();
    public SodaLakes sodaLakes() {
        SodaLakes built=sodaLakes;
        if(built==null) synchronized(sodaLock) {
            built=sodaLakes;
            if(built==null) sodaLakes=built=timed("SodaLakes",()->new SodaLakes(this));
        }
        return built;
    }
    /** What is derived from this planet and held beside it, by class: Sands, the kelp forests, the ice shelves and the
     *  other landforms built once over a finished planet. HELD HERE, ON THE PLANET, AND NOT IN A STATIC {@code WeakHashMap}
     *  KEYED BY IT, because that map never lets go: its value refers to its key (every one of these keeps its model), a value
     *  is held strongly by the map, so the key is always reachable and the entry is never cleared. A static weak map keyed by
     *  the planet and holding something that holds the planet is a strong map, and every planet a test builds stayed in
     *  the heap for the life of the JVM. Here the cycle is planet to derived to planet, which the collector frees together. */
    private final DerivedCache derived=new DerivedCache();
    /** The derived object of this kind, or null if none has been built. */
    public <T> T derived(Class<T> kind) {return derived.get(kind);}
    /** Keeps {@code built} as this planet's derived object of this kind unless another thread got there first, and
     *  returns the one kept. */
    public <T> T derive(Class<T> kind,T built) {return derived.putIfAbsent(kind,built);}
    /** Constructs an expensive derived field once. Dependencies must form an acyclic graph; this helper takes no
     *  model-wide monitor and runs no factory inside a map callback. Unrelated types may still build concurrently. */
    public <T> T deriveOnce(Class<T> kind,java.util.function.Supplier<? extends T> factory) {
        return derived.getOrBuild(kind,()->{
            var progress=PlanetProgress.current();
            if(progress!=null&&(progress.closed()||progress.grid!=grid)) progress=null;
            String activity=switch(kind.getSimpleName()) {
                case "SolubleBeds" -> "soluble rock layers";
                case "WaterTable" -> "groundwater";
                case "MechanicalCaves" -> "rockfall and fracture caves";
                case "DeepCaveSources" -> "deep cave water sources";
                case "HypogeneCaves" -> "hypogene caves";
                default -> "terrain";
            };
            if(progress!=null) progress.constructionStarted(activity);
            try {return factory.get();}
            finally {if(progress!=null) progress.constructionFinished(activity);}
        });
    }
    /** RIVER-TYPES-V2 RT-4: the type of every river station (17 per reach), built on first use from the finished planet (a pure function
     *  of its stored fields, so a fresh planet and one read back from a snapshot hold equal stores). Lazy because the GEOTHERMAL rule
     *  reads {@link #sulfurFlats()} and {@link #geyserBasins()}, which are built from finished columns. Nothing in generation changes
     *  terrain from it: only the bed-painter dispatch and the commands read it. */
    private volatile RiverTypes riverTypes;
    private final Object riverTypesLock=new Object();
    public RiverTypes riverTypes() {
        RiverTypes built=riverTypes;
        if(built==null) synchronized(riverTypesLock) {
            built=riverTypes;
            if(built==null) riverTypes=built=timed("RiverTypes",()->RiverTypes.build(this));
        }
        return built;
    }
    /** RIVER-TYPES-V2 RT-11a: the swallets the karst authority committed, per reach, with their water budget (a pure function of the
     *  finished planet, so a fresh planet and one read back from a snapshot hold equal records; lazy because the cave solver reads
     *  finished columns, which is why it is no field of either constructor). {@code RiverTypeStations} reads it as the {@code swallet}
     *  input of the type law. Changes no terrain. */
    public KarstSwallets karstSwallets() {return KarstSwallets.of(this);}
    /** RT-11a: the karst river stages (cross sections of the reaches below each committed swallet and their rating), with the
     *  swallets. Evidence for RT-11b; changes no terrain. */
    public KarstStages karstStages() {return KarstStages.of(this);}
    /** R205. The sulfur and acid flats: the hydrothermal fields in arid basins over geothermal heat. Lazy for the soda
     *  lakes' reason, on its own lock. Not terrain: the sampler never reads it, so it is built from finished columns
     *  ({@link #column}) and the soda lakes, whose shores it gives way to. */
    private volatile SulfurFlats sulfurFlats;
    private final Object sulfurLock=new Object();
    public SulfurFlats sulfurFlats() {
        SulfurFlats built=sulfurFlats;
        if(built==null) synchronized(sulfurLock) {
            built=sulfurFlats;
            if(built==null) sulfurFlats=built=timed("SulfurFlats",()->new SulfurFlats(this));
        }
        return built;
    }
    /** R207. The blue holes: collapse sinkholes in the shallow carbonate banks. Lazy for the soda lakes' reason, on its own
     *  lock. Not terrain the sampler returns: the generator cuts them into the chunk after the fill, so they are built from
     *  finished columns ({@link #column}) and never read by the sampler. */
    private volatile BlueHoles blueHoles;
    private final Object blueHoleLock=new Object();
    public BlueHoles blueHoles() {
        BlueHoles built=blueHoles;
        if(built==null) synchronized(blueHoleLock) {
            built=blueHoles;
            if(built==null) blueHoles=built=timed("BlueHoles",()->new BlueHoles(this));
        }
        return built;
    }
    /** R217. The brine pools in the salt-bearing hollows of the deep continental margins. Lazy for the blue holes' reason, on
     *  its own lock: never read by the sampler, sited from the coarse salt field and laid out over finished columns
     *  ({@link #column}). */
    private volatile BrinePools brinePools;
    private final Object brinePoolLock=new Object();
    public BrinePools brinePools() {
        BrinePools built=brinePools;
        if(built==null) synchronized(brinePoolLock) {
            built=brinePools;
            if(built==null) brinePools=built=timed("BrinePools",()->new BrinePools(this));
        }
        return built;
    }
    /** R206. The travertine terraces: hot carbonate springs' aprons stepped down hillsides. Lazy for the sulfur flats'
     *  reason, on its own lock: never read by the sampler, built from finished columns ({@link #column}). */
    private volatile TravertineTerraces travertineTerraces;
    private final Object travertineLock=new Object();
    public TravertineTerraces travertineTerraces() {
        TravertineTerraces built=travertineTerraces;
        if(built==null) synchronized(travertineLock) {
            built=travertineTerraces;
            if(built==null) travertineTerraces=built=timed("TravertineTerraces",()->new TravertineTerraces(this));
        }
        return built;
    }
    /** R231. The hot springs: clusters of hot mineral pools flooded into the ground's own hollows over geothermal heat. Lazy
     *  for the travertine terraces' reason, on its own lock: never read by the sampler, built from finished columns
     *  ({@link #column}). Its siting reads the terraces and the geyser basins, which a spring gives way to, so it is built
     *  after them. */
    private volatile HotSprings hotSprings;
    private final Object hotSpringLock=new Object();
    HotSprings springQueries() {
        HotSprings built=hotSprings;
        if(built!=null) return built;
        return config.topology()==PlanetConfig.Topology.BOUNDED?springIndex():hotSprings();
    }
    private HotSprings springIndex() {
        return deriveOnce(HotSprings.class,()->new HotSprings(this));
    }
    public HotSprings hotSprings() {
        HotSprings built=hotSprings;
        if(built==null&&Thread.holdsLock(hotSpringLock)) throw new IllegalStateException("recursive hot spring placement");
        if(built==null) synchronized(hotSpringLock) {
            built=hotSprings;
            if(built==null) hotSprings=built=timed("HotSprings",()->springIndex().finish());
        }
        return built;
    }
    /** R269. The limnic lakes: deep, enclosed crater lakes over a gas source, and the heavy carbon dioxide lying in the
     *  hollows down-valley of each. Lazy on its own lock, for the hot springs' reason: it is built from FINISHED columns
     *  ({@link #column}) -- the saddle search, the fall-line walk and every flood read the sampled ground a player walks
     *  on -- so it must never be built from inside the sampler. Built after the hot springs so both read the same
     *  geothermal heat cache shape; nothing here moves a block of terrain. */
    private volatile LimnicLakes limnicLakes;
    private final Object limnicLock=new Object();
    public LimnicLakes limnicLakes() {
        LimnicLakes built=limnicLakes;
        if(built==null) synchronized(limnicLock) {
            built=limnicLakes;
            if(built==null) limnicLakes=built=timed("LimnicLakes",()->new LimnicLakes(this));
        }
        return built;
    }
    /** VOLCANOES-V2 2.16. The volcanic gas field: crater and hollow carbon dioxide and the fumaroles' sulfur haze, a pure
     *  function of this model read through its finished {@link #column}s, per-chunk and thread safe. Lazy; never built from
     *  inside the sampler and never read by it. */
    private volatile VolcanicGas volcanicGas;
    public VolcanicGas volcanicGas() {
        VolcanicGas built=volcanicGas;
        if(built==null) synchronized(this) {
            built=volcanicGas;
            if(built==null) volcanicGas=built=new VolcanicGas(this);
        }
        return built;
    }
    /** R268. The tiankeng: giant collapse sinkholes over the large chambers of the cave rivers. Lazy on its own lock, for
     *  the stone forests' reason and one more: it reads {@link #caveRivers()}, whose tiles it sites its pits per, so it must
     *  never be built from inside the sampler. Never read by the sampler; the generator cuts each pit into the chunk after
     *  the cave rivers and dresses it after the surface pass. */
    private volatile Tiankengs tiankengs;
    private final Object tiankengLock=new Object();
    public Tiankengs tiankengs() {
        Tiankengs built=tiankengs;
        if(built==null) synchronized(tiankengLock) {
            built=tiankengs;
            if(built==null) tiankengs=built=timed("Tiankengs",()->new Tiankengs(this));
        }
        return built;
    }
    /** R275. The anchialine caves: the flooded coastal storey of a karst coast, grown from the cave rivers that end in a
     *  sump at the sea's own level. Lazy on its own lock, for the tiankeng's reason -- it reads {@link #caveRivers()}, whose
     *  tiles it sites its systems per, so it must never be built from inside the sampler. Never read by the sampler; the
     *  generator cuts each system into the chunk after the cave rivers and dresses it after the surface pass. */
    private volatile AnchialineCaves anchialineCaves;
    private final Object anchialineLock=new Object();
    public AnchialineCaves anchialineCaves() {
        AnchialineCaves built=anchialineCaves;
        if(built==null) synchronized(anchialineLock) {
            built=anchialineCaves;
            if(built==null) anchialineCaves=built=timed("AnchialineCaves",()->new AnchialineCaves(this));
        }
        return built;
    }
    /** R208. The stone forests: limestone pinnacle fields on wet, warm carbonate uplands. Lazy for the soda lakes' reason, on
     *  its own lock. Not terrain the sampler returns: the generator builds the pinnacles after the surface pass, so they are
     *  built from finished columns ({@link #column}) and never read by the sampler. */
    private volatile StoneForests stoneForests;
    private final Object stoneForestLock=new Object();
    public StoneForests stoneForests() {
        StoneForests built=stoneForests;
        if(built==null) synchronized(stoneForestLock) {
            built=stoneForests;
            if(built==null) stoneForests=built=timed("StoneForests",()->new StoneForests(this));
        }
        return built;
    }
    /** R223. The patterned ground and its pingos: the frost-sorted polygons, nets and stripes of a permafrost lowland and the
     *  ice-cored hills in its drained lake beds. Lazy, on its own lock: built from finished
     *  columns ({@link #column}), never read by the sampler; each field's network and pingos are laid out on its first touch. */
    private volatile PatternedGround patternedGround;
    private final Object patternedGroundLock=new Object();
    public PatternedGround patternedGround() {
        PatternedGround built=patternedGround;
        if(built==null) synchronized(patternedGroundLock) {
            built=patternedGround;
            if(built==null) patternedGround=built=timed("PatternedGround",()->new PatternedGround(this));
        }
        return built;
    }
    /** R394. Thermokarst: the warm edge of the permafrost R223's patterned ground stands on, slumping as it thaws.
     *  Lazy, on its own lock: built from finished columns ({@link #column}), never read
     *  by the sampler; each field's hollows and leaning trees are laid out on its first touch. */
    private volatile Thermokarst thermokarst;
    private final Object thermokarstLock=new Object();
    public Thermokarst thermokarst() {
        Thermokarst built=thermokarst;
        if(built==null) synchronized(thermokarstLock) {
            built=thermokarst;
            if(built==null) thermokarst=built=timed("Thermokarst",()->new Thermokarst(this));
        }
        return built;
    }
    /** R301. The beaver colonies a world starts with: a dam, its pond, its lodge, on a small stream in wooded valley
     *  country. Lazy, on its own lock: the candidates are drawn from the river network on
     *  the first touch and each colony is laid out from finished columns ({@link #column}) on its own first touch. */
    private volatile BeaverColonies beaverColonies;
    private final Object beaverColonyLock=new Object();
    public BeaverColonies beaverColonies() {
        BeaverColonies built=beaverColonies;
        if(built==null) synchronized(beaverColonyLock) {
            built=beaverColonies;
            if(built==null) beaverColonies=built=timed("BeaverColonies",()->new BeaverColonies(this));
        }
        return built;
    }
    /** R365. The otter holts and slides a world starts with, on the banks of its wooded rivers. Lazy on its own lock,
     *  as the colonies are. */
    private volatile OtterHolts otterHolts;
    private final Object otterHoltLock=new Object();
    public OtterHolts otterHolts() {
        OtterHolts built=otterHolts;
        if(built==null) synchronized(otterHoltLock) {
            built=otterHolts;
            if(built==null) otterHolts=built=timed("OtterHolts",()->new OtterHolts(this));
        }
        return built;
    }
    /** R391. Prairie potholes: the kettle-pocked till plains the ice sheet left behind, under open grass. Lazy. The first lookup indexes possible fields. Warm-up or a possible hit resolves
     *  their placement from finished columns. Each field's ponds are laid out on its first touch. */
    private volatile PrairiePotholes prairiePotholes;
    private final Object prairiePotholeLock=new Object();
    public PrairiePotholes prairiePotholes() {
        PrairiePotholes built=prairiePotholes;
        if(built==null) synchronized(prairiePotholeLock) {
            built=prairiePotholes;
            if(built==null) prairiePotholes=built=timed("PrairiePotholes",()->new PrairiePotholes(this));
        }
        return built;
    }
    /** R274. The termite mounds of the hot dry grassland: clay spires standing in a competition-spaced field over the
     *  savanna. Lazy, on its own lock: the coarse-cell gate is built on the first touch
     *  and the mounds themselves are drawn per tile from finished columns ({@link #column}), never read by the sampler. */
    private volatile TermiteMounds termiteMounds;
    private final Object termiteMoundLock=new Object();
    public TermiteMounds termiteMounds() {
        TermiteMounds built=termiteMounds;
        if(built==null) synchronized(termiteMoundLock) {
            built=termiteMounds;
            if(built==null) termiteMounds=built=timed("TermiteMounds",()->new TermiteMounds(this));
        }
        return built;
    }
    /** R270. The valley glaciers: tongues of ice filling the mountain valleys of the cold, snow-fed ranges, from the snowfield
     *  that feeds them to the snout they melt out at. Lazy, on its own lock: built from finished
     *  columns ({@link #column}) and from the coarse fields, never read by the sampler; a tongue's centreline, crevasses,
     *  moraines, cave, meltwater and bergs are laid out on its first touch. */
    private volatile Glaciers glaciers;
    private final Object glacierLock=new Object();
    public Glaciers glaciers() {
        Glaciers built=glaciers;
        if(built==null) synchronized(glacierLock) {
            built=glaciers;
            if(built==null) glaciers=built=timed("Glaciers",()->new Glaciers(this));
        }
        return built;
    }
    /** R224. The mud volcanoes: fields of grey mud cones, mounds and pools in the squeezed soft sediment of compressional
     *  belts. Lazy, on its own lock: built from finished columns ({@link #column}), never read
     *  by the sampler; each field's vents are laid out on its first touch. */
    private volatile MudVolcanoes mudVolcanoes;
    private final Object mudVolcanoLock=new Object();
    public MudVolcanoes mudVolcanoes() {
        MudVolcanoes built=mudVolcanoes;
        if(built==null) synchronized(mudVolcanoLock) {
            built=mudVolcanoes;
            if(built==null) mudVolcanoes=built=timed("MudVolcanoes",()->new MudVolcanoes(this));
        }
        return built;
    }
    /** R209. The selenite crystal chambers: deep, hot, gypsum-bearing districts' crystal caves. Lazy for the sulfur flats'
     *  reason, on its own lock: never read by the sampler, built from finished columns ({@link #column}); each chamber's
     *  blocks are resolved on first touch. */
    private volatile CrystalCaves crystalCaves;
    private final Object crystalLock=new Object();
    public CrystalCaves crystalCaves() {
        CrystalCaves built=crystalCaves;
        if(built==null) synchronized(crystalLock) {
            built=crystalCaves;
            if(built==null) crystalCaves=built=timed("CrystalCaves",()->new CrystalCaves(this));
        }
        return built;
    }
    /** Brown-bear dens (BEAR-DENS 3): sited on forested and mountain hillsides, lazy and absent from the terrain sampler. */
    private volatile BearDens bearDens;
    private final Object bearDenLock=new Object();
    /** BD fix2: where the den siting is cached next to the planet snapshot ({@code <manifest>.beardens}); null (the default) caches nothing. Set once by
     *  {@link PlanetSnapshot} before the dens can be asked for. */
    private volatile java.nio.file.Path bearDenSidecar;
    public void bearDenSidecar(java.nio.file.Path path) {bearDenSidecar=path;}
    public BearDens bearDens() {
        BearDens built=bearDens;
        if(built==null) synchronized(bearDenLock) {
            built=bearDens;
            if(built==null) bearDens=built=timed("BearDens",()->BearDens.sitedOrCached(this,bearDenSidecar));
        }
        return built;
    }
    /** The dens if they are already sited, else null; NEVER builds (BEAR-DENS 3.4, rule 3). The server thread, the commands and the sites query use this and
     *  answer "still being sited" on null; only a worldgen worker or the warm thread may call {@link #bearDens()}, which can take minutes on a big planet. */
    public BearDens bearDensIfBuilt() {return bearDens;}
    private final java.util.concurrent.atomic.AtomicBoolean bearDenWarm=new java.util.concurrent.atomic.AtomicBoolean();
    /** The warm start: one daemon thread ({@code rwg-bear-den-warm}) sites the dens as soon as the server's planet model is ready, so a worldgen worker rarely
     *  waits on the build. At most one thread per model. It holds only the dens' own lazy lock, which no other builder ever waits on (the dens are terminal). */
    public boolean startBearDenWarm() {
        if(!bearDenWarm.compareAndSet(false,true)) return false;
        var thread=new Thread(this::bearDens,"rwg-bear-den-warm");
        thread.setDaemon(true);
        thread.start();
        return true;
    }
    /** Mercury fault galleries in the existing cinnabar provinces. Lazy and absent from the terrain sampler. */
    private volatile MercuryCaves mercuryCaves;
    private final Object mercuryCaveLock=new Object();
    public MercuryCaves mercuryCaves() {
        MercuryCaves built=mercuryCaves;
        if(built==null) synchronized(mercuryCaveLock) {
            built=mercuryCaves;
            if(built==null) mercuryCaves=built=timed("MercuryCaves",()->new MercuryCaves(this));
        }
        return built;
    }
    /** R214. The waterfalls the climate freezes. Lazy, on its own lock: never read by the sampler; each fall is decided from
     *  finished columns ({@link #column}) on its first touch, and the planet's list only when something asks for all of them. */
    private volatile FrozenFalls frozenFalls;
    private final Object frozenFallLock=new Object();
    public FrozenFalls frozenFalls() {
        FrozenFalls built=frozenFalls;
        if(built==null) synchronized(frozenFallLock) {
            built=frozenFalls;
            if(built==null) frozenFalls=built=timed("FrozenFalls",()->new FrozenFalls(this));
        }
        return built;
    }
    /** R211. The lava tube networks of young basaltic districts. Lazy for the sulfur flats' reason, on its own lock: never
     *  read by the sampler, sited from the coarse fields and each network traced over finished columns ({@link #column}) on
     *  its first touch. */
    private volatile LavaTubes lavaTubes;
    private final Object lavaTubeLock=new Object();
    public LavaTubes lavaTubes() {
        LavaTubes built=lavaTubes;
        if(built==null) synchronized(lavaTubeLock) {
            built=lavaTubes;
            if(built==null) lavaTubes=built=timed("LavaTubes",()->new LavaTubes(this));
        }
        return built;
    }
    /** VC-3. The magma chambers under the active and dormant volcanoes: a record per reservoir, each body planned on its first touch. Held
     *  with the other derived landforms ({@link #derive}); nothing reads it but the chamber generator and the censuses. */
    public MagmaChambers magmaChambers() {return MagmaChambers.of(this);}
    /** R220. The obsidian flows of erupting silica-rich volcanic districts. Lazy for the sulfur flats' reason, on its own lock:
     *  never read by the sampler, sited from the coarse fields and each flow traced over finished columns ({@link #column}) on
     *  its first touch. */
    private volatile ObsidianFlows obsidianFlows;
    private final Object obsidianFlowLock=new Object();
    public ObsidianFlows obsidianFlows() {
        ObsidianFlows built=obsidianFlows;
        if(built==null) synchronized(obsidianFlowLock) {
            built=obsidianFlows;
            if(built==null) obsidianFlows=built=timed("ObsidianFlows",()->new ObsidianFlows(this));
        }
        return built;
    }
    /** R232. The peat bogs: blanket bog on wet, cool, base-poor headwater uplands and raised bog in the hollows the
     *  drainage could not empty. Lazy for the stone forests' reason, on its own lock: never read by the sampler, sited
     *  from the coarse fields over finished columns ({@link #column}); each bog's buried trunks, finds and stunted trees
     *  are laid out on its first touch. */
    private volatile PeatBogs peatBogs;
    private final Object peatBogLock=new Object();
    public PeatBogs peatBogs() {
        PeatBogs built=peatBogs;
        if(built==null) synchronized(peatBogLock) {
            built=peatBogs;
            if(built==null) peatBogs=built=timed("PeatBogs",()->new PeatBogs(this));
        }
        return built;
    }
    /** R213. The halite salt caves under the salt flats and sabkha. Lazy for the sulfur flats' reason, on its own lock: never read
     *  by the sampler, sited over finished columns ({@link #column}); each cave's blocks are resolved on first touch. */
    private volatile SaltCaves saltCaves;
    private final Object saltCaveLock=new Object();
    public SaltCaves saltCaves() {
        SaltCaves built=saltCaves;
        if(built==null) synchronized(saltCaveLock) {
            built=saltCaves;
            if(built==null) saltCaves=built=timed("SaltCaves",()->new SaltCaves(this));
        }
        return built;
    }
    /** R212. The bioluminescent bays: warm, shallow, narrow-mouthed bays on sheltered coasts. Lazy for the sulfur flats'
     *  reason, on its own lock: never read by the sampler, built from finished columns ({@link #column}); only the candidate
     *  clusters are found here, and each cluster's bays are searched the first time something asks about ground in it. */
    private volatile BioBays bioBays;
    private final Object bioBayLock=new Object();
    public BioBays bioBays() {
        BioBays built=bioBays;
        if(built==null) synchronized(bioBayLock) {
            built=bioBays;
            if(built==null) bioBays=built=timed("BioBays",()->new BioBays(this));
        }
        return built;
    }
    /** R216. The hydrothermal vent fields on the spreading ridges. Lazy for the sulfur flats' reason, on its own lock: never
     *  read by the sampler, sited from the coarse ridge axis and laid out over finished columns ({@link #column}). */
    private volatile HydrothermalVents hydrothermalVents;
    private final Object ventLock=new Object();
    public HydrothermalVents hydrothermalVents() {
        HydrothermalVents built=hydrothermalVents;
        if(built==null) synchronized(ventLock) {
            built=hydrothermalVents;
            if(built==null) hydrothermalVents=built=timed("HydrothermalVents",()->new HydrothermalVents(this));
        }
        return built;
    }
    /** R218. The rainbow mountain provinces of red-bed country. Lazy, on its own lock, like the others, but read by the sampler:
     *  built on the first column asked for, from coarse fields only (the lithology, its regional heat, uplift, stepped country),
     *  never from a sampled column, so building it cannot wait on itself. */
    private volatile RainbowMountains rainbowMountains;
    private final Object rainbowLock=new Object();
    public RainbowMountains rainbowMountains() {
        RainbowMountains built=rainbowMountains;
        if(built==null) synchronized(rainbowLock) {
            built=rainbowMountains;
            if(built==null) rainbowMountains=built=timed("RainbowMountains",()->new RainbowMountains(this));
        }
        return built;
    }
    /** R222. The geyser basins: the sinter floors of the hot, wet, silicic districts. Lazy for the sulfur flats' reason, on
     *  its own lock: never read by the sampler, built from finished columns ({@link #column}). */
    private volatile GeyserBasins geyserBasins;
    private final Object geyserLock=new Object();
    public GeyserBasins geyserBasins() {
        GeyserBasins built=geyserBasins;
        if(built==null) synchronized(geyserLock) {
            built=geyserBasins;
            if(built==null) geyserBasins=built=timed("GeyserBasins",()->new GeyserBasins(this));
        }
        return built;
    }
    /** R271. The yardang fields: the streamlined ridge country of soft-bedded arid basins under a steady wind. Built
     *  from stored cell fields alone, so the sampler may ask for it; lazy on its own lock, as the rainbow mountains are,
     *  so a planet with no arid mudstone basin never pays for it. */
    private volatile Yardangs yardangs;
    private final Object yardangLock=new Object();
    public Yardangs yardangs() {
        Yardangs built=yardangs;
        if(built==null) synchronized(yardangLock) {
            built=yardangs;
            if(built==null) yardangs=built=timed("Yardangs",()->new Yardangs(this));
        }
        return built;
    }
    /** R272. The gypsum dune fields, each a plume downwind of the evaporite pan that feeds it. Lazy for the yardangs'
     *  reason and on its own lock. */
    private volatile GypsumDunes gypsumDunes;
    private final Object gypsumLock=new Object();
    public GypsumDunes gypsumDunes() {
        GypsumDunes built=gypsumDunes;
        if(built==null) synchronized(gypsumLock) {
            built=gypsumDunes;
            if(built==null) gypsumDunes=built=timed("GypsumDunes",()->new GypsumDunes(this));
        }
        return built;
    }
    /** R384. The salars: the levelled floors of the high arid basins whose lakes evaporated. Built from stored cell
     *  fields alone, so the sampler may ask for it; lazy on its own lock, as the yardangs are, so a planet with no high
     *  dry basin never pays for it. */
    private volatile Salars salars;
    private final Object salarLock=new Object();
    public Salars salars() {
        Salars built=salars;
        if(built==null) synchronized(salarLock) {
            built=salars;
            if(built==null) salars=built=timed("Salars",()->new Salars(this));
        }
        return built;
    }

    private volatile SlotCanyons slotCanyons;
    private final Object slotLock=new Object();
    public SlotCanyons slotCanyons() {
        SlotCanyons built=slotCanyons;
        if(built==null) synchronized(slotLock) {
            built=slotCanyons;
            if(built==null) slotCanyons=built=timed("SlotCanyons",()->new SlotCanyons(this));
        }
        return built;
    }

    public Hyperarid hyperarid() {return Hyperarid.of(this);}
    /** R388. The lomas: the fog-oasis band on that same coast, at the height R377's coast bank reaches. */
    public Lomas lomas() {return Lomas.of(this);}
    /** R385 (removed) and what replaces it: the dune fields inside the deserts the model already has. Built from stored
     *  cell fields and the ecoregion's own two coordinates, so the sampler may ask for it; lazy on its own lock.
     *
     *  The dunes are the aeolian layer, laid on the finished ground as the sampler's LAST additive term
     *  ({@link DesertDunes#surface}, at the end of {@code sampleFace}): no stage that moves the ground, R418's fine
     *  erosion included, ever sees a dune. */
    private volatile DesertDunes dunes;
    private final Object duneLock=new Object();
    public DesertDunes dunes() {
        DesertDunes built=dunes;
        if(built==null) synchronized(duneLock) {
            built=dunes;
            if(built==null) dunes=built=new DesertDunes(this);
        }
        return built;
    }
    /** R386. The oases: the water table surfacing at a low point in a desert. Sited from stored cell fields and the dune
     *  field's own; each pond's level is read off the ground with the sand on it the first time it is asked for. Lazy on
     *  its own lock; the pond is cut into the ground with the sand on it, right after the aeolian layer. */
    private volatile Oases oases;
    private final Object oasisLock=new Object();
    public Oases oases() {
        Oases built=oases;
        if(built==null) synchronized(oasisLock) {
            built=oases;
            if(built==null) oases=built=new Oases(this);
        }
        return built;
    }
    /** R218. How stepped a coarse cell's country is (StrataField's terrane at its centre), 0 to 1. */
    double steppedTerrane(int cell) {return strata.terrane(grid.face(cell),grid.u(cell),grid.v(cell));}
    /** R418. The ground before any river valley is cut into it: the coarse eroded surface, the regional relief and every
     *  sub-grid form laid on it, to the lakes' banks. What {@link FineErosion} erodes, and what the sampler adds the fine
     *  erosion's work to. The face point is canonical. */
    double uncarved(int face,double u,double v,boolean creeks) {
        return uncarved(face,u,v,creeks,false);
    }
    // Stop at the marine substrate, before the landmarks. Never request a column or fine tile.
    double stackFloor(int face,double gx,double gz) {
        return uncarved(face,2*(gx+.5)/grid.n-1,2*(gz+.5)/grid.n-1,false,true);
    }
    private double uncarved(int face,double u,double v,boolean creeks,boolean floorOnly) {
        double coarseHeight=grid.interpolateCubic(height,face,u,v);
        double resolvedRegional=grid.interpolateCubic(regionalHeight,face,u,v);
        double localUplift=grid.interpolate(uplift,face,u,v),localAge=grid.interpolate(age,face,u,v);
        double macro=coarseHeight-resolvedRegional;
        double gx=(u+1)*grid.n*.5-.5,gz=(v+1)*grid.n*.5-.5;
        int cell=grid.index(face,(int)Math.round(gx),(int)Math.round(gz));
        // R440. On a volcano the edifice is the surface: the exact form less the body the coarse field already holds, and
        // the regional relief damped under it. Everything below then builds on it as on any other ground.
        double[] ground=ground(cell,face,u,v,gx,gz,macro,localUplift,localAge,grid.interpolate(channelness,face,u,v),1);
        double h=macro+ground[0],edificeDamping=ground[1];
        h+=oceanFloor.relief(face,u,v,h);
        // The delta plain is built on the sea floor the bathymetry just produced, because a lobe has to be
        // sized against the depth it is actually filling. Raise-only, so it can never cut into the floor.
        h=deltas.surface(face,gx,gz,h,config.seaLevel());
        // Alluvial fans sit on land at a mountain front, deltas at a shoreline, so the two never compete
        // for the same ground; both are raise-only and both run before channel shaping, which re-cuts the
        // stream through whatever they deposited â€” which is exactly what a stream does to its own fan.
        h=fans.surface(face,gx,gz,h);
        // --- coasts package: cliffs, platforms, foredunes and tidal flats, then barrier islands, spits, tombolos,
        // skerries and atolls. Raise-only and exactly h at the waterline, like the delta before them. ---
        h=coasts.surface(face,u,v,h,config.seaLevel());
        h=shoreForms.surface(face,gx,gz,h,config.seaLevel());
        if(floorOnly) return h;
        // --- end coasts ---
        // Landmarks raise relief before lake containment and channel shaping, so lake banks still close over
        // them and the bed and bank assignment below re-establishes channel containment unconditionally.
        h+=landmarks.displacement(cell,gx,gz)*(1-edificeDamping);// R440: a butte does not stand on a volcano's flank
        // Applied after the landmark forms so a mesa or butte is cut into benches too, and before lake
        // containment and channel shaping so both re-establish their own grades over the stepped surface.
        // Interpolated hardness, never the per-cell province: the province is a discrete class and reading
        // .hardness off the rounded cell stepped the bedding strength at every cell boundary, which printed
        // as a sub-metre seam across the surface. This is the same trap that has caught every per-cell
        // lookup added to the sampler.
        // --- escarpment retreat: the outliers a scarp leaves ahead of it and the talus at its foot (R172) ---
        // Raise-only and after the landmark forms, so a butte may stand on ground a landmark raised but
        // neither cuts the other; before bedding, so a remnant is cut into the same benches as its cap.
        h+=scarp.relief(face,u,v,h,config.seaLevel())*(1-edificeDamping);
        // R381. The tepui's cap, wall and talus, raise-only and after the scarp for the same reasons: a table mountain may
        // stand on ground a landmark raised but neither cuts the other, and it comes before bedding so its wall is cut into
        // the same beds as the cliff beside it. Exactly zero off every tepui for the cost of one array read.
        if(tepuis.reaches(cell)) {
            double[] block=grid.block(face,gx,gz);
            h+=tepuis.relief(cell,block[0],block[1],h);
        }
        h=regional.bedding(face,u,v,h,config.seaLevel(),strata.terrane(face,u,v)*(1-edificeDamping),lithology);// R440: no benches on a cone
        // R382. The tower karst: the plain drawn to the level the water table holds, and its towers raised out of it.
        // AFTER the bedding, unlike the tepui, and for the opposite reason: a corrosion plain has no benches in it, so the
        // bedding transform must not step the one surface whose whole point is that it is flat. The towers carry their own
        // beds instead, cut into their walls by the rule that draws them. Before the dunes, the lake containment and the
        // channel shaping, so a river re-cuts its own course across the finished plain -- which is the Li at Guilin.
        // This is the one form here that is not raise-only: the plain is cut as well as filled, because that is what
        // solution and river silt actually do, and a plain that could only be filled would be the country's own relief
        // with towers standing on it. Exactly h off every field for one array read.
        if(towerKarst.reaches(cell)) {
            double[] karstBlock=grid.block(face,gx,gz);
            h=towerKarst.surface(cell,karstBlock[0],karstBlock[1],h);
        }
        // R418: the dunes are not here. Wind-blown sand is laid on the finished ground, after the fine erosion has worn it
        // (aeolian), never fed into the erosion as though it were rock.
        // R271. The yardangs: streamlined ridges of soft rock standing over scoured corridors, on the finished rock and
        // after the dunes whose sand a deflation surface does not carry, and before lake containment and channel
        // shaping, which re-establish their own grades over the ridges exactly as they do over any other form. Mean-free
        // and bounded in its cut, so a basin floor keeps its own height. Unchanged, at one cell lookup, off every field.
        double ridges=h>config.seaLevel()+2?yardangs().reach(face,u,v):0;
        if(ridges>0) h=yardangs().surface(face,u,v,h,config.seaLevel(),ridges);
        // R204. A sabkha's plain, planed by the wind to the damp surface over the sea's water table, on the finished rock and
        // dunes and before lake containment and channel shaping re-establish their own grades over it. Only lowers, and
        // only land under Sabkhas.PLANED metres over the sea, which is where the gate lets anything be asked.
        // Then its tidal creeks, cut into the plain and joined to the sea (SabkhaCreeks), except for the trace that finds them.
        if(h>config.seaLevel()-1&&h<config.seaLevel()+Sabkhas.PLANED) {
            var sabkhas=Sabkhas.of(this);
            double plain=h>config.seaLevel()?sabkhas.plain(face,u,v):0;
            if(plain>0) h=Sabkhas.planed(h,config.seaLevel(),plain);
            if(creeks) h=sabkhas.creeks(face,u,v,h);
        }
        // R218. Rainbow mountains: inside a red-bed province the ground is drawn to rounded, gullied hills over the regional
        // surface without its block-scale grain, after the dunes (whose sand such hills do not carry) and before lake containment
        // and channel shaping re-establish their own grades over them. Unchanged, and no extra cost past one cell lookup,
        // outside every province.
        var rainbow=rainbowMountains();
        double hills=rainbow.reach(face,u,v);
        if(hills>0) h=rainbow.surface(face,u,v,h,macro+relief(cell,face,u,v,macro,localUplift,localAge,
                grid.interpolate(channelness,face,u,v),0),hills);
        return lakes.contain(grid,face,gx,gz,h);
    }
    /** R418. THE SEAM FOR WHAT THE WIND LAYS ON THE GROUND, on the finished ground after the fine erosion has worn it --
     *  sand is not rock, and an erosion fed a dune field would cut valleys in it. What is left here is the gypsum plumes,
     *  which the lake containment and the channel pass still grade over. R385's quartz sand seas are NOT here: they are laid
     *  LAST of everything, after the channels, the lakes and the salar (DesertDunes.surface, at the end of sampleFace),
     *  because a dune field buries what it lies on rather than being re-cut by it; the regional noise dunes this seam carried are
     *  gone, so nothing lays dunes twice. Hyperarid and the lomas change no ground. */
    double aeolian(int face,double u,double v,double h) {
        // R272. The gypsum dunes, downwind of the playa that feeds them: blown sand piled ON the ground, so raise-only,
        // in the dunes' own place in the order and after the yardangs, whose fields no plume can reach (a plume starts
        // on an evaporite pan and a yardang field refuses evaporite ground).
        if(h>config.seaLevel()+1) h=gypsumDunes().surface(face,u,v,h);
        return h;
    }
    /** The uncarved ground at a face-local block point, which may lie past the face's edge: through the same topology
     *  lookup the sampler makes, so a tile's margin reads the ground the neighbouring face or the wrapped plane holds. */
    double uncarvedLocal(int face,double lx,double lz) {
        double u=lx*2/config.side()-1,v=lz*2/config.side()-1;
        if(config.topology()==PlanetConfig.Topology.CUBE) {
            var p=CubeProjection.canonical(face,u,v);face=p.face();u=p.u();v=p.v();
        } else if(config.topology()==PlanetConfig.Topology.WRAPPED) { u-=2*Math.floor((u+1)/2);v-=2*Math.floor((v+1)/2); }
        return uncarved(face,u,v,true);
    }
    /** R418. The uncarved ground at a block column, for reports: what the fine erosion started from there. */
    public double uncarvedHeight(double blockX,double blockZ) {
        var p=grid.facePoint(blockX,blockZ);double u=p.u(),v=p.v();int face=p.face();
        if(config.topology()==PlanetConfig.Topology.CUBE) {var q=CubeProjection.canonical(face,u,v);face=q.face();u=q.u();v=q.v();}
        else if(config.topology()==PlanetConfig.Topology.WRAPPED) { u-=2*Math.floor((u+1)/2);v-=2*Math.floor((v+1)/2); }
        return uncarved(face,u,v,true);
    }
    /** R418, for R411's surfaces: metres of sediment the fine erosion laid at a block column (floors it filled against a
     *  river's floor, closed hollows), and metres of talus shed onto it from slopes above at their critical angle. Zero
     *  where the fine erosion is off. */
    public double fineDeposit(double blockX,double blockZ) {
        if(!FINE_EROSION) return 0;
        var p=facePoint(blockX,blockZ);return fineErosion().deposit(p.face(),p.u(),p.v());
    }
    /** VF-3: the stored coarse sediment field (R406), for the valley-floor profile's relief. */
    float[] depositField() {return deposit;}
    /** VF-3, for the surface painter: metres a valley floor's planation took off this block column's ground (zero off a floor, and
     *  where the fine erosion is off or no floor tables were built). */
    public double planedAt(double blockX,double blockZ) {
        if(!FINE_EROSION||valleyFloors==null) return 0;
        var p=facePoint(blockX,blockZ);return fineErosion().planed(p.face(),p.u(),p.v());
    }
    private final java.util.concurrent.ConcurrentHashMap<Integer,double[]> floorAxes=new java.util.concurrent.ConcurrentHashMap<>();
    /** VF-3 (design 3.3), for the surface painter's alluvium by type: {@code {phiShare, d/F}} of the valley-floor reach nearest this block
     *  column (its aggradation share, and its distance from the reach's line as a share of the floor's half width on that side), or null
     *  where no floor reaches it (and on a CUBE planet, whose face frames the reach axes do not share). */
    public double[] floorTypeAt(double blockX,double blockZ) {
        if(valleyFloors==null||config.topology()==PlanetConfig.Topology.CUBE) return null;
        int face=grid.facePoint(blockX,blockZ).face();
        int[] slots=valleyFloors.index().gather(face,blockX-1,blockZ-1,blockX+1,blockZ+1);
        double best=Double.POSITIVE_INFINITY;double[] out=null;
        for(int slot:slots) {
            double[] axis=floorAxes.computeIfAbsent(slot,sl->{
                double[] a=new double[2*ValleyFloors.STATIONS];
                for(int k=0;k<ValleyFloors.STATIONS;k++) {double[] q=FloorBoxIndex.axis(grid,rivers,valleyFloors.cell(sl),face,k/(ValleyFloors.STATIONS-1.));a[2*k]=q[0];a[2*k+1]=q[1];}
                return a;
            });
            // The index splits boxes at a wrapped edge, but each cached reach stays in
            // its own continuous block frame. Project the nearest copy of the query.
            double x=blockX,z=blockZ;
            if(config.topology()==PlanetConfig.Topology.WRAPPED) {
                double period=config.side();
                x-=period*Math.rint((x-axis[0])/period);
                z-=period*Math.rint((z-axis[1])/period);
            }
            for(int s=0;s<ValleyFloors.STATIONS-1;s++) {
                double ax=axis[2*s],az=axis[2*s+1],vx=axis[2*s+2]-ax,vz=axis[2*s+3]-az,vv=vx*vx+vz*vz;
                if(vv<=0) continue;
                double w=Math.max(0,Math.min(1,((x-ax)*vx+(z-az)*vz)/vv));
                double ox=x-(ax+vx*w),oz=z-(az+vz*w),d=Math.hypot(ox,oz);
                int side=(-vz*ox+vx*oz)<0?ValleyFloors.RIGHT:ValleyFloors.LEFT;
                double f=valleyFloors.f(slot,w<.5?s:s+1,side);
                if(f<=0) continue;
                double n=d/f;
                if(n<best) {best=n;out=new double[]{valleyFloors.phiShare(slot),n};}
            }
        }
        return best<=1?out:null;
    }
    public double fineTalus(double blockX,double blockZ) {
        if(!FINE_EROSION) return 0;
        var p=facePoint(blockX,blockZ);return fineErosion().talus(p.face(),p.u(),p.v());
    }
    private CubeProjection.FacePoint facePoint(double blockX,double blockZ) {
        var p=grid.facePoint(blockX,blockZ);double u=p.u(),v=p.v();int face=p.face();
        if(config.topology()==PlanetConfig.Topology.CUBE) {var q=CubeProjection.canonical(face,u,v);return q;}
        if(config.topology()==PlanetConfig.Topology.WRAPPED) { u-=2*Math.floor((u+1)/2);v-=2*Math.floor((v+1)/2); }
        return new CubeProjection.FacePoint(face,u,v);
    }
    /** World creation, part one, on the calling thread: everything the sampler itself reads that is built lazily, so that
     *  no column anywhere waits on it later and nothing the second part builds can be caught half-built by a tile's own
     *  sampling. The fine erosion's cache, the rainbow mountains, the gypsum dunes (and the ecoregions under them), the
     *  yardangs, the salars, the sabkhas, the cave rivers' index and the soda lakes, in an order where each finds what it
     *  reads already built. */
    public void prepareSampler() {
        fineErosion();rainbowMountains();gypsumDunes();ecoregions();yardangs();salars();Sabkhas.of(this);caveRivers();sodaLakes();
    }
    /** Reads these block columns across the pool, so that a walk reading them one at a time next finds their fine erosion
     *  tiles (and, while the cache holds them, the columns) already computed. Changes nothing: each is the pure function of
     *  its position it always was. Columns packed as x in the high word and z in the low. */
    public void prefetch(long[] columns) {
        java.util.Arrays.stream(columns).parallel().forEach(k->column((int)(k>>32),(int)k));
    }
    static long packColumn(int x,int z) {return (long)x<<32^(z&0xFFFFFFFFL);}
    /** Districts a landform lists its candidate sites for across the pool at a time, before placing them in order (the
     *  geyser basins, the hot springs): enough to keep every core busy, few enough that the tiles one batch reads are still
     *  cached when its placing reads the same ground again. */
    static final int BATCH=32;
    private java.util.concurrent.CompletableFuture<Void> warmed;
    /** World creation, part two: every landform the biome source, the generator and the decoration build lazily, built at
     *  once on their own threads rather than one after another as the first chunks ask for them.
     *
     *  WHY. Each is sited over the finished ground, so building one reads columns across the planet, and since R418 a
     *  column in new ground computes a fine erosion tile. The stronghold rings (vanilla asks the biome source for biomes
     *  scattered over the planet) and the spawn chunk ask for every biome claim in claim order, so every generating thread
     *  queued on the first unbuilt one, then the next: on MEDIUM the builds ran one at a time for nine minutes. Here they
     *  run side by side, and a thread that asks for one still being built waits only for that one. Nothing is built
     *  differently: each is the same pure function of the planet, and whichever thread builds it builds the same thing.
     *
     *  SAFE TO RUN SIDE BY SIDE. After {@link #prepareSampler} a tile's computation reads nothing that is built lazily, so a
     *  thread waiting on a tile never waits on a thread that waits on a landform; and the landforms' own references to one
     *  another (hot springs to terraces and geyser basins, ice and salt caves to crystal caves, bio bays to blue holes,
     *  sulfur flats to soda lakes, slot canyons to yardangs, the cave landforms to the cave rivers) run one way only.
     *  Idempotent: the first call starts the work, later ones return the same future. */
    public synchronized java.util.concurrent.CompletableFuture<Void> warmUp() {
        // Hold the monitor only through submission. All callers observe the same pending
        // work, including callers that arrive while the first thread creates the pool.
        if(warmed!=null) return warmed;
        var counter=new java.util.concurrent.atomic.AtomicInteger();
        int threads=Math.max(2,Runtime.getRuntime().availableProcessors());
        var pool=java.util.concurrent.Executors.newFixedThreadPool(threads,r->{
            var t=new Thread(r,"rwg-planet-"+counter.incrementAndGet());t.setDaemon(true);return t;
        });
        long start=System.nanoTime();
        // Longest first (MEDIUM, seed 847): the hot springs read the geyser basins and the terraces, which start at once
        // beside them rather than inside them.
        java.util.List<Runnable> builds=java.util.List.of(this::geyserBasins,this::travertineTerraces,this::hotSprings,this::saltCaves,
                this::obsidianFlows,this::crystalCaves,this::peatBogs,this::stoneForests,
                this::limnicLakes,this::thermokarst,this::patternedGround,this::sulfurFlats,this::lavaTubes,()->prairiePotholes().fields(),
                this::brinePools,this::hydrothermalVents,this::mudVolcanoes,this::blueHoles,this::bioBays,this::tiankengs,
                this::anchialineCaves,this::glaciers,this::frozenFalls,this::termiteMounds,this::beaverColonies,this::otterHolts,
                this::slotCanyons,()->KelpForests.of(this),()->Hyperarid.of(this),()->Lomas.of(this),()->Fynbos.of(this),
                ()->Paramos.of(this),
                // PLAN L5. The speleogenesis solver (0.6 s on MEDIUM) and the carve over it: built here, beside the rest, and not by the first chunk that asks.
                ()->SolverCarve.of(this),
                // R440. The volcanoes themselves are the model's own, sited in its constructor; what is lazy about them is
                // the level of every crater, caldera and lava lake, each read off the finished ground the first time a
                // column in that crater is sampled. Read here instead, side by side with the rest.
                ()->volcanoes.warmLakes(this::craterFreeHeight));
        var all=new java.util.concurrent.CompletableFuture<?>[builds.size()];
        for(int k=0;k<builds.size();k++) {
            var build=builds.get(k);
            all[k]=java.util.concurrent.CompletableFuture.runAsync(()->{
                // A failure is left for the thread that needs the landform to meet, where it is reported as it always was.
                try {build.run();} catch(RuntimeException ignored) {}
            },pool);
        }
        warmed=java.util.concurrent.CompletableFuture.allOf(all).whenComplete((v,e)->{
            pool.shutdown();
            diagnostics.accept(String.format(java.util.Locale.ROOT,"[planet] every landform built in %d ms; fine erosion tiles %d (%d recomputed after eviction), %d MB cached of %d, %d ground blocks",
                    (System.nanoTime()-start)/1_000_000,fineErosion().tilesComputed(),fineErosion().tilesRecomputed(),fineErosion().tileBytes()>>20,FineErosion.BUDGET>>20,fineErosion().blocksComputed()));
        });
        return warmed;
    }
    /** Where the model reports what its lazy parts cost to build: the server's log (PlanetChunkGenerator sets it), silent
     *  elsewhere. A build under a quarter of a second is not reported. */
    public static volatile java.util.function.Consumer<String> diagnostics=line->{};
    <T> T timed(String name,java.util.function.Supplier<T> build) {
        long start=System.nanoTime();long tiles=fineErosion==null?0:fineErosion.tilesComputed();long own=FineErosion.OWN.get()[0];
        T built=build.get();
        long millis=(System.nanoTime()-start)/1_000_000;
        if(millis>=250) diagnostics.accept(String.format(java.util.Locale.ROOT,"[planet] %s built in %d ms on %s, computing %d tiles itself; fine erosion tiles %d -> %d",
                name,millis,Thread.currentThread().getName(),FineErosion.OWN.get()[0]-own,tiles,fineErosion==null?0:fineErosion.tilesComputed()));
        return built;
    }
    /** R418: off only to measure against (-Drwg.fineErosion=false). */
    static final boolean FINE_EROSION=!"false".equals(System.getProperty("rwg.fineErosion"));
    private volatile FineErosion fineErosion;
    private final Object fineLock=new Object();
    public FineErosion fineErosion() {
        FineErosion built=fineErosion;
        if(built==null) synchronized(fineLock) {
            built=fineErosion;
            if(built==null) fineErosion=built=timed("FineErosion",()->new FineErosion(this));
        }
        return built;
    }
    /** The ground before the channels are cut into it. R418: the valleys are the erosion's -- the uncarved ground (the
     *  coarse eroded surface and every sub-grid form on it) eroded again at eight blocks toward the rivers, the lakes and the
     *  sea (FineErosion), and what that took away or laid down added to this column, so every block-scale detail of the
     *  ground stays where it was. Then the wind's sand, and the lakes' banks laid again over it, as the valleys used to be
     *  made to yield to them. The fine erosion is not for the column a sabkha's creeks are traced down, nor inside a tile
     *  being eroded: neither is ground anything stands on. {@code stages}, when given, receives the uncarved ground and the
     *  ground after the fine erosion, for reports. */
    private double formed(int face,double u,double v,double gx,double gz,boolean creeks,double[] stages) {
        double h=uncarved(face,u,v,creeks);
        if(stages!=null) stages[0]=h;
        if(FINE_EROSION&&creeks&&!FineErosion.computing(this)) h=fineErosion().surface(face,u,v,h);
        if(stackCrowns!=null&&h>config.seaLevel())
            h=landmarks.waveCut(grid.index(face,(int)Math.round(gx),(int)Math.round(gz)),gx,gz,h,stackCrowns);
        if(stages!=null) stages[1]=h;
        h=aeolian(face,u,v,h);
        return lakes.contain(grid,face,gx,gz,h);
    }
    /** RR-8a, 3.4. The ground a rill profile is traced and levelled on: the uncarved ground followed by the fine erosion, ALWAYS applied
     *  whatever flags the caller's sampler variant carries, so a profile is the same whichever variant touches its head first
     *  ({@code sampleFace}, {@code sampleUncreeked}, {@code sampleUnformed}, {@code sampleWithoutSand}, {@code craterFreeHeight}).
     *  Pure: it never calls the sampler, the aeolian pass or the feature pass. It THROWS inside this planet's fine-erosion tile computation
     *  (the erosion reads pre-channel ground alone, never a profile), and a profile built through {@link RiverFeatures#profile} cannot
     *  nest. {@code (u, v)} are face coordinates as the sampler takes them. */
    public double groundForProfile(int face,double u,double v) {
        if(FineErosion.computing(this)) throw new IllegalStateException("a river profile was requested inside a FineErosion tile computation");
        if(config.topology()==PlanetConfig.Topology.CUBE) {
            var p=CubeProjection.canonical(face,u,v);face=p.face();u=p.u();v=p.v();
        } else if(config.topology()==PlanetConfig.Topology.WRAPPED) { u-=2*Math.floor((u+1)/2);v-=2*Math.floor((v+1)/2); }
        double h=uncarved(face,u,v,true);
        h=FINE_EROSION?fineErosion().surface(face,u,v,h):h;
        if(stackCrowns==null||h<=config.seaLevel()) return h;
        return landmarks.waveCut(roundedCell(face,u,v),(u+1)*grid.n*.5-.5,(v+1)*grid.n*.5-.5,h,stackCrowns);
    }
    /** For reports (BaseLevelReportMain): a block column's ground at the stages before the channels are cut -- the uncarved
     *  ground, the same after the fine erosion, and after the sand and the lakes' banks -- exactly as the sampler forms it. */
    public double[] groundStages(double blockX,double blockZ) {
        var p=facePoint(blockX,blockZ);double u=p.u(),v=p.v();int face=p.face();
        double[] stages=new double[3];
        stages[2]=formed(face,u,v,(u+1)*grid.n*.5-.5,(v+1)*grid.n*.5-.5,true,stages);
        return stages;
    }
    /** For reports: the lake whose water would stand over ground at this height in this block column, using the sampler's
     *  highest eligible contained water level, or -1. */
    public int lakeAt(double blockX,double blockZ,double height) {
        var p=facePoint(blockX,blockZ);
        return lakes.lakeAt(grid,p.face(),(p.u()+1)*grid.n*.5-.5,(p.v()+1)*grid.n*.5-.5,height);
    }
    private static boolean[] closedLakes(PlanetGrid grid,LakeGraph lakes,Drainage drainage) {
        boolean[] closed=new boolean[lakes.lakes().size()];
        for(int i=0;i<grid.count;i++) if(drainage.closed(i)&&lakes.lake(i)>=0) closed[lakes.lake(i)]=true;
        return closed;
    }
    public Sample sampleFace(int face,double u,double v) {return sampleFace(face,u,v,true);}
    /** The column as it stands before a soda lake's form is applied: its bed not yet shelved and no cone raised.
     *  For SodaLakes, which sites a cone against the water that is there without one, and for reports comparing a
     *  lake before and after. Never cached, and never what the generator builds. */
    public Sample sampleUnformed(int face,double u,double v) {return sampleFace(face,u,v,false,true,false,false);}
    /** The unformed column at the block coordinates {@link #sample} reads, through the same topology lookup. */
    public Sample sampleUnformed(double blockX,double blockZ) {
        var p=grid.facePoint(blockX,blockZ);return sampleFace(p.face(),p.u(),p.v(),false,true,false,false);
    }
    /** The shelf measures distance to the edge of standing water. Keep the geometric
     *  channel ratio for cone siting and ordinary reads, even under a closed lake. */
    Sample sampleLakeShore(int x,int z) {
        var p=grid.facePoint(x,z);
        return sampleFace(p.face(),p.u(),p.v(),false,true,false,false,null,true);
    }
    /** R204. The column without a sabkha's tidal creeks cut into it, and unformed (a creek never reaches a soda lake, and the
     *  lake's own form reads the sampler back): what {@link SabkhaCreeks} traces them down. Never
     *  cached, and never what the generator builds. */
    Sample sampleUncreeked(int face,double u,double v) {return sampleFace(face,u,v,false,false,false,false);}
    private Sample sampleFace(int face,double u,double v,boolean form) {return sampleFace(face,u,v,form,true);}
    /** R385. The finished ground BEFORE the aeolian layer: every stage of the sampler that moves the ground, the fine
     *  erosion included, and none of the sand the wind lays on it last. What a sand body's datum and an oasis's level are
     *  read from, and what the surface pass measures a dune's depth of sand against. Never cached, and never what the
     *  generator builds. A re-read the sampler makes of itself, so it carries no crater lake either. */
    public Sample sampleWithoutSand(int face,double u,double v) {return sampleFace(face,u,v,true,true,false,false);}
    public Sample sampleWithoutSand(double blockX,double blockZ) {
        var p=grid.facePoint(blockX,blockZ);return sampleFace(p.face(),p.u(),p.v(),true,true,false,false);
    }
    /** The unformed and uncreeked columns (SodaLakes, SabkhaCreeks) read no crater lake: a lake's level is read under its
     *  edifice's lock by sampling columns, and a soda lake's lazy build sampling back into that lock from under its own
     *  would be two locks taken in both orders. */
    private Sample sampleFace(int face,double u,double v,boolean form,boolean creeks) {return sampleFace(face,u,v,form,creeks,true,form);}
    /** R440. The ground a crater lake's level is read from: the finished column with no crater lake in it. Never cached,
     *  also skips the final submerged ring-bed adjustment so it cannot feed back into the water plane. */
    public double craterFreeHeight(double blockX,double blockZ) {
        var p=grid.facePoint(blockX,blockZ);return sampleFace(p.face(),p.u(),p.v(),true,true,true,false).height();
    }
    /** {@code aeolian}: whether the wind's sand (R385) and the oasis cut into it (R386) are laid on the finished ground.
     *  The re-reads the sampler makes of itself (unformed, uncreeked, without sand) leave both out, which is also what
     *  keeps a sand body's datum from asking for itself. {@code craterLakes}: whether a crater holds water (R440), left
     *  out of every re-read for the same reason. */
    private Sample sampleFace(int face,double u,double v,boolean form,boolean creeks,boolean aeolian,boolean craterLakes) {
        return sampleFace(face,u,v,form,creeks,aeolian,craterLakes,null);
    }
    /** {@code ownerOut}: when not null, {@code ownerOut[0]} receives the owner slot (RR-11a, 5.1) of the finished column.
     *  A second slot, if supplied, receives the pre-fill rock height as raw double bits for CaveSeal. */
    private Sample sampleFace(int face,double u,double v,boolean form,boolean creeks,boolean aeolian,boolean craterLakes,long[] ownerOut) {
        return sampleFace(face,u,v,form,creeks,aeolian,craterLakes,ownerOut,false);
    }
    private Sample sampleFace(int face,double u,double v,boolean form,boolean creeks,boolean aeolian,boolean craterLakes,long[] ownerOut,boolean lakeShore) {
        if(config.topology()==PlanetConfig.Topology.CUBE) {
            var p=CubeProjection.canonical(face,u,v);face=p.face();u=p.u();v=p.v();
        } else if(config.topology()==PlanetConfig.Topology.WRAPPED) { u-=2*Math.floor((u+1)/2);v-=2*Math.floor((v+1)/2); }
        double coarseHeight=grid.interpolateCubic(height,face,u,v);
        double localUplift=grid.interpolate(uplift,face,u,v),localAge=grid.interpolate(age,face,u,v);
        double gx=(u+1)*grid.n*.5-.5,gz=(v+1)*grid.n*.5-.5;
        int cell=grid.index(face,(int)Math.round(gx),(int)Math.round(gz));
        // Channel-belt experiment seam (ChannelBeltProbe): null in production. The stages array only receives the uncarved and
        // fine-eroded ground that formed() computes anyway, so a probe changes no value below.
        var beltProbe=ChannelBeltProbe.observer;
        double[] beltStages=beltProbe!=null&&creeks&&aeolian&&craterLakes&&!FineErosion.computing(this)?new double[3]:null;
        double h=formed(face,u,v,gx,gz,creeks,beltStages);
        double water=h<=config.seaLevel() ? config.seaLevel() : Double.NEGATIVE_INFINITY;
        double flow=0;
        // Query the fixed coarse graph, including adjacent incoming segments; no chunk-local paths.
        // Completeness bound: a reach's curve stays within Chebyshev 1.425 cells of its cell (Bezier hull with
        // .3-length control offsets), meanders add MEANDER_CAP, channel influence ends at OUTER widths, and the
        // rounded-cell lookup costs .5. A radius-R scan is therefore complete while
        // 1.425+MEANDER_CAP+OUTER*width/cellWidth+.5 < R+1, giving NEAR_CAP at R=2 and WIDE_CAP at R=3.
        // RR-11a: the scan, its argmin, ties, holds and the winner's surface are the ONE owner function (OwnerScan, 5.4); the
        // legacy candidates come from the RR-1 index in the old order, so with every reach inactive this is the old loop bit for bit.
        var owner=OwnerScan.scan(channels,face,(int)Math.round(gx),(int)Math.round(gz),gx,gz,config.cellWidth(),seed,
                (int)Math.floor(u*config.side()/2.),(int)Math.floor(v*config.side()/2.),true);
        OwnerScan.surface(channels,owner,gx,gz,depthLaw);
        if(ownerOut!=null) ownerOut[0]=owner.slot();
        double nearest=owner.nearest,channelWater=owner.channelWater,channelDepth=owner.channelDepth,fallingTop=owner.fallingTop;
        flow=owner.flow;
        int holds=owner.holds;
        double escarpmentSupport=owner.escarpmentSupport,spray=owner.spray,channelBar=owner.channelBar,rapid=owner.rapid;
        double thalweg=owner.thalweg;
        int channelFrom=owner.reach(),rapidLift=owner.rapidLift;
        boolean rapidBoulder=false;
        long channelProjection=owner.projection;
        // BASE LEVEL: the lake the ground before the channels already stands under, if any, and the highest water any bank
        // below is raised to hold -- so that inside standing water nothing the channel pass raises stands up out of it (below).
        double formedGround=h,standing=lakes.water(grid,face,gx,gz,h),holding=Double.NEGATIVE_INFINITY;
        if(nearest<RiverNetwork.OUTER && channelFrom>=0 && (channelWater>config.seaLevel()||h>config.seaLevel()-8)) {
            // Falling sheets drain vertically and need pool-height banks. Raising their
            // flanks to the upstream lip creates a narrow artificial rock pillar.
            double bankWater=channelWater;holding=bankWater;
            if(nearest<1) {
                // Hard rock holds a boxy section to the wall; soft rock shelves parabolically.
                double hardness=geology.province(channelFrom).hardness;
                // [rivers] The section, including the cut-bank shift and the point bar on the inside of a bend.
                // R414: and the thalweg wandering from bank to bank between the bends, pools against the banks and riffles
                // where it crosses (RiverNetwork.thalweg); a fall reach keeps the plain section.
                double bend=OwnerScan.bendSide(channels,owner,gx,gz);
                double bankStation=Double.isNaN(owner.channelSoft)?owner.t:owner.channelSoft;
                double bankGate=rivers.pointBarGate(channelFrom)*rivers.rapidCalm(channelFrom,bankStation);
                double bankSupply=bend<0&&bankGate>0
                        ?org.realisticworldgen.planet.riverform.ValleyFloorLaw.phiShare(FluvialErosion.saturation(
                                grid.interpolate(load,face,u,v),grid.interpolate(carry,face,u,v))):0;
                // The inside depositional shelf and the outside cut bank do not meet the water at
                // equal offsets. Keep their common containment rim, but let curvature and supplied
                // sediment shape the transition continuously through each bend and inflection.
                double edge=RiverBankSection.rimBlend(nearest,bend,bankGate,bankSupply,
                        rivers.waterfall(channelFrom)==null&&rivers.braid(channelFrom)<.35);
                double bed=rivers.bed(channelFrom,bend,RiverNetwork.side(channelProjection),nearest,channelWater,channelDepth,hardness,thalweg);
                // A full bar crests at water+.9, floor-equal to the water plane: emergent gravel, never above the bank.
                // [rivers] The rim the core blends out to is raised a block ABOVE the water plane, which is what
                // a bank is — except where the grade has already reached the water the river is flowing into.
                // There the river and the sea are one body, and lifting the rim to bankWater+1 puts the bed a
                // metre above its own water plane for the last stretch before the coast: measured on seed 847
                // at mouth cell 29902, ground 64.3 against a water plane of 63 for 36 m, which the render paints
                // as dry land and the player walks on. Same fade as RiverNetwork.bank uses, for the same reason,
                // and bit-identical a block above sea level and higher.
                // R252: and, like the bank, not on ground already under the sea, where it drew a ring of land round the
                // flared end of a drowned mouth. The sea is judged on the bilinear coarse field, which never reads below
                // its lowest cell: the cubic undershoots beside a valley floor graded near the waterline, and read there it
                // took the rim off a stretch of inland bank.
                double rim=Noise.lerp(h,Math.max(h,bankWater+1),
                        Noise.smooth(Noise.clamp(bankWater-config.seaLevel(),0,1))*Noise.smooth(Noise.clamp((Math.max(h,grid.interpolate(height,face,u,v))-config.seaLevel()+1.5)/1.5,0,1)));
                h=Noise.lerp(bed+(channelDepth+.9)*channelBar,rim,edge);
                if(beltStages!=null) {
                    // Observation only (ChannelBeltProbe): the same section with the bar raise and the sediment-fed rim left out.
                    double plainEdge=RiverBankSection.rimBlend(nearest,bend,bankGate,0,rivers.waterfall(channelFrom)==null&&rivers.braid(channelFrom)<.35);
                    double plainBed=rivers.bedWithoutBar(channelFrom,bend,RiverNetwork.side(channelProjection),nearest,channelWater,channelDepth,hardness,thalweg);
                    beltProbe.accept(new ChannelBeltProbe.Column(face,gx,gz,channelFrom,nearest,bend,channelWater,channelDepth,beltStages[0],beltStages[1],
                            formedGround,Noise.lerp(plainBed,rim,plainEdge),h,channelBar,beltLegacyRatio(face,gx,gz),rivers.migrated(channelFrom),
                            rivers.waterfall(channelFrom)!=null,rivers.braid(channelFrom)>=.35,rapid,standing,owner.mouth));
                }
                // Rough bed inside a rapid; the clamp keeps a full water block over every non-boulder column.
                if(rapid>0)h=Math.min(channelWater-1.02,h+rapid*.9*(1-edge)
                        *Noise.value(seed^0x5A71D0L,gx*config.cellWidth()*.22,0,gz*config.cellWidth()*.22));
                // Permanent banks must see the natural section, not a rock whose paired-block
                // placement could otherwise activate a much higher neighboring bank hold.
                rapidBoulder=rapidLift>=0;
            } else {
                // Open alluvial reaches spread a wide gentle floodplain; confined ones keep a tight lip. The
                // bank is raise-only and its widening is read from a smoothly interpolated cell field, because
                // the nearest-reach winner flips along the medial axis between two rivers: any term that LOWERS
                // terrain by a per-reach amount prints that flip as a cliff. The widening is bounded so the
                // transition still completes by OUTER, leaving the far edge of the envelope continuous.
                double flood=grid.interpolate(floodplain,face,u,v)*(1-escarpmentSupport);
                // [rivers] Containment bank plus the natural levee on floodplain reaches.
                h=RiverNetwork.bank(h,nearest,flood,bankWater,config.seaLevel(),Math.max(h,grid.interpolate(height,face,u,v)),
                        overbankSupport(face,u,v));
                if(beltStages!=null)
                    beltProbe.accept(new ChannelBeltProbe.Column(face,gx,gz,channelFrom,nearest,0,channelWater,channelDepth,beltStages[0],beltStages[1],
                            formedGround,Double.NaN,h,channelBar,beltLegacyRatio(face,gx,gz),rivers.migrated(channelFrom),
                            rivers.waterfall(channelFrom)!=null,rivers.braid(channelFrom)>=.35,rapid,standing,owner.mouth));
            }
            // R242: a waterfall's sheet only stands over its pool. Where the section has shelved up to the bank the sheet
            // would land on rock and run off sideways over the bank, a strand of water outside the fall; there the lip
            // rock stands beside the sheet instead, to the sheet's own height, so the pool above has a side to it.
            if(nearest<1&&Double.isFinite(fallingTop)&&h>=channelWater&&rivers.waterfall(channelFrom)!=null) {
                h=Math.max(h,fallingTop+1);fallingTop=Double.NEGATIVE_INFINITY;
            }
            if(nearest<1) water=Math.max(bankWater,fallingTop);
        }
        // R407. Every channel is held in by its own bank, not only the nearest one. Outside every channel's core, a column
        // in the bank band of a reach whose water stands higher than the nearest reach's is raised to hold that water too:
        // where two channels at different levels run close -- a river and the reach it runs into near the sea, a
        // tributary beside its river -- the nearest reach's bank held its own water and left the other's standing over
        // ground a block or two under it, and the fitted valleys, whose floors lie at the bankfull plain rather than on
        // higher ambient ground, left more of that ground uncovered (confluenceReport, SMALL X1729 Z-450: water at 67
        // beside a floor at 65 on a reach graded at the sea). A maximum over every reach in the band, each faded out by
        // the band's end, so no identity change among them can step (RiverNetwork.bankHold); each read at its own
        // non-jumping parameter, as the nearest reach's water is.
        // Also inside the nearest reach's core where that reach's own water does not reach the ground -- the dry margin of
        // a channel graded at the sea, say -- because raising ground its water already cannot cover keeps it dry.
        if(holds>0&&(nearest>=1||!(water>h))) {
            double ground=Math.max(h,grid.interpolate(height,face,u,v));
            for(int k=0;k<holds;k++) {
                double held=OwnerScan.heldWater(channels,owner,k,gx,gz);
                // The winning core already contains water at this level. Reapplying an equal-stage
                // neighbor's lip only after the section emerged produced a discontinuous metre-high
                // shelf at the shoreline. Keep the extra protection for genuinely higher water and
                // for every bank outside the core.
                if(nearest<1&&held<=water) continue;
                double raised=RiverNetwork.bankHold(h,owner.holdRatio[k],held,config.seaLevel(),ground);
                if(raised>h) {h=raised;holding=Math.max(holding,held);}
            }
        }
        // A rapid boulder adds at most three metres over the bed after containment is settled.
        // Applying it before bankHold made an emerging rock activate a higher neighbor's bank:
        // SMALL/847 X3406 Z-1536 jumped 5.726 m across a three-metre boulder's lattice boundary.
        // Keep it before features and lake reconciliation, which still own those surfaces.
        if(rapidBoulder)h=Math.max(h,Math.min(channelWater+rapidLift,h+3));
        // RR-8 features (5.4, hunk "RR-8 features"): the stamped rills, pools, seeps and scroll ridges, after the bank holds and before BASE
        // LEVEL. A no-op while a FineErosion tile is computing (the erosion needs pre-channel ground only, 3.4), and one null check when
        // nothing is stamped, so a planet without rills pays nothing.
        double reportNearest=nearest,reportChannelWater=channelWater,featureBay=0;
        // Only the FINAL sample lays features: the re-reads (uncreeked, unformed, without sand) feed the fine-erosion tiles through the sabkha creeks,
        // on worker threads where the computing flag is not set, and a feature there would ask the tile it is building for its own ground (deadlock).
        if(creeks&&aeolian&&!FineErosion.computing(this)) {
            var fx=channels.features(face,gx,gz,cell,nearest,h,formedGround);
            if(fx!=RiverFeatures.Fx.NONE) {
                if(fx.rillRatio()<1&&nearest>=1) {
                    h=Math.min(h,fx.rillBed());water=Math.max(water,fx.rillWater());
                    reportNearest=fx.rillRatio();reportChannelWater=fx.rillWater();flow=fx.rillFlow();
                    if(ownerOut!=null) ownerOut[0]=fx.rillKey();// the rill tag (3.9): the biome source's wet test reads it
                } else if(fx.rillRatio()>=1&&fx.rillRatio()<2.5&&nearest>=1) {
                    h=Math.max(h,Math.min(fx.rillBank(),h+1));// raise-only, at most one block (3.4)
                }
                h=Math.max(h,fx.scroll());
                h=Math.min(h,fx.cut());h=Math.max(h,fx.rim());
                if(fx.level()>h) water=Math.max(water,fx.level());
                featureBay=fx.bay();
            }
        }

        if(Double.isFinite(standing)&&h>formedGround) {
            double under=1-Noise.smooth(Noise.clamp((formedGround-standing+.5)/.5,0,1));
            double lake=1-Noise.smooth(Noise.clamp(holding-standing,0,1));
            h=Noise.lerp(h,formedGround,under*lake);
        }
        // R229. A soda lake's bed shelved to a basin, and its volcanic cones raised, on the finished bank and channel
        // grades and before the water is read, so a cone summit that rises out of the lake is dry ground by the same
        // test that floods everything around it. Neither can wet a column that was dry: the shelf only moves ground
        // that is already under the lake's surface and keeps it there, and a cone only raises.
        // BASE LEVEL. A river that runs into a closed lake ENDS at its shore (ClosedBasins). Inside the water the lake stands
        // in, the column is the lake's and no channel's: its water is the lake's surface, and to the soda lake's shelf, its
        // claim and its water (SodaLakes.water leaves a channel's core out) it is lake -- so no tongue of river runs on across
        // the lake from the mouth to the cell centre the last reach was traced to, which on a soda lake was a stripe of river
        // biome and fresh water into the middle of the lake. The cut the channel made stays under the water, a drowned
        // channel the shelf is then laid over.
        int standingLake=Double.isFinite(standing)?lakes.lakeAt(grid,face,gx,gz,formedGround):-1;
        if(standingLake>=0&&closedLakes[standingLake]) {
            nearest=Double.POSITIVE_INFINITY;fallingTop=Double.NEGATIVE_INFINITY;
            // A drowned inlet is not a second shoreline through the middle of the basin.
            // River cuts through originally dry ground still retain their channel ratio.
            if(lakeShore) reportNearest=nearest;
            water=h<=config.seaLevel()?config.seaLevel():Double.NEGATIVE_INFINITY;
        }
        if(form) h=sodaLakes().form(face,gx,gz,h,nearest);
        double lakeWater=lakes.water(grid,face,gx,gz,h);
        // BASE LEVEL. Inside a lake the river is the lake -- where the lake is deep, and only there.
        //
        // A channel core used to take the lake's surface down to the channel's own plane everywhere, to stop a coarse lake
        // footprint (1.15 cells: 74 blocks on SMALL, 393 on LARGE) flooding an unrelated incised channel. Inside a lake that
        // puts two surfaces over one column: on LARGE at seed 847, lake 155 stands 35 blocks over a river sunk into it (an
        // empty well down to a 3-block sliver, with lake water on both sides) and lake 55 is cut by a ribbon of water three
        // blocks under its own surface. Both reach the player, because fillSurfaceWater fills to this value.
        //
        // The cause is upstream and is NOT fixed here: RiverNetwork ramps a reach's plane linearly from its start node to its
        // end node, so a reach leaving a lake is graded below the lake's level even where it crosses the lake. Holding the
        // lake's plane inside the lake in the grader was tried and is far worse (LARGE 916 -> 2673 wall pairs: the whole
        // outlet drop lands in the next sample). So the sampler reconciles, and only where that is safe.
        //
        // Safe is narrow. Wherever ownership flips between two neighbouring columns of a core, the wall left behind is the
        // difference between the lake's level and the channel's plane, so a rule is only as good as how seldom it flips and
        // how deep the lake is where it does. Giving the lake every column whose ground stood under its level floods rivers
        // that descend a slope beside it (SMALL lake 13 stood 9 over lake 12; lake 153 stood 116 over a channel). Judging
        // depth on the FINE ground is better and still wrong: that ground varies by several blocks across one channel, so
        // ownership speckles across its width and leaves walls along it (SMALL lake 11, owned 12 blocks over an incised
        // channel, was a 12-block wall at a confluence). Depth over the COARSE ground is the same for every column in a
        // cross-section and changes slowly along the channel, so it flips once.
        //
        // Depth 12 over the coarse ground is the least that keeps ConfluenceTests identical to the old clamp on SMALL and
        // on CUBE (14 of 242 joins, 45 wall columns, worst 3, which is at the test's limit; 11 also holds, 10 does not).
        // Over seeds 847, 12 and 90210 it removes between 3% and 47% of the wall mass on MEDIUM and LARGE, none of SMALL's
        // (which is nearly clean already), and a handful of lakes per run keep or gain a wall of a few blocks where ownership
        // ends. It does NOT repair LARGE lake 55's three-block slot: that lake is caught at depth 9 and below, and no depth
        // satisfies both, so LakeHydrologyTests.aLakeSurfaceIsOneFlatPlane stays red on that one lake (1 of 272, from 2)
        // until the grader is fixed.
        if(nearest<1&&Double.isFinite(lakeWater)&&!(Double.isFinite(standing)&&standing-coarseHeight>=LAKE_OWNS_RIVER_DEPTH)) lakeWater=Math.min(lakeWater,channelWater);
        if(Double.isFinite(lakeWater)) water=Math.max(water,lakeWater);
        // R440. A crater or caldera lake: water standing in the basin inside the rim, to a level under the rim's lowest
        // point, so it has no outlet. Read inside the rim crest only, so no column of the outer flank is ever flooded.
        if(craterLakes&&volcanoes.reaches(cell)) {
            double[] block=grid.block(face,gx,gz);
            double crater=volcanoes.lakeWater(cell,block[0],block[1],h,this::craterFreeHeight);
            if(Double.isFinite(crater)) water=Math.max(water,crater);
        }
        // R384. The salar, LAST of everything that moves the ground: the floor of a high arid basin whose lake
        // evaporated, drawn to the ONE level that lake left it at.
        //
        // Last, and that is the whole difference between a salar and a salt flat. Put in the landform order with the
        // dunes and the yardangs, as the first pass had it, the plane levelled the basin and then the valley grading
        // and the channel section re-cut their own floors across it: measured on MEDIUM, half the columns inside the
        // mask came out under the datum and a tenth stood nine metres over it, and the render showed a sheet of water
        // cut into strips by the drainage running through it. Every other landform here WANTS the channels
        // re-established over it, which is why they all run before; a salar is the one that does not, because the
        // river that feeds it ends ON it -- the water spreads over a floor with no gradient and evaporates, which is
        // why there is salt here. So the pan is drawn after the grades, and the inflow stops at its shore.
        //
        // A salar is the floor of a lake that is gone.  Do not plane an extant lake or river: this pass is after
        // LakeGraph.contain, so lowering an already-watered column also lowered the enclosing bank on the next dry
        // column.  At MEDIUM/867691106 near X-3700 Z-1500 that turned a held Y115 lake into a source-water sheet over
        // Y108 ground with open air at its edge.  The active water's own bed and containment remain authoritative;
        // genuinely dry former-lake ground still takes the salar datum here, in the same final terrain position.
        if(h>config.seaLevel()+Salars.HIGH_FROM-SALAR_SLACK&&h<MAX_TERRAIN_Y) {
            double panned=salars().surface(face,u,v,h,config.seaLevel());
            if(panned!=h&&!Double.isFinite(water)) {
                // A high dry column can be inside an extant lake's horizontal claim: it was dry because it stood above
                // the water when the lake was read.  Lowering it into that claim now would leave air where a second lake
                // read would put water, so preserve the authored ground rather than create a dry hole through the lake.
                double newlyFlooded=lakes.water(grid,face,gx,gz,panned);
                if(!Double.isFinite(newlyFlooded))
                    // A dry column can also be the bank holding the next column's water. Reapply the same continuous
                    // containment after the dry pan; this column's water flag is false just outside the claim by definition.
                    h=lakes.contain(grid,face,gx,gz,panned);
            }
        }
        // The old sea planed exposed rock. Keep the modern water and all channel work authoritative.
        // Only final columns read the flight. Do not feed cuts back into the fine tiles or headwater profiles.
        if(terraces!=null&&creeks&&aeolian&&craterLakes&&h>config.seaLevel()+Shores.BERM
                &&!Double.isFinite(water)&&!Double.isFinite(fallingTop)&&reportNearest>RiverNetwork.OUTER) {
            double cut=terraces.surface(gx,gz,h,reportNearest);
            if(cut!=h&&!Double.isFinite(lakes.water(grid,face,gx,gz,cut)))
                h=cut<h?Math.min(h,lakes.contain(grid,face,gx,gz,cut)):cut;
        }
        // THE AEOLIAN LAYER, the sampler's LAST additive term: the wind's sand laid on the finished ground -- after the
        // fine erosion, the channels, the lakes and the salar -- as dunes standing on it (DesertDunes.surface). Raise-only,
        // metres rather than the sand sea's hundreds of blocks, and nothing outside the desert country the biome field
        // itself calls desert. A channel or lake whose water plane a dune has buried is not water any more.
        double bare=h;
        // Never over standing water. The sand sea buried whatever it landed on and took the water out of it; a dune field
        // in a desert stops at the water's edge, which is also what keeps a column the wetland field would call a marsh
        // from being handed a dune (one such column on MEDIUM at seed 847, beside an oasis's own groundwater high).
        if(aeolian&&h<MAX_TERRAIN_Y&&dunes().nearCell(cell)&&!(Double.isFinite(water)&&water>=h-1)) {
            double sanded=dunes().surface(face,u,v,h);
            if(sanded!=h) {
                h=sanded;
                if(Double.isFinite(water)&&water<=h) water=Double.NEGATIVE_INFINITY;
            }
        }
        // R386. The oasis, cut into the ground WITH the sand on it: the water table surfacing at a low point of the desert,
        // one level per pond, its bed under that level and its rim held at it (Oases.shape). The water is
        // the pond's own plane and only where its bed is under it.
        if(aeolian&&oases().touches(cell)) {
            h=oases().shape(face,u,v,h);
            double pond=oases().water(face,u,v);
            if(Double.isFinite(pond)&&pond>h) water=Math.max(water,pond);
        }
        h=Noise.clamp(floorSoft(h),MIN_TERRAIN_Y,MAX_TERRAIN_Y);
        double sand=Math.max(0,h-bare);
        if(h<=config.seaLevel()) water=Math.max(water,config.seaLevel());
        double localTemperature=Noise.clamp(grid.interpolate(temperature,face,u,v)-(Math.max(h,config.seaLevel())-Math.max(coarseHeight,config.seaLevel()))*.0045,-1,1);
        // An oasis: groundwater surfacing in ground too dry to have produced it. Applied to the REPORTED
        // moisture rather than to the stored field, because geology is built from moisture and moisture
        // would then be built from geology. Both inputs are interpolated, so the green fades in around the
        // water instead of switching on at a cell wall, and biome selection greens it without any
        // oasis-specific biome rule.
        double wet=grid.interpolate(moisture,face,u,v);
        if(h>config.seaLevel()) {
            double thirst=Noise.clamp((.42-wet)/.30,0,1);
            wet=Noise.clamp(wet+.34*thirst*grid.interpolate(geology.groundwaterField(),face,u,v),.04,1);
        }
        // R191/R192. Wetland ground, decided by the terrain and carried on the sample so the biome source
        // reads the SAME number rather than a second opinion. Read the original clamped bed so the final
        // submerged ring-bed adjustment cannot reclassify wetlands.
        var lobe=deltas.place(face,gx,gz);
        // The INTERDISTRIBUTARY BAY, not the lobe crest. Deltas.Place.lobe() is "how much of a lobe as
        // opposed to a bay is under this column", so presence() - which is lobe times the front taper - is
        // highest exactly where the plain stands highest and driest. Feeding that to the wetland mask put
        // the marsh on the crests and left the bays between them out of it, which is the wrong half of a
        // delta: a mangrove grows in the still water between distributaries. The crest still contributes,
        // at under half weight, because a lobe top an inch above the water is marsh too. R252: the bay is the delta's own,
        // faded out at its ragged front; one minus the lobe held full strength to the footprint's radius and drew the
        // mask's edge as an arc of a circle about the apex.
        double bay=Math.max(featureBay,lobe==null?0:Math.max(lobe.bay(),.45*lobe.presence()));
        double plain=grid.interpolate(floodplain,face,u,v);
        double relativeRelief=grid.interpolate(relief,face,u,v)/typicalRelief;
        double wetlandRipple=Wetlands.ripple(config,seed,face,u,v);
        double wetland=Wetlands.strength(config.seaLevel(),h,bay,
                plain,
                1-Noise.clamp(grid.interpolate(coasts.exposureField(),face,u,v),0,1),
                wet,localTemperature,relativeRelief,nearest,wetlandRipple);
        // Freshwater has its own base level. Require a nearby connected floodplain or an owned open-lake shore:
        // low ground alone is insufficient, and an oasis, saline basin or distant high river must not seed a marsh.
        if(channelFrom>=0&&flow>0&&Double.isFinite(channelWater)) {
            // Use the owning channel throughout. A reported rill can have replaced reportChannelWater
            // later in sampling, and must not borrow the main river's gentler slope or floodplain.
            double connection=Wetlands.riverConnection(plain,rivers.gradient(channelFrom),nearest);
            wetland=Math.max(wetland,Wetlands.freshwaterStrength(h,channelWater,connection,
                    wet,localTemperature,relativeRelief,nearest,wetlandRipple));
        }
        int marshLake=lakes.lakeAt(grid,face,gx,gz,h-5);
        if(marshLake>=0&&!closedLakes[marshLake]) {
            double level=lakes.lakes().get(marshLake).level();
            wetland=Math.max(wetland,Wetlands.freshwaterStrength(h,level,1,
                    wet,localTemperature,relativeRelief,Double.POSITIVE_INFINITY,wetlandRipple));
        }
        // The cached second slot preserves the original rock surface below lake sediment.
        if(ownerOut!=null&&ownerOut.length>1) ownerOut[1]=Double.doubleToRawLongBits(h);
        // At this point the lake plane, channel grades and wetland classification are final.
        // A submerged channel at the same grade still belongs to the lake (RiverCurrents).
        if(alpineLakeBeds&&standingLake>=0&&water==standing&&water==lakeWater&&h<water-2
                &&water>config.seaLevel()+PEDESTAL&&coarseHeight<water&&coarseHeight>config.seaLevel()+PEDESTAL
                &&!closedLakes[standingLake]&&!(nearest<1&&Double.isFinite(fallingTop))
                &&(reportNearest>=1||reportChannelWater==water)&&form&&creeks&&aeolian&&craterLakes)
            h=ringBed(face,u,v,gx,gz,cell,standingLake,h,water,coarseHeight,localUplift,localAge);
        return new Sample(h,water,localTemperature,wet,
                grid.interpolate(continental,face,u,v),localAge,localUplift,
                // Sediment is a MATERIAL class, so it comes from the warped lookup rather than the rounded
                // cell: read at the rounded cell every sand-to-basalt contact lay on a cell edge, which is
                // the square coastline patch R168 forbids. Basin and plate stay on the rounded cell — they
                // are identities a player never sees a contact of, and the atlas draws them as regions.
                flow,drainage.basin[cell],plate[cell],
                // R193. A wetland is made of what it is: peat and mud, not the sand of the coast it took the
                // shore from. The class is discrete, so the contact IS a threshold - the question a threshold
                // on a continuous field leaves open is what shape the contact has, and the ripple inside the
                // wetland strength is what makes this one ragged instead of a contour. Applied last, over the
                // delta's own sorted material, because a mangrove stands on the mud it trapped.
                wetland>=Wetlands.MATERIAL_BAR?Sediment.ORGANIC
                        :deltaMaterial(face,gx,gz,SEDIMENTS[sediment[MaterialBoundary.cell(grid,seed,face,gx,gz)]]),
                grid.interpolate(circulation.currentXField(),face,u,v),
                grid.interpolate(circulation.currentZField(),face,u,v),reportNearest,reportChannelWater,
                nearest<1?fallingTop:Double.NEGATIVE_INFINITY,spray,nearest<1.3?rapid:0,
                grid.interpolate(circulation.upwellingField(),face,u,v),
                grid.interpolate(circulation.productivityField(),face,u,v),wetland,sand);
    }
    /** A ring can lower the pedestal of an inland mountain below the sea while leaving a high
     *  lake on it. Replaying the coastal fade there loses hundreds of metres of relief over a
     *  couple of blocks. Continue the fully inland relief down the submerged slope instead.
     *  Only replace the positive relief lost to this fade, never lower the bed or expose it. */
    private double ringBed(int face,double u,double v,double gx,double gz,int cell,int lake,double h,double water,
                           double coarse,double up,double old) {
        for(int i=0;i<wonders.size();i++) {
            var ring=wonders.get(i);
            if(ring.kind()!=Wonders.Kind.RING_BASIN||grid.face(ring.cell())!=face||lakes.lake(ring.cell())!=lake) continue;
            double base=coarse-grid.interpolateCubic(regionalHeight,face,u,v);
            double pedestal=base+(reliefCut[cell]?Math.max(0,grid.interpolateCubic(reliefLift,face,u,v)):0);
            double full=config.seaLevel()+RegionalTerrain.SHORE_RAMP;
            if(pedestal>=full) return h;
            double dx=gx-grid.x(ring.cell()),dz=gz-grid.z(ring.cell());
            if(config.topology()==PlanetConfig.Topology.WRAPPED) {
                dx-=grid.n*Math.rint(dx/grid.n);
                dz-=grid.n*Math.rint(dz/grid.n);
            }
            double cut=-Wonders.displacement(ring,dx,dz);
            if(cut<=0) return h;
            double keep=reliefCut[cell]?Noise.clamp(grid.interpolateCubic(reliefKeep,face,u,v),0,1):1;
            double inland=keep*regional.displacement(face,u,v,full,up,old,grid.interpolate(channelness,face,u,v),1);
            // Exclude rolling country. The split of eroded relief already treats this as
            // the minimum relief of a fully resolved mountain.
            if(inland<=RELIEF_FULL) return h;
            // ground() suppresses regional relief under an edifice. Only its surviving
            // share could have been lost to the shore fade. Keep the highland test on
            // the regional field so a volcanic flank does not turn that gate into a rim.
            double available=inland;
            if(volcanoes.reaches(cell)) {
                double[] block=grid.block(face,gx,gz);
                available*=1-volcanoes.at(cell,block[0],block[1])[2];
            }
            // Carry the vertical shortfall below the ramp as depth even where the reconstructed
            // crest would breach the lake. A level cap on its own would leave a flat shelf.
            double depth=full-pedestal;
            double bed=-Noise.smoothMax(-base-available,2-water,4)-depth;
            double loss=available*Noise.smooth(Math.min(1,depth/RegionalTerrain.SHORE_RAMP));
            double margin=Math.min(water-coarse,coarse-config.seaLevel()-PEDESTAL);
            double fade=Noise.smooth(Math.min(1,Math.min(Math.min(cut,margin),inland-RELIEF_FULL)/PEDESTAL));
            return h+Math.max(0,Math.min(loss,bed-h))*fade;
        }
        return h;
    }
    // --- coasts package: shore and sea-floor classes for the biome and surface systems. Per coarse cell, like
    // Geology.at; a biome is chosen per cell anyway, so the class may change only where the cell does. The cell
    // comes from grid.cellAt, the one topology-aware block-to-cell lookup: a cube column off face 0 is on another
    // face of the net, which a face-0 formula here would misread. ---
    public Coasts.Kind coastKind(double blockX,double blockZ) { return coasts.kind(grid.cellAt(blockX,blockZ)); }
    public boolean coastForm(double blockX,double blockZ,Coasts.Form form) { return coasts.has(grid.cellAt(blockX,blockZ),form); }
    public OceanFloor.Province seaFloorProvince(double blockX,double blockZ) { return oceanFloor.province(grid.cellAt(blockX,blockZ)); }
    public ShoreForms.Cover shoreCover(double blockX,double blockZ) { return shoreForms.cover(grid.cellAt(blockX,blockZ)); }
    /** The cell a MATERIAL class is read from at this column: the rounded cell pushed through the boundary
     *  warp. Exposed so the sampler-contract test can state the contract the sampler actually keeps — a
     *  material class changes only where this changes — instead of the grid-locked one it used to state. */
    public int materialCell(double blockX,double blockZ) { return MaterialBoundary.cell(grid,seed,blockX,blockZ); }
    /** [rivers] R197. A delta plain is made of what the river delivered, sorted across the lobe, so on the
     *  ground it covers the fluvial class the transport model assigned to the coarse cell is replaced by the
     *  delta's own. Off every lobe this is the ambient class unchanged. */
    private Sediment deltaMaterial(int face,double gx,double gz,Sediment ambient) {
        var place=deltas.place(face,gx,gz);
        if(place==null) return ambient;
        double u=2*(gx+.5)/grid.n-1,v=2*(gz+.5)/grid.n-1;
        return DeltaMaterial.of(place,transport,geology,config,seed,face,u,v,ambient);
    }
    /** How much sediment the transport model left here, as log1p of the deposit, interpolated. The surface
     *  builder turns this into a block thickness; read at the rounded cell that thickness stepped on every
     *  cell wall and drew the coarse grid across the sea bed in sand. */
    public double sedimentCover(double blockX,double blockZ) {
        var p=grid.facePoint(blockX,blockZ);
        return grid.interpolate(transport.coverField(),p.face(),p.u(),p.v());
    }
    // --- end coasts ---
    /** Surface gradient at a block column, rise over run, measured over the eight blocks the surface builder
     *  already samples. Not read from the coarse relief field: soil sits on the ground the player walks, and
     *  that ground carries the sampler's whole regional and block-scale detail, none of which a per-cell
     *  relief value knows about. */
    public double surfaceSlope(int blockX,int blockZ) {
        return Math.max(Math.abs(column(blockX+4,blockZ).height()-column(blockX-4,blockZ).height()),
                Math.abs(column(blockX,blockZ+4).height()-column(blockX,blockZ-4).height()))/8;
    }
    /** Soil depth in blocks at a block column: see {@link Soil}. The surface builder passes its own slope,
     *  which it has already computed; this is the form tests and one-off lookups use. */
    public double soilDepth(int blockX,int blockZ) {
        var s=column(blockX,blockZ);
        return Soil.depth(surfaceSlope(blockX,blockZ),s.temperature(),s.moisture(),s.uplift());
    }
    public float height(int cell) { return height[cell]; }
    /** R406, for R411. Metres of river sediment at a block column: valley fills, fans at a range front, basin fills and
     *  the plains at a river's mouth, as the landscape evolution laid them down (before the craters, ice and coastal
     *  carves that follow it cut into them). Bilinearly interpolated between cell centres, so it is continuous across
     *  every cell wall; the per-cell value is {@link #deposit(int)}, which a sampler must never read directly. */
    public double depositAt(double blockX,double blockZ) {
        var p=grid.facePoint(blockX,blockZ);
        return grid.interpolate(deposit,p.face(),p.u(),p.v());
    }
    /** R410, for R411. Metres of failed rock resting at a block column: the debris aprons below faces steeper than their
     *  rock holds. Interpolated like {@link #depositAt}. */
    public double talusAt(double blockX,double blockZ) {
        var p=grid.facePoint(blockX,blockZ);
        return grid.interpolate(talus,p.face(),p.u(),p.v());
    }
    /** R408. The rock's resistance to erosion at a block column, 0 (weakest) to 1, interpolated: the field the erosion
     *  graded its channels and failed its slopes against. */
    public double rockStrengthAt(double blockX,double blockZ) {
        var p=grid.facePoint(blockX,blockZ);
        return grid.interpolate(strength.field(),p.face(),p.u(),p.v());
    }
    public float deposit(int cell) { return deposit[cell]; }
    /** RT-3. The upper bound a stored {@code load} or {@code carry} may take: metres of lowered ground summed over a whole
     *  catchment, which no planet reaches (the largest is far under a billion). Corrupt values above it are refused. */
    static final float SEDIMENT_FIELD_MAX=1e12f;
    /** RT-3. The sediment that arrived at a coarse cell's reach in the erosion's routing (metres of lowered ground, summed
     *  over the catchment above), before the reach laid any of it. 0 where the transport never met the cell. */
    public float sedimentLoad(int cell) { return load[cell]; }
    /** RT-3. The load the cell's reach could pass on at its own drop, in the same unit as {@link #sedimentLoad}. */
    public float sedimentCarry(int cell) { return carry[cell]; }
    /** RT-3. {@code Phi}, load over capacity, 0 to 50 ({@link FluvialErosion#saturation}). */
    public double saturation(int cell) { return FluvialErosion.saturation(load[cell],carry[cell]); }
    public float talus(int cell) { return talus[cell]; }
    public RockStrength rockStrength() { return strength; }
    /** R405. The erosion lowers a cell as a whole, but the sampler rebuilds a column from two parts of it: the pedestal (the
     *  coarse height less the resolved regional relief) and that relief, re-derived at the column from the pedestal's own
     *  height. Taken wholly off the pedestal, a deep cut through a massif whose relief stands on low ground sank the
     *  pedestal under the sea while the eroded cell still stood far above it -- MEDIUM's volcanic island at 25652,5586:
     *  the cell eroded from about 430 m to 182, its resolved relief 333 m, its pedestal -151 -- and the sampler, seeing sea
     *  there, dropped the relief and read the pedestal itself: a 200 m hole to the world floor, the massif's valleys with
     *  it. Where the eroded pedestal falls under PEDESTAL metres over the sea, the shortfall is taken off the relief
     *  instead, as far as the relief and the lowering go, so the pedestal stays land and the cell's total is still the
     *  eroded height; the sampler then scales the relief it re-derives by the share that survived and reads it at the
     *  pedestal that built it ({@code lift}), which puts the eroded height back at the cell. Only relief of RELIEF_LOW
     *  metres and more is cut in full: a lowland's hills stand on a low pedestal by nature and keep their present form.
     *  Continuous in every input, so neighbouring cells cannot differ by a switch. Writes {@code reg} in place. */
    static final double PEDESTAL=20,RELIEF_LOW=20,RELIEF_FULL=60,LIFT_RAMP=.25;
    static void splitRelief(float[] built,float[] eroded,float[] reg,float[] keep,float[] lift,int sea) {
        for(int i=0;i<reg.length;i++) {
            keep[i]=1;lift[i]=0;
            double r=reg[i],lowered=built[i]-eroded[i];
            if(r<=0||lowered<=0) continue;
            double pedestal=eroded[i]-r,shortfall=sea+PEDESTAL-pedestal;
            if(shortfall<=0) continue;
            double cut=Math.min(Math.min(shortfall,r),lowered)*Noise.smooth(Noise.clamp((r-RELIEF_LOW)/(RELIEF_FULL-RELIEF_LOW),0,1));
            if(cut<=0) continue;
            double k=(r-cut)/r,built0=built[i]-r;
            reg[i]=(float)(r-cut);keep[i]=(float)k;
            lift[i]=(float)(Noise.smooth(Noise.clamp((1-k)/LIFT_RAMP,0,1))*Math.max(0,built0-(pedestal+cut)));
        }
    }
    /** The cells whose 4x4 spline support holds a cut cell: the only ones that read the split. */
    static boolean[] reliefReach(PlanetGrid grid,float[] keep) {
        var reach=new boolean[keep.length];
        for(int i=0;i<keep.length;i++) {
            if(keep[i]>=1) continue;
            int face=grid.face(i),x=grid.x(i),z=grid.z(i);
            for(int dz=-2;dz<=2;dz++) for(int dx=-2;dx<=2;dx++) reach[grid.index(face,x+dx,z+dz)]=true;
        }
        return reach;
    }
    /** The regional displacement at a column, over the pedestal {@code macro}: exactly RegionalTerrain's where the erosion
     *  cut no relief nearby, and elsewhere the relief read at the pedestal that built it and scaled by the share the
     *  erosion left (see splitRelief). {@code cell} is the rounded coarse cell. */
    private double relief(int cell,int face,double u,double v,double macro,double localUplift,double localAge,double channel,double texturing) {
        if(!reliefCut[cell]) return regional.displacement(face,u,v,macro,localUplift,localAge,channel,texturing);
        // Catmull-Rom like the height and the relief it scales, so the cell's own share is read at its centre and the
        // eroded height comes back there; clamped, since the spline overshoots a step.
        double keep=Noise.clamp(grid.interpolateCubic(reliefKeep,face,u,v),0,1),lift=Math.max(0,grid.interpolateCubic(reliefLift,face,u,v));
        return keep*regional.displacement(face,u,v,macro+lift,localUplift,localAge,channel,texturing);
    }
    private int roundedCell(int face,double u,double v) {
        return grid.index(face,(int)Math.round((u+1)*grid.n*.5-.5),(int)Math.round((v+1)*grid.n*.5-.5));
    }
    /** Local relief across the cell's 3x3 neighbourhood, in metres. */
    public float relief(int cell) { return relief[cell]; }
    /** Interpolated coarse relief and floodplain extent. Exposed so a calibration probe reads exactly what
     *  the sampler reads rather than a second approximation of it. */
    public float reliefAt(int face,double u,double v) { return grid.interpolate(relief,face,u,v); }
    public float floodplainAt(int face,double u,double v) { return grid.interpolate(floodplain,face,u,v); }
    /** The stored moisture field, BEFORE the oasis lift the sampler applies on top of it. Exposed so a
     *  test can compare like with like: measuring the lift against the value at the rounded cell instead
     *  measures the bilinear interpolation between cells, which is a far larger number and has nothing to
     *  do with groundwater. */
    public float[] moistureField() { return moisture; }
    /** Runoff for landscape erosion, from the final stored climate alone. No column sampling:
     *  a fine-erosion tile cannot recursively ask for the terrain it is still constructing.
     *  Groundwater/oasis wetness is not precipitation and is deliberately absent here. */
    double erosionRunoff(int face,double u,double v) {
        if(config.topology()==PlanetConfig.Topology.CUBE) {
            var p=CubeProjection.canonical(face,u,v);face=p.face();u=p.u();v=p.v();
        } else if(config.topology()==PlanetConfig.Topology.WRAPPED) {
            u-=2*Math.floor((u+1)/2);v-=2*Math.floor((v+1)/2);
        }
        return FluvialErosion.runoff(grid.interpolate(moisture,face,u,v),grid.interpolate(temperature,face,u,v));
    }
    public float temperature(int cell) { return temperature[cell]; }
    public float moisture(int cell) { return moisture[cell]; }
    public float uplift(int cell) { return uplift[cell]; }
    public float age(int cell) { return age[cell]; }
    public float continental(int cell) { return continental[cell]; }
    public int plate(int cell) { return plate[cell]; }
    public int boundary(int cell) { return boundary[cell]; }
    /** Index into {@link #tectonics}{@code .edges()} of the boundary that deformed this cell most. */
    public int structuralEdge(int cell) { return structuralEdge[cell]; }
    public int sediment(int cell) { return sediment[cell]; }
    /** The rain a slope gains from the barrier upwind of it, and loses in its lee.
     *
     *  Exposed rather than inlined because the sampler-contract test has to subtract this response before it
     *  can judge whether the moisture field is smooth, and a test holding its own copy of these constants
     *  goes stale the moment the climate is retuned â€” which is exactly what happened when the saturation
     *  distance changed. One definition, two readers. */
    public double orographicLift(int cell) {
        return Noise.clamp((height[cell]-height[grid.neighbor(cell,-4,0)])/200,-.55,.55);
    }
    /** The rain a region gets before any barrier redistributes it, and the temperature it would have at sea
     *  level. Both are the PLANETARY terms of the climate fields with the two local responses left out - the
     *  orographic lift, which is a difference between neighbouring cells, and the elevation lapse, which
     *  follows every hill.
     *
     *  Exposed because a biome FORMATION is a regional fact and the stored fields are not: the lift alone
     *  swings moisture by up to 1.1 of its full range between one coarse cell and the next, so a vegetation
     *  model keyed on the stored field flips formation on every ridge and produces the mosaic Ecoregions
     *  exists to remove. Elevation reaches the biome field through the treeline instead, which is where a
     *  player actually reads it. One definition, two readers: deriveClimate below builds the stored fields
     *  from these, so a retune of the climate cannot leave the vegetation model describing the old one. */
    public double regionalMoisture(int face,double u,double v,double continental) {
        return .52+.30*fieldNoise(seed+31,face,u,v,3.2)+.12*(1-continental);
    }
    public double regionalMoisture(int face,double u,double v) {
        return regionalMoisture(face,u,v,grid.interpolate(continental,face,u,v));
    }
    public double regionalTemperature(int face,double u,double v) {
        double t=fieldNoise(seed+17,face,u,v,2.8)*.9;
        if(!config.latitude()) return t;
        return .9-1.9*Math.abs(climateLatitude(face,u,v))+t*.25;
    }
    /** Physical latitude for temperature and hemisphere. A column across a wrapped seam
     *  repeats the same climate even when a caller keeps continuous face coordinates. */
    double climateLatitude(int face,double u,double v) {
        if(config.topology()==PlanetConfig.Topology.CUBE)
            return Math.asin(CubeProjection.direction(face,u,v).y())/(Math.PI/2);
        if(config.topology()==PlanetConfig.Topology.WRAPPED && (v < -1 || v >= 1))
            return v-2*Math.floor((v+1)/2);
        return v;
    }
    public double landFraction() {
        int land=0;for(float h:height) if(h>config.seaLevel()) land++;
        return (double)land/height.length;
    }
    public long fingerprint() {
        if(fingerprintReady)return cachedFingerprint;
        synchronized(this) {
            if(!fingerprintReady) {
                long hash=Noise.mix(seed);
                for(int i=0;i<height.length;i++) hash=Noise.mix(hash^Float.floatToIntBits(height[i])^
                        ((long)drainage.downstream[i]<<32)^Float.floatToIntBits(moisture[i]));
                cachedFingerprint=hash;fingerprintComputations++;fingerprintReady=true;
            }
            return cachedFingerprint;
        }
    }
    int fingerprintComputations(){return fingerprintComputations;}
}
