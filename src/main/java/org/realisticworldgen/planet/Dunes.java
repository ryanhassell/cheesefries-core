package org.realisticworldgen.planet;

/** The dry-country line the wind-worked landforms share: where there is too little water about for anything but the wind
 *  to be the agent shaping the ground.
 *
 *  The dunes themselves are {@link DesertDunes}: a dune field inside the deserts the model already has, laid on the
 *  finished ground as the sampler's last term. The regional noise dunes this class used to draw are gone, and so is the
 *  sand sea that replaced them; what stays is the line itself, which the yardangs, the oases, the hyperarid desert and
 *  the quicksand read.
 *
 *  Gated on CLIMATE rather than on the sediment class, deliberately. The sediment grade is a discrete per-cell value, and
 *  reading one in the sampler steps at every cell boundary. Aridity comes from interpolated moisture and temperature
 *  instead, so it varies continuously. */
public final class Dunes {
    private Dunes() {}
    /** Below this there is too much water about for wind to be the dominant agent.
     *
     *  Set from the planet rather than from an idea of one. Measured over 7,201 land samples on LARGE,
     *  moisture runs p5 0.26, p25 0.40, p50 0.51 and temperature p50 -0.09, p75 0.15 — so the first
     *  attempt, which wanted moisture under 0.30 AND temperature above -0.05, intersected almost nothing:
     *  14 samples in 7,201, two tenths of a percent of the land, against the roughly one seventh of Earth's
     *  land that is hot desert. A gate calibrated against an imagined climate rather than the measured one
     *  produces a feature that technically exists and is never seen. */
    public static final double WET=.42;

    public static double aridity(double moisture,double temperature,double slope) {
        double dry=Noise.clamp((WET-moisture)/(WET*.6),0,1);
        // Warm, but not so strict that only the tropics qualify: cold deserts are deserts, and the model's
        // land sits at a median temperature of -0.09, so a gate opening at -0.05 would have excluded half
        // the planet before aridity was even considered.
        double warm=Noise.clamp((temperature+.20)/.40,0,1);
        // Sand does not hold on a hillside; a dune field is a plain. This also keeps dunes out of mountains,
        // where the arid gate alone would happily put them.
        double gentle=1-Noise.smooth(Noise.clamp((slope-.06)/.10,0,1));
        return dry*warm*gentle;
    }
}
