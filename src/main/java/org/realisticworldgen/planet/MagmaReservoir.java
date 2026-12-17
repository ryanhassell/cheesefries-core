package org.realisticworldgen.planet;

/** VOLCANO ARCS AND MAGMA CHAMBERS (design VC.3.1, card VC-2): the magma reservoir under one edifice, PURE and a function of
 *  the {@link Volcanoes.Edifice} alone (kind, size class from its seed, silica, youth), so the eruption clock built on it stays
 *  a function of seed, edifice and tick. It holds the STATIC numbers of the chamber (its relative volume, how fast the feeder
 *  refills it, how much of it is a lava pool at generation); the changing {@code fill} of the chamber is the clock's
 *  ({@link VolcanoClock#fill}).
 *
 *  <p>A reservoir exists for every ACTIVE or DORMANT edifice that runs or could run a clock: a stratovolcano, a caldera, a
 *  shield or a rift field. A flank cone, a lava dome and a maar have none (they erupt with their parent or were one
 *  explosion), and an EXTINCT edifice has none (the chamber froze long ago).
 *
 *  <p>Fill is a fraction of the chamber's eruptible volume: unrest starts at {@link #F_R}, an eruption is possible at 1.0, and
 *  an eruption drains a share of it that is hashed from the SAME uniform that sets the eruption's length, so a longer
 *  eruption is a bigger drain and a bigger drain is a longer rest (the next sleep is what it takes to refill).
 *
 *  <p>CALIBRATION (the card's numbers, retuned against the card's own tests; the card says so in its report): the design
 *  gave {@code supply = .018*(...)} per game day. With that supply a stratovolcano's refill after an average eruption takes
 *  about 6 game days, under the 8-day floor of the sleep table, so most sleeps would sit on the floor and the existing
 *  sleep, busy-share and fizzle tests of the clock could not hold. The supply constant is {@link #SUPPLY_PER_DAY}, set so
 *  that a medium stratovolcano rests about 17 game days on average and fewer than 15 % of the unclamped sleeps leave 8..30;
 *  and the feeder flux grows with the chamber as {@code volume^}{@link #FLUX_EXPONENT} (a bigger system has a bigger feeder),
 *  so the refill share per day {@code q = supply/volume} still falls as the chamber grows (a big chamber rests longer and
 *  erupts bigger) without a rift field (volume .4) pinned to the 8-day floor or a caldera (2.2) pinned to the 30-day cap. */
public record MagmaReservoir(Volcanoes.Kind kind, VolcanoClock.Activity activity, Volcanoes.SizeClass size, double volume,
                             double supply, double meltShare) {
    /** Fill at which unrest starts: a sleeping chamber refills to here. */
    public static final double F_R = .88;
    /** Fill at which an eruption is possible. */
    public static final double F_ERUPT = 1.0;
    /** Feeder supply per game day of a chamber of volume 1 and youth factor 1, as a share of its volume. */
    public static final double SUPPLY_PER_DAY = .0082;
    /** Supply grows with {@code volume^FLUX_EXPONENT}. */
    public static final double FLUX_EXPONENT = .7;
    /** Relative chamber volume by kind and size class (index {@link Volcanoes.SizeClass#ordinal}). */
    public static final double[] STRATO_VOLUME = {.6, 1.0, 1.5}, SHIELD_VOLUME = {.5, .8, 1.2};
    public static final double CALDERA_VOLUME = 2.2, FIELD_VOLUME = .4;

    /** Whether the edifice has a chamber (a body for the world to build, a fill for the clock to run). */
    public boolean exists() {return volume > 0;}

    /** Whether the chamber holds melt now (an ACTIVE edifice); a DORMANT one is a solidified body. */
    public boolean molten() {return exists() && activity == VolcanoClock.Activity.ACTIVE;}

    /** Refill share per game day: {@code supply / volume}. About .007 to .02. */
    public double recharge() {return volume > 0 ? supply / volume : 0;}

    /** The reservoir of an edifice: from its kind, its size class (a pure function of its seed), its silica and its youth. */
    public static MagmaReservoir of(Volcanoes.Edifice e) {
        return of(e.kind(), Volcanoes.SizeClass.of(e.seed()), e.silica(), e.youth());
    }

    /** The reservoir of a medium-sized edifice of a kind: what the clock assumes when it is built without a reservoir
     *  (the old six-argument constructor, which the clock's earlier tests use). */
    public static MagmaReservoir nominal(Volcanoes.Kind kind, double silica, double youth) {
        return of(kind, Volcanoes.SizeClass.MEDIUM, silica, youth);
    }

    public static MagmaReservoir of(Volcanoes.Kind kind, Volcanoes.SizeClass size, double silica, double youth) {
        var activity = VolcanoClock.activity(kind, youth);
        double volume = switch(kind) {
            case STRATO -> STRATO_VOLUME[size.ordinal()];
            case CALDERA -> CALDERA_VOLUME;
            case SHIELD -> SHIELD_VOLUME[size.ordinal()];
            case FIELD -> FIELD_VOLUME;
            default -> 0; // CINDER, DOME, MAAR: no chamber of their own
        };
        if(activity == VolcanoClock.Activity.EXTINCT) volume = 0;
        double k = (youth - VolcanoClock.ACTIVE_YOUTH) / (1 - VolcanoClock.ACTIVE_YOUTH);
        double supply = activity == VolcanoClock.Activity.ACTIVE && volume > 0
                ? SUPPLY_PER_DAY * (.6 + .8 * Math.min(1, Math.max(0, k))) * Math.pow(volume, FLUX_EXPONENT) : 0;
        double melt = activity == VolcanoClock.Activity.ACTIVE && volume > 0 ? .45 + .45 * Math.min(1, Math.max(0, k)) : 0;
        return new MagmaReservoir(kind, activity, size, volume, supply, melt);
    }

    // ---------------------------------------------------------------- the drain of one eruption

    /** The share of the chamber one eruption drains, from the uniform {@code u} that also sets its length: HAWAIIAN .22 to
     *  .38, STROMBOLIAN .18 to .32 (and .06 more when its cycle has a Vulcanian blast), PLINIAN .65 to .85. */
    public static double drain(VolcanoClock.Style style, double u, boolean vulcanian) {
        return switch(style) {
            case HAWAIIAN -> .22 + .16 * u;
            case STROMBOLIAN -> .18 + .14 * u + (vulcanian ? .06 : 0);
            case PLINIAN -> .65 + .20 * u;
            case NONE -> 0;
        };
    }

    /** The average drain of an eruption (Hawaiian .30, Strombolian with its blast .27, Plinian .75; the mean over the
     *  mix of a world is about .30), for the fill a world starts with. */
    public static final double MEAN_DRAIN = .30;

    /** Overpressure from a fill: 0 up to {@link #F_R}, 1 at a full chamber. */
    public static double overpressure(double fill) {
        if(!(fill > F_R)) return 0;
        return Math.min(1, (fill - F_R) / (1 - F_R));
    }
}
