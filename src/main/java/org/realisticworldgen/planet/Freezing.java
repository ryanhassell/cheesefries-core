package org.realisticworldgen.planet;

/** The model's one idea of what is cold enough to freeze moving water (R210, R214).
 *
 *  Standing water freezes at any frost; MOVING water does not. A river, a waterfall's spray, a seep running down a cave wall
 *  keep flowing through nights and short cold spells because the flow carries heat and breaks the skin of ice as it forms, and
 *  they only freeze where the cold lasts: a winter long and hard enough that the flow itself turns to ice. This planet has no
 *  seasons, so that winter is a climate: the band of the temperature field the climate table hands its frozen biomes, which is
 *  vanilla's frozen band for biome temperature, where the table already puts frozen rivers.
 *
 *  Every feature that freezes moving water reads it here and nowhere else: the frozen river biome over a carved channel
 *  ({@code PlanetBiomeSource}), the open river a sulfuric bed needs ({@link SubBiomes#sulfurRiver}), a waterfall's rimed spray
 *  ({@link PlanetModel#sprayBand}), the ice caves' cold trap
 *  ({@link IceCaves}), whose seeps freeze only where the winter air sinking into the cave would freeze them, and R214's frozen
 *  waterfalls ({@link FrozenFalls}), which freeze a fall only where every column its water moves through is at or below the line,
 *  and lay each block of ice only in a column that is. A cave does not lower the line: its cold trap only keeps the
 *  winter the surface already has, which is why an ice cave is iced near its entrance and ordinary rock deeper in. */
public final class Freezing {
    private Freezing() {}
    /** The climate temperature at or below which moving water freezes: vanilla's frozen band. */
    public static final double MOVING_WATER=-.45;
    /** How far below the line the cold is at its hardest, for {@link #hardness}: the bottom of the frozen band's usual range. */
    static final double HARD_SPAN=.35;

    /** Whether the climate at this temperature freezes moving water. */
    public static boolean freezesMovingWater(double temperature) {return temperature<=MOVING_WATER;}

    /** RT-8. Whether a RIVER at this temperature freezes: moving water that the climate freezes, except a GEOTHERMAL reach, whose water is
     *  warmed by the ground and stays open in any winter (the Firehole steams at -30 C), the way a fall's open brink does
     *  ({@link FrozenFalls}). The decisions that carry the reach's flag ask this: the aufeis of
     *  {@code RiverDecorPainters.read}. The frozen river biome ({@code PlanetBiomeSource.riverFor}) applies the same rule with the
     *  {@code RiverWaterClasses.Reach} flag (its caller has already turned the temperature into a boolean); the other users of
     *  {@link #freezesMovingWater} (falls, spray, caves) have no river reach to ask. */
    public static boolean freezesRiver(double temperature,boolean geothermal) {return !geothermal&&freezesMovingWater(temperature);}

    /** How hard the freeze is, 0 at the line (and everywhere warmer) to 1 at {@link #HARD_SPAN} below it: how much ice a winter
     *  that freezes moving water lays down, never a reason to lay any where {@link #freezesMovingWater} says no. */
    public static double hardness(double temperature) {
        if(!freezesMovingWater(temperature)) return 0;
        return Noise.clamp((MOVING_WATER-temperature)/HARD_SPAN,0,1);
    }
}
