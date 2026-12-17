package org.realisticworldgen.planet;

public final class CaveDecorDials {
    private CaveDecorDials() {}

    // ------------------------------------------------------------------------------------------------ the environment fields (CaveEnvironment)
    /** Recharge (mm a year, {@link WaterTable#recharge}) at which the drip supply is full. The planet's own recharge is about 15 to 75 percent of the rain surplus. */
    public static final double RECHARGE_REF=380;
    /** Geothermal gradient on the climate scale, per block of depth: 4.6 times the lapse rate (about 30 degrees a kilometre against 6.5), capped at a depth of
     *  {@link #GEOTHERM_DEPTH_CAP} blocks. */
    public static final double GEOTHERM=4.6*PlanetModel.LAPSE_PER_METRE;
    public static final double GEOTHERM_DEPTH_CAP=140;
    /** The radius ({@code sqrt(halfWidth x halfHeight)}, blocks) at which a passage starts to count as a hall, and at which it is wholly one; a room is at least {@link #SHOW_ROOM}. */
    public static final double SHOW_R0=3.5,SHOW_R1=13,SHOW_ROOM=.8;
    /** Blocks of rock over the roof at which the cover starts to cut the drip (a thick cover is a slow, thin drip) and at which it is cut by half. */
    public static final double COVER_THIN=6,COVER_THICK=120;
    /** Daylight: full within {@code LIGHT_FULL} blocks of a mouth's axis (less its radius), none beyond {@code LIGHT_REACH}; a skylight is this much dimmer. */
    public static final double LIGHT_FULL=4,LIGHT_REACH=34,SKYLIGHT_DIM=.8;
    /** What the passage types hold: how damp the air is at the strongest rain, and how much of the water drips (the rest is stream or flood). */
    public static final double HUMID_EPIPHREATIC=.85,HUMID_PHREATIC=.95,HUMID_VADOSE=.6,HUMID_ROOM=.5,HUMID_SHAFT=.7,HUMID_SUMP=1;
    public static final double DRIP_EPIPHREATIC=.9,DRIP_PHREATIC=.7,DRIP_VADOSE=.8,DRIP_ROOM=1,DRIP_SHAFT=.6,DRIP_SUMP=.3;
    /** A passage with a lake in it is dripped on this much as one without, a flooded passage this much (what falls on a roof over water is the water table's, not a drip). */
    public static final double DRIP_LAKE=.5,DRIP_FLOODED=.25;

    // ------------------------------------------------------------------------------------------------ the regional multiplier and the clusters
    /** Wavelength (blocks) of the regional richness noise, and the power it is raised to (higher: more of the cave bare and fewer places dense). */
    public static final double REGION_SCALE=64,REGION_POWER=2.4;
    /** The adornment of an ordinary passage and the extra a full hall adds ({@code BASE + SHOW x show}). */
    public static final double ADORN_BASE=.16,ADORN_SHOW=.84;
    /** The cluster noise: wavelength (blocks), and where on its 0..1 value it starts to be a cluster and where it is full. */
    public static final double CLUMP_SCALE=9,CLUMP_LO=.50,CLUMP_HI=.72;
    /** How much longer a cluster is along the joint than across it (a curtain): the along coordinate is divided by this, so the noise is this much longer that way. */
    public static final double CLUMP_STRETCH=2.6;

    // ------------------------------------------------------------------------------------------------ speleothems
    /** The chance of a stalactite and of a stalagmite in a column at adornment 1 inside a full cluster. */
    public static final double STALACTITE_P=.62,STALAGMITE_P=.44;
    /** The longest a formation grows: {@code MAX_LEN_BASE + MAX_LEN_SHOW x adornment} blocks at most, never more than the room allows. */
    public static final int MAX_LEN_BASE=3,MAX_LEN_SHOW=9;
    /** A column's own stalactite and stalagmite keep at least this many blocks of free air between their tips unless they join, and a walked floor keeps this much headroom. */
    public static final int CLEARANCE=2;
    /** A floor within this many blocks of the ground's top is a mouth's, not a cave's: nothing stands up out of it. */
    public static final int MOUTH_FLOOR=3;
    /** Columns (a stalactite and a stalagmite that have met): the chance a site grows one at adornment 1 inside a cluster, the tallest gap one is built across, and its radius range (blocks). */
    public static final double COLUMN_SITE_P=.60,COLUMN_R_MIN=.7,COLUMN_R_MAX=2.5;
    public static final int COLUMN_GAP_MAX=24,COLUMN_SITE=9;
    /** Where a stalactite and a stalagmite of one column would nearly meet (the gap left between their tips is at most this) they are joined into a column. */
    public static final int JOIN_GAP=1;
    /** Of the stalactites and stalagmites that would meet, the share that fuse into a column; the rest are left a gap apart (a stalactite over a stalagmite that have not quite met is as common as a column,
     *  and a hall where every pair has fused is a colonnade). */
    public static final double JOIN_SHARE=.6;

    // ------------------------------------------------------------------------------------------------ the families of speleothem (planet/Speleothems.java)
    /** The chance of a formation in a column, as a share of STALACTITE_P and STALAGMITE_P, per mineral: calcite is the common one, an evaporite cave drips less (it is
     *  in dry country), silica is rare and small, an ore body's oxides are patchy. */
    public static final double DENSITY_CALCITE=1.0,DENSITY_GYPSUM=.75,DENSITY_HALITE=.6,DENSITY_OPAL=.45,DENSITY_LIMONITE=.8,DENSITY_MALACHITE=.7;
    /** The longest a formation of each mineral grows, as a share of MAX_LEN_BASE + MAX_LEN_SHOW x adornment. */
    public static final double LENGTH_CALCITE=1.0,LENGTH_GYPSUM=.8,LENGTH_HALITE=.6,LENGTH_OPAL=.35,LENGTH_LIMONITE=.6,LENGTH_MALACHITE=.5;
    /** How much silica the water of a sandstone cave carries compared with the lime of a limestone one (a share of the supply, over the rock that does not dissolve). */
    public static final double SILICA_SUPPLY=.5;
    /** How much of the iron or copper of an ore body the water carries (the drip needs the body to be there; a share of the supply). */
    public static final double ORE_SUPPLY=.9;
    /** A cell is in an ore body if the cell, or one of the three over it, is a part of a copper or iron deposit. */
    public static final int ORE_REACH=3;
    /** How far over a roof (blocks) the pass looks for the soluble bed the drip came through when the roof rock itself dissolves nothing (the same 40 blocks the carbonate field reads). */
    public static final int SOURCE_REACH=40;
    /** A cell of a thick column site is built at least this wide (texels), under that the column stops there and is finished with a point. */
    public static final int COLUMN_MIN_WIDTH=5;

    // ------------------------------------------------------------------------------------------------ surface crusts (existing blocks: travertine and calcite)
    /** The share of a wet limestone wall, a floor and a ceiling a crust covers at drip 1 and carbonate 1; the crust is a noise patch, not a uniform coat. */
    public static final double CRUST_WALL=.32,CRUST_FLOOR=.30,CRUST_CEIL=.30;
    /** Wavelength of the crust patches (blocks), and of the vertical streak of a wall's flowstone drape (across, along the fall). */
    public static final double CRUST_SCALE=6,STREAK_ACROSS=3.5,STREAK_ALONG=13;
    /** The share of the wall in the two blocks over a pool's surface that carries the waterline band (a noise cut, so the band is broken). */
    public static final double WATERLINE=.80;

    // ------------------------------------------------------------------------------------------------ rubble and banks
    /** Rubble heap of a room: the most blocks it is raised at the middle (the headroom above it is kept: {@link #RUBBLE_HEADROOM}), and the share of rooms that have one. */
    public static final int RUBBLE_MAX=7,RUBBLE_HEADROOM=4;
    public static final double RUBBLE_ROOMS=.9;
    /** How tall a heap stands at the middle of a room, as a share of the room's half-height (then capped at {@link #RUBBLE_MAX} and by the headroom). */
    public static final double RUBBLE_SCALE=.95;
    /** Loose boulders: a column's chance of a one or two block stone on a room's floor, and on any other passage floor (a collapse choke far from a room is rare). */
    public static final double BOULDER_ROOM=.025,BOULDER_PASSAGE=.003;
    /** A vadose canyon's floor: the share of the channel that is stream gravel, the tallest the banks along its sides are raised, and the share of the bank that is sand. */
    public static final double CANYON_GRAVEL=.75,CANYON_SAND=.35;
    public static final int BANK_MAX=2;
    /** The floor of an epiphreatic hall holds clay and silt where it is damp: the share of its floor at humidity 1. */
    public static final double SILT_FLOOR=.16;
    /** A pool's bed (the rock under water; a swap of solid for solid, never of the cells round the water into anything that is not solid): the share that is clay, and gravel. */
    public static final double BED_CLAY=.34,BED_GRAVEL=.18;

    // ------------------------------------------------------------------------------------------------ life: moss, grass, roots, lichen (light and humidity, never a sprinkle)
    /** Light at which the floor is grass (a bright mouth), and at which moss begins (twilight). Below the twilight, nothing green grows; glow lichen is the exception, in damp dark. */
    public static final double LIGHT_BRIGHT=.55,LIGHT_TWILIGHT=.12;
    /** Humidity from which moss and lichen are allowed, and the share of the floor moss covers in a damp twilight; the share of that moss that has a carpet over it. */
    public static final double HUMID_MOSS=.45,HUMID_LICHEN=.72;
    public static final double MOSS_FLOOR=.65,MOSS_CARPET=.55,GRASS_SHARE=.7,PLANT_SHARE=.45;
    /** Glow lichen: the share of damp dark wall that carries it (a noise patch), at humidity 1. */
    public static final double LICHEN_SHARE=.035;
    /** Glow lichen needs water to grow near: the drip over the passage at least this much, or a lake in it; a dry-ish passage has none. */
    public static final double LICHEN_DRIP=.30;
    /** Roots hang where the ground over the roof is at most this many blocks thick, with this chance a column (at the strongest), to this many blocks long at the dampest (a mouth where the air is wet: the length is scaled by the humidity), as a hanging root of three states ({@code HangingRootBlock}). */
    public static final int ROOT_DEPTH=14,ROOT_LEN=8;
    /** The exponent a root length is drawn with (higher: more short roots and a few long ones). */
    public static final double ROOT_LEN_POWER=1.6;
    public static final double ROOT_P=.34;
    /** Roots and vines come in patches (a tree over the roof, a damp stretch of wall): the share of the cave a patch covers, as the noise's cut (below it is a patch). */
    public static final double ROOT_PATCH=.42,VINE_PATCH=.42;
    /** A bright and damp wall carries vines with this chance. */
    public static final double VINE_P=.18;

    // ------------------------------------------------------------------------------------------------ cold
    /** Cold (0..1, {@link Icicles#cold}) from which a cave's floor near a mouth takes ice and snow, and from which its formations are icicles (frozen drip). */
    public static final double COLD_FROST=.30,COLD_ICICLES=.55;
    /** Share of a cold floor within the light that is snow, and of a cold wall that is ice. */
    public static final double SNOW_FLOOR=.5,ICE_WALL=.35;
    /** Ice is not lime-bound and not patchy: the least regional richness of a frozen cave's icicles, and how much the daylight at a mouth (where the freeze and the thaw alternate) makes a cluster of them. */
    public static final double ICE_REGION_MIN=.6,ICE_MOUTH=.9;
}
