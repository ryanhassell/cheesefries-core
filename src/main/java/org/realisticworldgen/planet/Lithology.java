package org.realisticworldgen.planet;

/** What rock a region is actually made of, and in what order the beds lie.
 *
 *  R176 and R177. {@link Geology.Province} answers "what KIND of crust is this" — volcanic, cratonic,
 *  carbonate — which is the right question for weathering, springs and sediment supply and the wrong one for
 *  a block. A province is one class covering a tenth of a continent, and the generator turned it into blocks
 *  by picking from a two- or three-entry palette with a 120 x 12 x 120 block noise. That is a MOTTLE: the
 *  same three greys everywhere, changing at no scale a player can name, with no order to it and no relation
 *  to the bands in the cliff beside it. Nobody can say "this is granite country" about a mottle.
 *
 *  So the province chooses a STRATIGRAPHIC COLUMN instead — an ordered sequence of named rock units, the
 *  sequence a borehole would pass through — and a block's rock is the unit its depth in that sequence falls
 *  in. Three things follow that the mottle could not give:
 *
 *  1. A region has one rock a player can name, because the column's units are its units and nothing else's,
 *     and it holds over the whole region rather than changing every 120 blocks.
 *  2. A face shows BANDS, in a fixed order, the same order in the next face along, because the bed a block
 *     belongs to is a function of position and not of chance. That is R177.
 *  3. The order is the same order the terrain already steps on. {@code RegionalTerrain.bedding} snaps hard
 *     ground toward bedding planes using a bed thickness and a dip datum; the constants below are THAT bed
 *     thickness and THAT datum, deliberately, so the bench a player walks out onto is the top of the bed
 *     whose colour they can see in the riser above it. Two independent sets of bedding planes in one cliff
 *     is the arbitrary-bands defect R177 names, arrived at from the other direction.
 *
 *  Which column a cell gets is read through {@link MaterialBoundary}, like the province and the sediment
 *  class, so a contact between two lithologies is an irregular curve rather than a cell edge. Nothing here
 *  invents a second partition mechanism.
 *
 *  The terrane field is what makes a traverse interesting. A province alone gives one column per province
 *  and a planet with eight rocks on it; the field cuts each province into several terranes a few cells
 *  across, each with its own column from that province's candidates, so crossing a craton passes from
 *  granite country into gneiss country without either stopping being craton.
 *
 *  R246 changed what a column SHOWS without changing what it is (its sequence, which terrain and sand provenance read,
 *  is untouched). Read cyclically, every column put four or five units down any face thirty blocks high, one bed after
 *  another at one spacing and one dip, in every climate: a lattice of stripes (R168) on most of the world's cliffs,
 *  and sandstone and terracotta under taiga. Now, with the numbers in docs/ROCK_STRATA.md:
 *
 *  1. A bed is a draw from the column by its bed index, never a slot in a repeating cycle, and a district is massive
 *     in the column's first unit or, in some districts, its second. Every other bed shows its own unit only where the
 *     district's BANDING is above that bed's threshold, thinning to a wedge where it crosses it. Banding is low in
 *     shields and lava piles and high in sedimentary basins, varies from district to district, and is highest in
 *     stepped country, where the benches are beds.
 *  2. Outside stepped country the beds FOLD with the uplift, thicken and thin laterally and bed by bed, lie under a
 *     flat cover at an unconformity in some quiet districts, and carry lenses and channel fills in sedimentary rock
 *     ({@link Profile}). In stepped country they are exactly the bench planes.
 *  3. Sandstone, red sandstone and terracotta are oxidised, arid-basin rock. They stand only where the region's HEAT
 *     says the country is hot and dry, read from the same thermal and aridity coordinates the deserts are placed on;
 *     elsewhere the same bed is greywacke (sandstone), grey-green mudstone (red sandstone) or shale (mudstone), and
 *     at the edge the beds give way a few at a time, each thinning out, so the edge is a zone and not a line.
 *  4. Which of a family's two blocks a unit takes (stone or gneiss, calcite or limestone) is a district's facies
 *     rather than an alternation every package, which was half the stripes on a face. */
public final class Lithology {
    /** The rock units. Each maps to one worldgen block through a {@code lithology/<id>} tag, and between them
     *  they are every stone type vanilla worldgen offers: this is the list R176 requires to be exhausted.
     *  New values go on the END — the ordinal is what the per-cell column table holds. */
    public enum Unit {
        /** Coarse felsic plutonic rock: the core of an old shield. */
        GRANITE,
        /** Intermediate plutonic rock, the root of a volcanic arc. */
        DIORITE,
        /** Arc lava, the ordinary rock of a continental margin. */
        ANDESITE,
        /** Undifferentiated grey basement, gneiss and hornfels: vanilla's plain stone. */
        GNEISS,
        /** Ancient basement laid bare where a shield has been stripped to its root. */
        DEEPSLATE,
        /** Flood lava. */
        BASALT,
        /** The same magma cooled slowly at depth, as a sill or a dyke swarm. */
        DOLERITE,
        /** Consolidated volcanic ash, the soft interbed between flows. */
        TUFF,
        /** Vent breccia: the broken rock a volcano throws out around itself. */
        BRECCIA,
        /** Massive limestone. */
        LIMESTONE,
        /** Karstified limestone, the rock a cave system is dissolved into. */
        KARST,
        /** Quartz sandstone. */
        SANDSTONE,
        /** The same, iron-stained: a desert basin's red beds. */
        RED_SANDSTONE,
        /** Mudstone and shale, the weak unit that weathers back to a bench. */
        MUDSTONE,
        /** Silica-carbonate rock of a mercury district; the province that carries it is hydrothermal. */
        CINNABAR,
        /** R246. Grey sandstone of a wet basin: the same sand as {@link #SANDSTONE}, never oxidised. No column names it;
         *  it is what a sandstone bed shows outside hot, arid country, painted as vanilla's plain stone. */
        GREYWACKE,
        /** R393. Serpentinite: mantle peridotite that has met water, the sheared dark-green rock that fills an
         *  ophiolite's shear zones and makes up most of what is left at the surface of one. */
        SERPENTINITE,
        /** R393. Peridotite: the unaltered mantle rock itself, in the cores of the same bodies. Harder and duller
         *  than the serpentinite round it, and the rock the whole slice is made of below the level water reached. */
        PERIDOTITE,
        /** pkg/rock. Gypsum: the pale, very soft calcium-sulfate rock of an evaporite basin's margin, the playa and the sabkha, and
         *  what anhydrite becomes wherever ground water has reached it. Dissolves fast: a gypsum cave is cut in decades. Painted as the
         *  mod's gypsum block. */
        GYPSUM,
        /** pkg/rock. Anhydrite: gypsum without its water, denser, harder and tighter, the sulfate of the deeper beds and of the driest
         *  basins (the ground water that hydrates it never reaches them). It shares the gypsum family's natural block; its distinct
         *  density, confinement and hydration state remain properties of this unit rather than a cut-stone surface finish. */
        ANHYDRITE,
        /** pkg/rock. Halite, rock salt: the thick middle of a deep dry closed basin, where the most water was taken out. The most
         *  soluble rock there is, and nearly impermeable while it is dry and whole. Painted as the mod's halite block. */
        HALITE,
        /** pkg/rock. Dolomite: limestone whose calcium has been half exchanged for magnesium, the rock of old platforms and of the carbonate
         *  beside an evaporite basin (where the basin's brine refluxed through it). Harder than limestone and a tenth as soluble, so it
         *  holds up cliffs, and karstifies far less. Painted as the mod's fine pale limestone, a natural carbonate rock. */
        DOLOMITE
    }
    private static final Unit[] UNITS=Unit.values();
    /** The stratigraphic columns, from the surface down and repeating. A unit named twice in a row is a bed
     *  twice as thick, which is how a dominant rock with thin interbeds is written: {@code BASALT, BASALT,
     *  TUFF} is a lava pile with an ash parting in it, not three equal thirds.
     *
     *  Two or three per province, because one would make a province and a rock the same thing and a traverse
     *  would then have exactly as many rocks in it as it has provinces. */
    private static final Unit[][] COLUMNS={
            // CRATON: an old shield, granite country and gneiss country, and where it has been stripped
            // deepest the basement itself.
            {Unit.GRANITE,Unit.GRANITE,Unit.GNEISS,Unit.GRANITE,Unit.DIORITE},
            {Unit.GNEISS,Unit.GNEISS,Unit.GRANITE,Unit.GNEISS,Unit.DIORITE},
            {Unit.DEEPSLATE,Unit.DEEPSLATE,Unit.GNEISS,Unit.DEEPSLATE,Unit.GRANITE},
            // METAMORPHIC: the deformed core of an orogen.
            {Unit.GNEISS,Unit.GNEISS,Unit.DIORITE,Unit.GNEISS,Unit.DEEPSLATE},
            {Unit.DIORITE,Unit.GNEISS,Unit.ANDESITE,Unit.DIORITE,Unit.GNEISS},
            {Unit.DEEPSLATE,Unit.GNEISS,Unit.DEEPSLATE,Unit.DIORITE},
            // VOLCANIC: a lava pile, an ash-and-lava arc, and a dyke-fed plateau.
            {Unit.BASALT,Unit.BASALT,Unit.TUFF,Unit.BASALT,Unit.BRECCIA},
            {Unit.ANDESITE,Unit.TUFF,Unit.ANDESITE,Unit.BRECCIA,Unit.TUFF},
            {Unit.BASALT,Unit.DOLERITE,Unit.BASALT,Unit.TUFF,Unit.DOLERITE},
            // CARBONATE: a platform, and the same platform karstified.
            {Unit.LIMESTONE,Unit.LIMESTONE,Unit.MUDSTONE,Unit.LIMESTONE,Unit.KARST},
            {Unit.KARST,Unit.LIMESTONE,Unit.KARST,Unit.MUDSTONE,Unit.LIMESTONE},
            // SANDSTONE: a quartz-sand basin and a red-bed basin.
            {Unit.SANDSTONE,Unit.SANDSTONE,Unit.MUDSTONE,Unit.SANDSTONE,Unit.LIMESTONE},
            {Unit.RED_SANDSTONE,Unit.RED_SANDSTONE,Unit.MUDSTONE,Unit.RED_SANDSTONE,Unit.SANDSTONE},
            // SEDIMENTARY: weak, mudstone-led sequences — the ones that make badlands.
            {Unit.MUDSTONE,Unit.MUDSTONE,Unit.SANDSTONE,Unit.MUDSTONE,Unit.LIMESTONE},
            {Unit.MUDSTONE,Unit.SANDSTONE,Unit.MUDSTONE,Unit.RED_SANDSTONE,Unit.MUDSTONE},
            {Unit.SANDSTONE,Unit.MUDSTONE,Unit.LIMESTONE,Unit.MUDSTONE,Unit.GNEISS},
            // ALLUVIUM sits ON rock rather than being it: what a river plain is floored by is the weak
            // sequence it was cut into, which is why an alluvial province shares the sedimentary columns.
            {Unit.MUDSTONE,Unit.SANDSTONE,Unit.MUDSTONE,Unit.MUDSTONE},
            // CINNABAR: silica-carbonate replacement over the metamorphic rock it grew in.
            {Unit.CINNABAR,Unit.TUFF,Unit.CINNABAR,Unit.GNEISS,Unit.BRECCIA},

            {Unit.SERPENTINITE,Unit.PERIDOTITE,Unit.SERPENTINITE,Unit.SERPENTINITE,Unit.GNEISS},
            // pkg/rock. DOLOMITIC PLATFORM: an old carbonate platform (or the carbonate beside an evaporite basin) whose limestone has
            // been dolomitised. Not a candidate of the carbonate province: a CARBONATE cell is given it where the cell's
            // dolomitisation ({@link Geology#dolomitisation}) says so, in place of the limestone-led platform column, so the terranes
            // the province always drew are unchanged where the degree is zero. The mudstone parting is two beds down, as the platform
            // column has it: it is the parting that makes a dolomite's blades and towers (R208) and keeps it from being the pure rock
            // of a tower karst's plain.
            {Unit.DOLOMITE,Unit.DOLOMITE,Unit.MUDSTONE,Unit.DOLOMITE,Unit.LIMESTONE}
    };
    /** Candidate columns per province ordinal, in {@link Geology.Province} order. */
    private static final int[][] BY_PROVINCE={
            {0,1,2},        // CRATON
            {3,4,5},        // METAMORPHIC
            {6,7,8},        // VOLCANIC
            {9,10},         // CARBONATE
            {11,12},        // SANDSTONE
            {13,14,15},     // SEDIMENTARY
            {16,13,14},     // ALLUVIUM
            {17},           // CINNABAR
            {18}            // ULTRAMAFIC
    };
    /** R246. How much a column's own rocks interleave, 0 to 1, in {@link #COLUMNS} order: the banding of a district
     *  of average character. A shield is one granite with the odd gneiss screen; a lava pile has its ash partings; a
     *  mudstone-led basin is bed on bed. The regional field and stepped country move each district off it. */
    private static final double[] HETEROGENEITY={
            .15,.20,.20,        // craton
            .30,.30,.30,        // metamorphic
            .35,.45,.35,        // volcanic
            .30,.30,            // carbonate
            .50,.55,            // sandstone basins
            .65,.70,.60,        // sedimentary
            .50,                // alluvium
            .40,                // cinnabar
            // R393. An ophiolite is a layered slice of ocean floor -- lavas over sheeted dykes over gabbro over the
            // mantle under them -- so its own beds do interleave, and a body shows serpentinite over most of its
            // extent with peridotite bands in it and screens of the margin's country rock caught in its base.
            .42,                // ultramafic
            .30                 // dolomitic platform
    };
    /** Which units are sedimentary, for the flat-lying-sediment measure R169 is keyed to. */
    private static boolean sedimentary(Unit unit) {
        return unit==Unit.MUDSTONE||unit==Unit.SANDSTONE||unit==Unit.RED_SANDSTONE
                ||unit==Unit.LIMESTONE||unit==Unit.KARST||unit==Unit.GREYWACKE
                ||unit==Unit.DOLOMITE||unit==Unit.GYPSUM||unit==Unit.ANHYDRITE||unit==Unit.HALITE;
    }
    /** R246. The oxidised, arid-basin units: sandstone, red sandstone, and mudstone where it is painted as terracotta. */
    public static boolean desertRock(Unit unit) {
        return unit==Unit.SANDSTONE||unit==Unit.RED_SANDSTONE||unit==Unit.MUDSTONE;
    }
    /** R246. Where desert rock stands, on the Ecoregions coordinates at sea level: the thermal band edge into the warm
     *  band is .13 and the scrub and thorn formations end at a habitability of .255, so both ramps straddle those edges.
     *  Set from where the deserts are, not guessed. The model's raw moisture does not separate them (stored moisture
     *  averaged over the cells around: p50 .62 in hot desert on SMALL against .66 in the temperate band), because a
     *  desert here is placed by the habitability continuum, tract and shelter as well as rain. Measured at seed 847
     *  (StrataReportMain) the heat is .5 or more on 97-100% of desert columns on every preset, 69-88% of scrub and
     *  thorn, 0-0.1% of the polar band, 0.1-3.7% of the boreal and 0.5-4.4% of the humid warm and hot bands; 2-14% of the
     *  cool band, which is warm, dry country lifted into it by elevation (the heat is read at sea level, because a range
     *  is not made of different rock for being tall). See {@link #heat}. */
    static final double HOT_FROM=.05,HOT_FULL=.17,ARID_FULL=.20,ARID_TO=.31;
    /** 0 where the country is too cool or too wet for oxidised basin rock, 1 where it is hot and arid, smooth between. */
    public static double heat(double thermal,double aridity) {
        return Noise.smooth(Noise.clamp((thermal-HOT_FROM)/(HOT_FULL-HOT_FROM),0,1))
                *Noise.smooth(Noise.clamp((ARID_TO-aridity)/(ARID_TO-ARID_FULL),0,1));
    }
    /** How wide a terrane is: seven coarse cells, but never more than {@link #TERRANE_MAX} blocks.
     *
     *  The cap is the important half. A landscape is a fixed SIZE — the country you can see across from a
     *  rise — and not a fixed fraction of a planet, so scaling the terrane with the cell width made the big
     *  presets worse rather than larger: at seven of LARGE's 341 m cells a terrane is 2.4 km, and a measured
     *  4096-block traverse crossed three regions carrying four rocks between them, against eighteen regions
     *  and ten rocks on SMALL over the same ground. The cap holds the walk between one rock and the next to
     *  something like a kilometre whatever the preset, which is what R176 means by landscape scale. */
    private static final double TERRANE_CELLS=7,TERRANE_MAX=1200;
    /** Bed thickness and the dip datum. These are {@code RegionalTerrain.bedding}'s own numbers and must stay
     *  identical to them: that method snaps the ground toward bedding planes at {@code 6.5+4.5*field(seed+211,
     *  ..,1500)} offset by {@code field(seed+223,..,820)*11}, and a bench whose riser is banded on a DIFFERENT
     *  set of planes is two geologies in one cliff. When R169 makes the stepped profile lithology-driven, that
     *  code should call {@link #bedThickness} and {@link #bedDatum} rather than keep its own copy. */
    private static final double BED_BASE=6.5,BED_RANGE=4.5,BED_WAVELENGTH=1500;
    private static final double DIP_AMPLITUDE=11,DIP_WAVELENGTH=820;

    private static final double BANDING_WAVELENGTH=2400,FACIES_WAVELENGTH=1800,LEAD_WAVELENGTH=2000,LEAD_STRETCH=.9,
            IRREGULAR_WAVELENGTH=2900,COVER_WAVELENGTH=5200,COVER_DEPTH_WAVELENGTH=1400,
            FOLD_WAVELENGTH=560,FOLD_MINOR_WAVELENGTH=210,FOLD_MINOR=.45,THICKEN_WAVELENGTH=900;
    /** R246. Fold amplitude in blocks: the gentle warp every basin has, what an orogen adds at full uplift, and the
     *  floor under an unconformity, whose basement was folded by a mountain belt long since worn away. A 560-block
     *  fold of amplitude A dips at up to about 2.5A/560, so the three are dips of about 1, 24 and 11 degrees before the
     *  minor octave, which roughly doubles the steepest. */
    static final double FOLD_BASIN=4,FOLD_OROGEN=100,FOLD_BASEMENT=46;
    /** R246. How deep an unconformity lies under the coarse surface, in blocks, and the banding of the cover above it. */
    static final double COVER_MIN=14,COVER_RANGE=70,COVER_BANDING=.55;
    /** R246. The share of land whose quiet districts carry a cover, and the ramp in the district field over which it comes in. */
    static final double COVER_SHARE=.12,COVER_RAMP=.06;
    /** R246. The cover sequences an unconformity carries: a limestone platform with mudstone and sandstone in it (mudstone-
     *  led in some districts, as a basement is led by its second rock), and red beds in hot arid country. */
    private static final Unit[] COVER_COOL={Unit.LIMESTONE,Unit.MUDSTONE,Unit.LIMESTONE,Unit.SANDSTONE,Unit.LIMESTONE};
    private static final int COVER_HOT=12;
    /** R393. The ophiolite column's index in {@link #COLUMNS}. */
    private static final int ULTRAMAFIC=18;
    /** pkg/rock. The dolomitic platform column's index in {@link #COLUMNS}. */
    private static final int DOLOMITIC=19;
    /** pkg/rock. THE EVAPORITE FILL: a basin's beds lie over the province's own rock as a flat sequence at an unconformity (the cover's
     *  machinery, as an ophiolite's nappe), as thick as {@link #EVAPORITE_FILL} blocks at the thickest and thinning as the basin's
     *  thickness fraction ({@link Geology#evaporite}) goes, to nothing under {@link #EVAPORITE_SKIN} blocks. Two sequences, a bull's-eye: the
     *  margin is gypsum and anhydrite with a playa's mud in them, the thick middle is salt over anhydrite. They are the cover's two
     *  sequences (the red beds and the platform of an ordinary cover), and the basin's thickness fraction takes the place of the heat, so
     *  the one gives way to the other bed by bed from {@link #EVAPORITE_SALT_FROM} to {@link #EVAPORITE_SALT_FULL}, as tongues of salt in
     *  the sulfate, which is how a facies change is seen in a section and not as a wall. Which of gypsum and anhydrite a bed SHOWS is
     *  decided by depth, not by the sequence (Profile#hydrate). */
    static final double EVAPORITE_FILL=220,EVAPORITE_SKIN=6,EVAPORITE_SALT_FROM=.35,EVAPORITE_SALT_FULL=.70,EVAPORITE_POWER=1.3;
    private static final Unit[] EVAPORITE_SALT={Unit.HALITE,Unit.ANHYDRITE,Unit.HALITE,Unit.MUDSTONE,Unit.HALITE},
            EVAPORITE_SULFATE={Unit.GYPSUM,Unit.MUDSTONE,Unit.GYPSUM,Unit.ANHYDRITE,Unit.MUDSTONE};
    /** R440. The volcanic province's lava pile and ash-and-andesite arc columns in {@link #COLUMNS}. */
    private static final int VOLCANIC_PILE=6,VOLCANIC_ARC=7;
    /** R393. How thick an ophiolite NAPPE is, in blocks: the least and the range, under the regional surface.
     *
     *  An ophiolite is a SHEET lying on a continental margin, not a plug driven through it. It is a slice of ocean
     *  floor a few kilometres thick that was scraped off and shoved up over the edge of a continent, and underneath it
     *  -- along a thrust surface a player can walk out onto where a valley has cut through the sheet -- is the
     *  margin's own basement, unchanged. So the ultramafic rock is read as the COVER of an unconformity rather than as
     *  the column itself: everything above the thrust is the ophiolite, everything below it is the column the margin
     *  would have carried without it -- drawn from {@link Geology#basement}, exactly as it would have been drawn -- and
     *  the cover machinery already gives the sheet the two things a nappe has and a column has not -- it lies FLAT,
     *  because the fold term is not applied over an unconformity, and it is BANDED, because a slice of ocean floor is
     *  lavas over dykes over gabbro over mantle and not one massive rock.
     *
     *  Without this the section through a body was a vertical wall of dark rock from the grass down to the world's
     *  floor, which is a straight line a hundred blocks long and is what R168 forbids by name; it is also not what a
     *  thrust sheet is. The map-view contact is untouched, which matters, because THAT is the contact R393 asks to
     *  follow exactly. */
    private static final double NAPPE_MIN=36,NAPPE_RANGE=70,NAPPE_WAVELENGTH=1100;
    /** R246. A contrast bed or lens thinner than this many blocks is not drawn: at block scale it prints as a dashed line. */
    static final double VISIBLE=2.0;
    private final PlanetGrid grid;
    private final long seed;
    private final byte[] column;
    /** R393. The column a cell's basement carries: its own column everywhere but under an ophiolite, where it is the
     *  column the margin would have had, drawn exactly as it would have been drawn. */
    private final byte[] baseColumn;
    private final float[] uplift;
    /** pkg/rock. {@link Geology}'s evaporite thickness fraction and hydration depth per cell, which the profile reads. */
    private final float[] evaporite,hydration;
    /** R246. The painter's regional fields per cell, built on first use once bound. Derived only from fields a restored
     *  planet rebuilds identically, and read only by the painter, so no height, water or biome depends on them. */
    private volatile Regional regional;
    private java.util.function.IntToDoubleFunction heatSource,steppedSource,heightSource;
    private record Regional(float[] heat,float[] banding,float[] lead,float[] free,float[] fold,float[] irregular,float[] cover,float[] coverTop,float[] facies,float[] thicken,float[] surface) {}
    public Lithology(long seed,PlanetGrid grid,Geology geology,float[] uplift,RockStrength strength) {
        this.grid=grid;this.seed=seed;this.uplift=uplift;column=new byte[grid.count];baseColumn=new byte[grid.count];
        evaporite=geology.evaporiteField();hydration=geology.hydrationField();
        double frequency=grid.config.side()/(2*Math.min(TERRANE_CELLS*grid.config.cellWidth(),TERRANE_MAX));
        for(int i=0;i<grid.count;i++) {
            int[] candidates=BY_PROVINCE[geology.basement(i).ordinal()];
            // A blobby field rather than a hash of the cell index: a hash would change column every cell and
            // put the whole point of this class — a region with ONE rock — back where it started.
            double terrane=(PlanetModel.fieldNoise(grid.config,seed^0x7B1D4C33L,grid.face(i),grid.u(i),grid.v(i),
                    frequency)+1)*.5;
            int drawn=strengthColumn(geology.basement(i),strength,i,uplift[i],candidates[Math.clamp((int)(terrane*candidates.length),0,candidates.length-1)]);
            // pkg/rock. A platform whose limestone has been dolomitised (old crust, or beside an evaporite basin) is dolomite in the
            // limestone-led terranes: the same terrane draw, so the dolomite comes in blobs the size of a terrane, never speckled.
            if(!Geology.LEGACY_ROCK&&geology.basement(i)==Geology.Province.CARBONATE&&drawn==LIMESTONE_LED&&terrane<geology.dolomitisation(i)) drawn=DOLOMITIC;
            baseColumn[i]=(byte)drawn;
            // R440. An edifice is the column its magma makes: the ash-and-andesite arc under a silicic cone or caldera, the
            // lava pile under a shield or a cinder field.
            if(geology.edifice(i)==1) baseColumn[i]=(byte)VOLCANIC_ARC;
            else if(geology.edifice(i)==2) baseColumn[i]=(byte)VOLCANIC_PILE;
            column[i]=geology.province(i)==Geology.Province.ULTRAMAFIC?(byte)ULTRAMAFIC:baseColumn[i];
        }
    }
    /** R408. The column the rock the erosion met paints, where that rock is not the province's ordinary one: a pluton's
     *  cells are the plutonic column -- granite in a shield or a collision belt, diorite in an arc -- and in layered
     *  country a hard bed's cells are the district's resistant sequence and a weak bed's its mudstone. So the inselberg
     *  that stands because it is granite is granite, the hogback that stands because it is sandstone is sandstone, and
     *  the strike valley stripped out of shale is shale. Everywhere else the province's own draw is kept, which is what
     *  keeps every stone type the ordinary rock of some region (LithologyTests). */
    static int strengthColumn(Geology.Province province,RockStrength strength,int cell,double uplift,int drawn) {
        if(province==Geology.Province.CINNABAR||province==Geology.Province.ULTRAMAFIC) return drawn;
        if(strength.intrusion(cell)>=.5) return province==Geology.Province.VOLCANIC||uplift<18&&province!=Geology.Province.CRATON?DIORITE_COLUMN:GRANITE_COLUMN;
        double bed=strength.bedding(cell);
        if(bed>=.5) return switch(province) {
            case SEDIMENTARY,ALLUVIUM -> SANDSTONE_LED;
            case SANDSTONE -> QUARTZ_SANDSTONE;
            case CARBONATE -> LIMESTONE_LED;
            default -> drawn;
        };
        if(bed<=-.5&&province==Geology.Province.SEDIMENTARY) return MUDSTONE_LED;
        return drawn;
    }
    /** R408. Indices into {@link #COLUMNS}: the granite-led and diorite-led plutonic columns, and the resistant and weak
     *  sequences of layered country. */
    private static final int GRANITE_COLUMN=0,DIORITE_COLUMN=4,QUARTZ_SANDSTONE=11,LIMESTONE_LED=9,SANDSTONE_LED=15,MUDSTONE_LED=13;
    /** Bed thickness in blocks at a point on the surface. Varies slowly, so a range is not one wedding cake. */
    public double bedThickness(int face,double u,double v) {
        return BED_BASE+BED_RANGE*RegionalTerrain.field(seed+211,grid.config,face,u,v,BED_WAVELENGTH);
    }
    /** The dip datum in blocks: beds are the surfaces of constant {@code y + bedDatum}, so the gradient of
     *  this field IS the dip. It is a smooth field wavelengths longer than a landscape, which is what makes
     *  the dip consistent across a region instead of decided per column — the defect R177 names. */
    public double bedDatum(int face,double u,double v) {
        return RegionalTerrain.field(seed+223,grid.config,face,u,v,DIP_WAVELENGTH)*DIP_AMPLITUDE;
    }
    /** The stratigraphy under one block column, resolved once per column and read at many heights.
     *
     *  R246. What the beds DO is the region's: in stepped country the painted beds are exactly the bench planes
     *  ({@link #bedThickness}, {@link #bedDatum}), because a bench is the top of a bed. Everywhere else, in proportion to how
     *  little the ground is stepped:
     *  <ul>
     *  <li>they FOLD, by a smooth two-octave structural surface whose amplitude is the uplift's: a warp of a few blocks
     *      in a basin, folds dipping thirty degrees and more in an orogen;</li>
     *  <li>they vary in THICKNESS, laterally (a district thickens its beds and thins them again a few hundred blocks on)
     *      and bed by bed, each bed's base moved by up to 0.42 of a bed where the district is irregular;</li>
     *  <li>in a cover district a flat sequence lies across the folded one at an UNCONFORMITY some tens of blocks under
     *      the regional surface, and the cover thins out by the unconformity rising out of the ground at its edge;</li>
     *  <li>in sedimentary rock a bed can carry LENSES and channel fills, elongated in a direction of their own.</li>
     *  </ul>
     *  Every choice is keyed on the bed index and the region's column, never on the block, so a bed is the same unit
     *  wherever it is exposed and two faces a valley apart show the same bands in the same order (R177). Where a bed
     *  crosses its threshold on banding or heat it thins over {@link #TAPER} of the field rather than stopping at a wall.
     *
     *  Safe to share between threads: a one-bed memo (one reference) and a one-height cache (one long) make consecutive
     *  heights in a bed a lookup, and a race between two readers only recomputes them. */
    public static final class Profile {
        /** How much of the banding (or heat) field a bed takes to pinch out. */
        static final double TAPER=.12,HEAT_TAPER=.15;
        /** An interbed fills at least this share of its bed; the rest of the bed stays the region's rock. */
        static final double THINNEST=.3;

        static final double SECOND_SHARE=.35,LEAD_DITHER=.08,LEAD_TAPER=.05;
        /** A mudstone basin is sand-led in half its districts: the mudstone-led columns are the commonest on the larger
         *  planets, and led by mudstone at the ordinary share they made it more than a quarter of the land's surface rock. */
        static final double MUDSTONE_SECOND=.5;
        /** Over how much of the facies field a bed turns from one block of a family to the other. */
        static final double FACIES_TAPER=.2;
        /** The district contacts (lead rock, facies, heat, cover) take a new threshold every STEP beds and blend between,
         *  and within a bed each takes a share of the bed that grows across the contact: where one crosses a face it
         *  interfingers, tongue by tongue, instead of flipping bed by bed or standing as a vertical wall. */
        static final int STEP=4;
        /** The most a bed's base moves, as a share of a bed, where the district is fully irregular. Under a half, so beds
         *  never cross. */
        static final double JITTER=.42;
        /** Heights a bed is read at to lay out the rocks in it. */
        static final int SLICES=24;
        /** Lens and channel-fill bodies, in blocks along and across their elongation, and the field value they start at. */
        static final double LENS_ALONG=150,LENS_ACROSS=38,LENS_BAR=.3;
        private static final long SLOW=0x2545F4914F6CDD1DL,JIT=0x7F4A7C159E3779B9L,LENS=0x94D049BB133111EBL,
                COVER=0xC0FEC0FEC0FEL,GOLDEN=0x9E3779B97F4A7C15L;
        private final Unit[] sequence,coverCool,coverHot;
        private final Unit second;
        private final double bed,datum,fold,coverBase,banding,heat,facies,lead,irregular,lens,lx,lz;
        /** The planet's key for where beds lie and what each bed draws: the same on both sides of a contact between two
         *  regions, so the rock changes there and the beds, and which of them are interbeds, run on. */
        private final long beds;
        private Bed memo;
        /** One bed of the column: its bounds in level units, its draws, and a lens if it carries one. */
        private static final class Bed {
            final boolean above;final double low,high,secondCut,keepCut,faciesCut,contrastCut,lensLow,lensHigh;
            final int ownIndex,coverIndex;final Unit lens;
            /** R218. The bed's index on its own geometry (the cover's or the folded sequence's). */
            final long index;
            /** The code of every height in the bed when it is one rock from base to top, else -1. Set before publication. */
            int constant=-1;
            /** The code at each of SLICES heights through the bed where it is not one rock. Set before publication. */
            int[] codes;
            Bed(long index,boolean above,double low,double high,double secondCut,double keepCut,double faciesCut,double contrastCut,
                int ownIndex,int coverIndex,double lensLow,double lensHigh,Unit lens) {
                this.index=index;this.above=above;this.low=low;this.high=high;this.secondCut=secondCut;this.keepCut=keepCut;this.faciesCut=faciesCut;
                this.contrastCut=contrastCut;this.ownIndex=ownIndex;this.coverIndex=coverIndex;this.lensLow=lensLow;this.lensHigh=lensHigh;this.lens=lens;
            }
        }
        /** A flat, fully banded, hot profile with an even facies and no folds, cover or lenses. For tests. */
        public Profile(Unit[] sequence,double bed,double datum) {
            this(sequence,bed,datum,0,Double.POSITIVE_INFINITY,sequence,sequence,1,1,.5,1,0,0,0,0,1);
        }
        Profile(Unit[] sequence,double bed,double datum,double fold,double coverBase,Unit[] coverCool,Unit[] coverHot,double banding,
                double heat,double facies,double lead,double irregular,double lens,double lx,double lz,long beds) {
            this.sequence=sequence;this.bed=bed;this.datum=datum;this.fold=fold;this.coverBase=coverBase;
            this.coverCool=coverCool;this.coverHot=coverHot;
            this.banding=banding;this.heat=heat;this.facies=facies;this.lead=lead;this.irregular=irregular;this.lens=lens;
            this.lx=lx;this.lz=lz;this.beds=beds;
            Unit other=sequence[0];for(var unit:sequence) if(unit!=sequence[0]) {other=unit;break;}
            second=other;
        }
        public Unit[] sequence() {return sequence;}
        /** Every unit the beds over the unconformity can draw from: the platform cover of a quiet district, or, over an
         *  ophiolite (R393), the nappe's own serpentinite, peridotite and screen, which is read as the cover of the belt's
         *  basement. */
        public java.util.EnumSet<Unit> coverUnits() {
            var units=java.util.EnumSet.noneOf(Unit.class);
            units.addAll(java.util.Arrays.asList(coverCool));units.addAll(java.util.Arrays.asList(coverHot));
            return units;
        }
        /** The mean bed thickness here, in blocks, after the lateral thickening. */
        public double bed() {return bed;}
        public double datum() {return datum;}
        /** 0 where the region is one massive rock, 1 where every bed shows its own unit. */
        public double banding() {return banding;}
        /** 0 where oxidised desert rock cannot stand, 1 in hot arid country. */
        public double heat() {return heat;}
        /** Share of family units that take their named block rather than vanilla's. */
        public double facies() {return facies;}
        /** The district field that decides whether its massive rock is the column's first unit or, below
         *  {@link #SECOND_SHARE}, its second: a granite craton has gneiss districts. */
        public double lead() {return lead;}
        /** How far the beds are folded here: the structural offset added to the datum under any unconformity. */
        public double fold() {return fold;}
        /** The height of the unconformity, above which the beds are the flat cover; infinite where there is none. */
        public double unconformity() {return coverBase;}
        /** The structural offset of the bed through a height: what a surface of constant level is lifted by. */
        public double offset(double y) {return datum+(y>coverBase?0:fold);}
        /** Continuous phase of the actual bed surface through {@code y}. Its horizontal gradient and vertical
         * derivative define the bed's strike and dip; exposed for the shared structural layer rather than
         * reimplementing Lithology's folds, unconformity and lateral bed thickening there. */
        public double structuralLevel(double y) {return level(y);}
        /** The thickness in blocks of the bed through a height. */
        public double thickness(double y) {Bed m=bedAt(y);return (m.high-m.low)*bed;}
        /** R218. The index of the bed through a height: the same number wherever that bedding surface is exposed, so a key made
         *  from it follows the bed through folds and across slopes. Beds over an unconformity are numbered on the cover's own
         *  geometry, and the key carries which of the two it is. */
        public long bedIndex(double y) {Bed m=bedAt(y);return m.above?m.index^0x5DEECE66DL<<20:m.index;}
        /** R218. How far up its bed a height lies on the bedding surface, 0 at the bed's base and 1 at its top. */
        public double bedFraction(double y) {
            boolean above=y>coverBase;double s=level(y);Bed m=bedAt(above,s);
            return Noise.clamp((s-m.low)/(m.high-m.low),0,1);
        }
        /** Ten independent bits of a hash as a uniform draw, 0..1: six draws from one mix. */
        private static double draw(long hash,int field) {return (hash>>>(10*field)&0x3FF)/1024.0;}
        private double level(double y) {return (y+datum+(y>coverBase?0:fold))/bed;}
        private static double jitter(long key,long k,double amplitude) {
            // Fibonacci hashing, not a full mix: three of these are paid for every bed, and the top bits of one multiply are
            // already uniform over consecutive bed indices.
            return amplitude==0?0:(((key^JIT)+k*GOLDEN)*0xBF58476D1CE4E5B9L>>>11)*0x1.0p-53*2*amplitude-amplitude;
        }
        private Bed bedAt(double y) {return bedAt(y>coverBase,level(y));}
        private Bed bedAt(boolean above,double s) {
            Bed m=memo;
            if(m!=null&&m.above==above&&s>=m.low&&s<m.high) return m;
            long k0=(long)Math.floor(s),geometry=above?beds^COVER:beds;
            double amplitude=irregular*JITTER,b0=k0+jitter(geometry,k0,amplitude),low,high;long k;
            if(s<b0) {k=k0-1;low=k+jitter(geometry,k,amplitude);high=b0;}
            else {
                double b1=k0+1+jitter(geometry,k0+1,amplitude);
                if(s>=b1) {k=k0+1;low=b1;high=k+1+jitter(geometry,k+1,amplitude);}
                else {k=k0;low=b0;high=b1;}
            }
            // Keyed on the planet like the geometry: a bed that is an interbed on one side of a contact between two regions is
            // an interbed on the other, of that region's rock, rather than ending at the contact in a vertical cut.
            long h=Noise.mix(geometry+k*GOLDEN);
            long step=Math.floorDiv(k,STEP);double t=Noise.smooth((k-step*STEP)/(double)STEP);
            long a=Noise.mix(geometry^SLOW^step*GOLDEN),b=Noise.mix(geometry^SLOW^(step+1)*GOLDEN);
            double thick=(high-low)*bed;
            // Every choice in a bed is a cut on the height through it, 0 at its base and 1 at its top: below the cut one
            // rock, above it the other. Worked out once per bed; a block then compares its height with them.
            double contact=(above||sequence[0]!=Unit.MUDSTONE?SECOND_SHARE:MUDSTONE_SECOND)+(Noise.lerp(draw(a,0),draw(b,0),t)-.5)*LEAD_DITHER;
            double secondCut=Noise.clamp((contact-lead)/LEAD_TAPER+.5,0,1);
            double keepCut=Noise.clamp((heat-Noise.lerp(draw(a,1),draw(b,1),t)*(1-HEAT_TAPER))/HEAT_TAPER,0,1);
            double faciesCut=Noise.clamp((facies-Noise.lerp(draw(a,2),draw(b,2),t)*(1-FACIES_TAPER))/FACIES_TAPER,0,1);
            double band=above?Math.max(banding,COVER_BANDING):banding;
            double contrastCut=(THINNEST+(1-THINNEST)*draw(h,2))*Noise.clamp((band-draw(h,0)*(1-TAPER))/TAPER,0,1);
            if(contrastCut*thick<VISIBLE) contrastCut=0;
            // No sliver of a rock thinner than a couple of blocks at the top or base of a bed: at block scale it prints as a dashed line.
            secondCut=snap(secondCut,thick);keepCut=snap(keepCut,thick);faciesCut=snap(faciesCut,thick);
            int ownIndex=(int)(draw(h,1)*sequence.length),coverIndex=(int)(draw(h,1)*coverCool.length);
            double lensLow=0,lensHigh=0;Unit lensUnit=null;
            if(lens>0&&!above) {
                long g=Noise.mix(h^LENS);
                if(draw(g,4)<.5) {
                    double angle=draw(g,0)*Math.PI,c=Math.cos(angle),sn=Math.sin(angle);
                    double body=Noise.value(g,(lx*c+lz*sn)/LENS_ALONG,0,(lz*c-lx*sn)/LENS_ACROSS);
                    double size=Noise.clamp((body-LENS_BAR)/(1-LENS_BAR),0,1)*lens;
                    double centre=.3+.4*draw(g,1),half=.5*size*(.45+.55*draw(g,2));
                    if(2*half*thick>=VISIBLE) {
                        lensLow=centre-half;lensHigh=centre+half;
                        lensUnit=sequence[(int)(draw(g,3)*sequence.length)];
                        if(lensUnit==sequence[0]) lensUnit=second;
                    }
                }
            }
            m=new Bed(k,above,low,high,secondCut,keepCut,faciesCut,contrastCut,ownIndex,coverIndex,lensLow,lensHigh,lensUnit);
            // Most beds are one rock from base to top: then the answer does not depend on the height at all.
            if(lensUnit==null&&whole(secondCut)&&whole(keepCut)&&whole(faciesCut)&&whole(contrastCut)) m.constant=decide(m,.5);
            else {
                // Otherwise the bed is read at SLICES heights and every run of one rock thinner than VISIBLE blocks is given
                // to the thicker of its neighbours, whatever combination of cuts made it: two cuts a block apart, a lens
                // edge beside an interbed. At block scale such a run prints as a dashed line.
                int[] codes=new int[SLICES];
                for(int i=0;i<SLICES;i++) codes[i]=decide(m,(i+.5)/SLICES);
                double perSlice=thick/SLICES;
                for(boolean merged=true;merged;) {
                    merged=false;
                    for(int start=0;start<SLICES;) {
                        int end=start;while(end<SLICES&&codes[end]==codes[start]) end++;
                        if((end-start)*perSlice<VISIBLE&&(start>0||end<SLICES)) {
                            int below=start>0?codes[start-1]:-1,above2=end<SLICES?codes[end]:-1;
                            int belowRun=0;for(int i=start-1;i>=0&&codes[i]==below;i--) belowRun++;
                            int aboveRun=0;for(int i=end;i<SLICES&&codes[i]==above2;i++) aboveRun++;
                            int fill=belowRun>=aboveRun?below:above2;
                            for(int i=start;i<end;i++) codes[i]=fill;
                            merged=true;break;
                        }
                        start=end;
                    }
                }
                boolean one=true;for(int code:codes) if(code!=codes[0]) one=false;
                if(one) m.constant=codes[0]; else m.codes=codes;
            }
            memo=m;
            return m;
        }
        private static boolean whole(double cut) {return cut==0||cut==1;}
        private static double snap(double cut,double thick) {return cut*thick<VISIBLE?0:(1-cut)*thick<VISIBLE?1:cut;}
        /** Ordinal of the unit at a height, and bit 8 set where it takes its family's named block. */
        private int decide(double y) {
            boolean above=y>coverBase;double s=level(y);
            Bed m=bedAt(above,s);
            int code=m.constant>=0?m.constant:m.codes[Math.min(SLICES-1,(int)((s-m.low)/(m.high-m.low)*SLICES))];
            return above&&hydrationLevel==hydrationLevel?hydrate(code,y):code;
        }
        /** pkg/rock. Where ground water has reached it anhydrite is gypsum: over {@link #hydrationLevel} a bed of the sequence that is
         *  anhydrite shows as gypsum, and under it a bed that is gypsum shows as anhydrite. The sequence names a bed's rock family; this
         *  is what depth does to it. NaN (no evaporite here) leaves every unit as drawn. */
        private int hydrate(int code,double y) {
            int unit=code&0xFF;
            if(unit==ANHYDRITE&&y>hydrationLevel) return GYPSUM|code&~0xFF;
            if(unit==GYPSUM&&y<=hydrationLevel) return ANHYDRITE|code&~0xFF;
            return code;
        }
        private static final int ANHYDRITE=Unit.ANHYDRITE.ordinal(),GYPSUM=Unit.GYPSUM.ordinal();
        /** pkg/rock. The height under which anhydrite stands in an evaporite cover and over which it has hydrated; NaN where there is no
         *  evaporite cover. Set once by {@link Lithology#profile} before the profile is shared. */
        double hydrationLevel=Double.NaN;
        private int decide(Bed m,double f) {
            Unit[] seq;Unit unit;

            boolean seconded=f<m.secondCut;
            if(m.above) {
                // Red beds where the cover is hot and arid, grading into the cool cover a tongue at a time.
                seq=f<m.keepCut?coverHot:coverCool;unit=seconded?seq[1]:seq[0];
            } else {
                seq=sequence;unit=seconded?second:sequence[0];
            }
            Unit own=seq[m.above?Math.min(m.coverIndex,seq.length-1):m.ownIndex];
            if(own!=unit&&f<m.contrastCut) unit=own;
            if(m.lens!=null&&f>=m.lensLow&&f<m.lensHigh) unit=m.lens;
            boolean expanded=f<m.faciesCut;
            if(desertRock(unit)) {
                boolean kept=f<m.keepCut;
                // A mudstone is grey shale unless it is oxidised, and only the oxidised one is terracotta.
                if(unit==Unit.MUDSTONE) expanded=!kept;
                // A sandstone is greywacke unless oxidised; a red bed, unoxidised, is the grey-green mudstone of a wet basin.
                else if(!kept) {unit=unit==Unit.SANDSTONE?Unit.GREYWACKE:Unit.MUDSTONE;expanded=true;}
            }
            return unit.ordinal()|(expanded?1<<8:0);
        }
        /** The unit at a block height. The surface pass asks for the unit and then its family block at the same height, so
         *  the last answer is kept, packed with its height into one field, which a racing thread reads whole or not at all. */
        private long last=Long.MIN_VALUE;
        private int code(double y) {
            int whole=(int)y;
            if(whole!=y) return decide(y);
            long seen=last;
            if(seen!=Long.MIN_VALUE&&(int)(seen>>>32)==whole) return (int)seen&0x1FF;
            int code=decide(y);
            last=(long)whole<<32|code;
            return code;
        }
        public Unit at(double y) {return UNITS[code(y)&0xFF];}
        /** Whether the unit at a height takes its family's named block (RockFamily) rather than the vanilla one. */
        public boolean expanded(double y) {return (code(y)&1<<8)!=0;}
        /** Whether a desert-rock bed at this height would stand: the heat test {@link #at} applies, for vanilla's
         *  own sandstone laid under beach sand. */
        public boolean hot(double y) {
            boolean above=y>coverBase;double s=level(y);
            Bed m=bedAt(above,s);
            return (s-m.low)/(m.high-m.low)<m.keepCut;
        }
        /** Share of the sequence that is sedimentary, 0..1. */
        public double sedimentaryShare() {return share(sequence);}
    }
    private static double share(Unit[] sequence) {
        int n=0;for(var unit:sequence) if(sedimentary(unit)) n++;
        return (double)n/sequence.length;
    }
    /** R246. Hands this lithology the regional inputs it cannot build itself, all read per coarse cell on first use: the
     *  {@link #heat} of the country, from the ecoregion coordinates; how stepped it is, from StrataField; and the coarse
     *  height an unconformity is hung under. PlanetModel binds them after construction; until then (and in a lithology
     *  nobody binds) every column is hot, flat and unfolded, and its banding comes from its rock alone. */
    public void bind(java.util.function.IntToDoubleFunction heat,java.util.function.IntToDoubleFunction stepped,
                     java.util.function.IntToDoubleFunction height) {
        heatSource=heat;steppedSource=stepped;heightSource=height;
    }
    private double district(long salt,int cell,double wavelength) {
        double frequency=grid.config.side()/(2*Math.max(wavelength,4*grid.config.cellWidth()));
        return (PlanetModel.fieldNoise(grid.config,seed^salt,grid.face(cell),grid.u(cell),grid.v(cell),frequency)+1)*.5;
    }
    private Regional regional() {
        Regional built=regional;
        if(built!=null) return built;
        synchronized(this) {
            if(regional!=null) return regional;
            boolean bound=heatSource!=null&&steppedSource!=null&&heightSource!=null;
            int n=grid.count;
            float[] heat=new float[n],banding=new float[n],lead=new float[n],free=new float[n],fold=new float[n],
                    irregular=new float[n],cover=new float[n],coverTop=new float[n],facies=new float[n],thicken=new float[n];
            // R393. The coarse surface itself, which the ophiolite nappe's base is hung under. The cover's own coverTop
            // is this minus a depth draw and cannot be read back for it.
            float[] surface=new float[n];
            for(int i=0;i<n;i++) {
                double stepped=bound?steppedSource.applyAsDouble(i):0,loose=1-stepped;
                heat[i]=bound?(float)heatSource.applyAsDouble(i):1;
                // A district's character: the rock's own heterogeneity, most districts well under it and a few near twice
                // it. Stepped country is banded by definition: its benches are the tops of its beds.
                double d=district(0x3C6EF372L,i,BANDING_WAVELENGTH);
                banding[i]=(float)Noise.clamp(Math.max(HETEROGENEITY[column[i]]*1.8*d*d*d,.95*stepped),0,1);
                lead[i]=(float)Noise.clamp(.5+LEAD_STRETCH*(2*district(0x1F83D9ABL,i,LEAD_WAVELENGTH)-1),0,.9999);
                free[i]=(float)loose;
                facies[i]=(float)Noise.smooth(Noise.clamp((2*district(0x243F6A88L,i,FACIES_WAVELENGTH)-1)*4+.5,0,1));
                thicken[i]=(float)Math.exp(.8*(2*district(0x85A308D3L,i,THICKEN_WAVELENGTH)-1));
                if(!bound) {coverTop[i]=Float.POSITIVE_INFINITY;surface[i]=Float.POSITIVE_INFINITY;continue;}
                surface[i]=(float)heightSource.applyAsDouble(i);
                // Folds follow uplift, which is the model's own measure of how hard the ground has been squeezed. A cover
                // is kept where the ground has NOT been raised since, so it is stripped from active orogens; which of the
                // quiet districts carries one is set after the loop, from the planet's own distribution.
                double raised=Noise.smooth(Noise.clamp((uplift[i]-6)/45,0,1));
                cover[i]=(float)(loose*district(0x6A09E667L,i,COVER_WAVELENGTH)*(1-Noise.smooth(Noise.clamp((uplift[i]-22)/18,0,1))));
                fold[i]=(float)(loose*(FOLD_BASIN+FOLD_OROGEN*raised));
                coverTop[i]=(float)(heightSource.applyAsDouble(i)-COVER_MIN-COVER_RANGE*district(0xBB67AE85L,i,COVER_DEPTH_WAVELENGTH));
                double r=district(0x3C6EF373L,i,IRREGULAR_WAVELENGTH);
                irregular[i]=(float)(loose*Noise.smooth(Noise.clamp(r*1.8-.4,0,1)));
            }
            if(bound) {
                // A share of the land, not a noise level: a threshold on the district field covered 0.8% of SMALL and 30% of
                // CUBE, because how much quiet ground a planet has differs. The bar is the planet's own quantile over land.
                int land=0;float[] candidates=new float[n];
                for(int i=0;i<n;i++) if(heightSource.applyAsDouble(i)>grid.config.seaLevel()) candidates[land++]=cover[i];
                float[] sorted=java.util.Arrays.copyOf(candidates,land);java.util.Arrays.sort(sorted);
                double bar=land==0?1:Math.max(.05,sorted[(int)((land-1)*(1-COVER_SHARE))]);
                for(int i=0;i<n;i++) {
                    double covered=Noise.smooth(Noise.clamp((cover[i]-bar)/COVER_RAMP,0,1));
                    cover[i]=(float)covered;
                    fold[i]=(float)Noise.lerp(fold[i],Math.max(fold[i],free[i]*FOLD_BASEMENT),covered);
                }
            }
            built=new Regional(heat,banding,lead,free,fold,irregular,cover,coverTop,facies,thicken,surface);
            if(bound) regional=built;
            return built;
        }
    }
    public Profile profile(double blockX,double blockZ) {
        var p=grid.facePoint(blockX,blockZ);
        // The face grid form of MaterialBoundary.cell, not the block form: the block form's first act is to
        // work out the same face point again, and this is called once per block column of every land chunk.
        // The two expressions are the ones that method uses, so the cell it answers is unchanged.
        return profile(MaterialBoundary.cell(grid,seed,p.face(),(p.u()+1)*grid.n*.5-.5,(p.v()+1)*grid.n*.5-.5),p.face(),p.u(),p.v());
    }
    public Profile profile(int cell,int face,double u,double v) {
        int c=column[cell];var r=regional();var config=grid.config;
        double facies=grid.interpolate(r.facies,face,u,v);
        double loose=grid.interpolate(r.free,face,u,v),banding=grid.interpolate(r.banding,face,u,v);
        double bed=bedThickness(face,u,v),fold=0,coverBase=Double.POSITIVE_INFINITY;
        if(loose>0) {
            double amplitude=grid.interpolate(r.fold,face,u,v);
            if(amplitude>0) fold=amplitude*(RegionalTerrain.field(seed+2467,config,face,u,v,FOLD_WAVELENGTH)
                    +FOLD_MINOR*RegionalTerrain.field(seed+2473,config,face,u,v,FOLD_MINOR_WAVELENGTH));
            // Beds thicken and thin across a district, and banded districts are thin-bedded: a finely laminated shale is
            // the far end of the same scale as a massive granite.
            double thicken=grid.interpolate(r.thicken,face,u,v)*(1-.5*banding*banding);
            bed*=Noise.lerp(1,thicken,loose);
            // The cover pinches out by its base rising out of the ground: no vertical wall at a cover district's edge.
            double covered=grid.interpolate(r.cover,face,u,v);
            if(covered>0) coverBase=grid.interpolate(r.coverTop,face,u,v)+(1-covered)*400;
        }
        // The cover is its own basin fill, whatever it lies on: red beds where the country is hot and arid, else a
        // limestone platform. Its beds are keyed on the planet, not the basement, so they run on unbroken over a
        // contact in the rock beneath.
        double heat=grid.interpolate(r.heat,face,u,v);
        double lens=share(COLUMNS[c])>=.6?.9*loose:0;
        Unit[] sequence=COLUMNS[c],coverCool=COVER_COOL,coverHot=COLUMNS[COVER_HOT];
        if(c==ULTRAMAFIC) {
            // R393. The nappe: the ophiolite is what lies ABOVE the thrust and the belt's own basement is what lies
            // below it. Its base is hung under the regional surface, wandering over a landscape's wavelength, so a
            // valley cut deep enough through a body exposes the thrust and the gneiss under it -- which is where a
            // geologist would go to prove the sheet is a sheet.
            coverCool=coverHot=sequence;
            sequence=COLUMNS[baseColumn[cell]];
            double surface=grid.interpolate(r.surface,face,u,v);
            coverBase=Double.isFinite(surface)
                    // The draw is taken to 0..1: a signed one put the thrust ABOVE the ground wherever it went negative,
                    // which on the first SMALL render erased whole bodies from the surface they were sited on.
                    ?surface-NAPPE_MIN-NAPPE_RANGE*.5*(1+RegionalTerrain.field(seed+3461,config,face,u,v,NAPPE_WAVELENGTH))
                    :Double.POSITIVE_INFINITY;
            lens=0;
        }
        // pkg/rock. An evaporite basin: its beds lie as a flat sequence over the province's own rock, as thick as the basin is deep, and
        // pinch out as the basin's thickness fraction goes to nothing. Never over an ophiolite, whose nappe is the cover there.
        double hydrationLevel=Double.NaN;
        double basin=c==ULTRAMAFIC||Geology.LEGACY_ROCK?0:grid.interpolate(evaporite,face,u,v);
        if(basin>0) {
            double surface=grid.interpolate(r.surface,face,u,v),fill=EVAPORITE_FILL*Math.pow(basin,EVAPORITE_POWER);
            if(Double.isFinite(surface)&&fill>=EVAPORITE_SKIN) {
                coverCool=EVAPORITE_SULFATE;coverHot=EVAPORITE_SALT;
                heat=Noise.smooth(Noise.clamp((basin-EVAPORITE_SALT_FROM)/(EVAPORITE_SALT_FULL-EVAPORITE_SALT_FROM),0,1));
                coverBase=surface-fill;
                hydrationLevel=surface-grid.interpolate(hydration,face,u,v);
                lens=0;
            }
        }
        var profile=new Profile(sequence,bed,bedDatum(face,u,v),fold,coverBase,coverCool,coverHot,banding,heat,facies,
                grid.interpolate(r.lead,face,u,v),grid.interpolate(r.irregular,face,u,v),lens,u*config.side()*.5,v*config.side()*.5,
                Noise.mix(seed^0xC0FEL));
        profile.hydrationLevel=hydrationLevel;
        return profile;
    }
    /** The rock unit exposed at a block. Convenience for tests and one-off lookups; the surface builder
     *  resolves a {@link Profile} once per column instead. */
    public Unit unit(double blockX,double blockZ,double y) {return profile(blockX,blockZ).at(y);}
    /** The column a cell carries, for area statistics that must not go through the block-level warp. */
    public Unit[] sequence(int cell) {return COLUMNS[column[cell]];}
    /** How strongly this ground is FLAT-LYING SEDIMENTARY rock, 0 to 1 — the signature R169 keys its stepped
     *  relief to. Two factors, and both are required: the column has to be sedimentary at all, and the beds
     *  have to be lying flat, because the same limestone stood on end makes a hogback rather than a mesa.
     *  Flatness is read from uplift, which is the model's measure of how hard the ground has been deformed. */
    public double flatLyingSediment(double blockX,double blockZ) {
        var p=grid.facePoint(blockX,blockZ);
        int cell=MaterialBoundary.cell(grid,seed,p.face(),(p.u()+1)*grid.n*.5-.5,(p.v()+1)*grid.n*.5-.5);
        // The sequence alone, not a Profile: this shapes terrain while the model is still being built, before the
        // painter's heat and banding exist, and it must never depend on them.
        // R393: the basement's, so an ophiolite nappe changes no bench of the stepped country it lies on.
        double share=share(COLUMNS[baseColumn[cell]]);
        return share*Noise.clamp(1-grid.interpolate(uplift,p.face(),p.u(),p.v())/34,0,1);
    }
    public static Unit unitOf(int ordinal) {return UNITS[ordinal];}
    /** R218. A cell's regional heat ({@link #heat}), 0 to 1, the value a Profile interpolates. */
    double heatOf(int cell) {return regional().heat[cell];}
    /** R218. How far a cell's district lies under a flat cover at an unconformity, 0 to 1. */
    double coverOf(int cell) {return regional().cover[cell];}
}
