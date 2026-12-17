package org.realisticworldgen.planet;

/**
 * The one rule that puts the live atmosphere's cold snaps and warm spells on the climate temperature of a site (LW-31 and
 * SEASONS 4.3): {@code temperature = microclimate + (atmosphere surface - atmosphere climatology)}.
 *
 * <p>The raw atmosphere surface temperature is never used on its own, because it would lose the microclimate's elevation
 * lapse and its site terms; only the departure of the live surface from the atmosphere's own climatology is added. Both
 * atmosphere numbers must be taken at the same place and time on the same footing, so the departure is a weather anomaly
 * and not a height or a time-of-day difference. With no frame, a level the atmosphere does not serve or a cube level the
 * caller passes equal numbers (or {@link #NONE}), the anomaly is exactly 0 and the result is the climate temperature bit
 * for bit.
 *
 * <p>Pure: imports nothing from Minecraft.
 */
public final class SurfaceTemperatureAnomaly {
    /** No anomaly: the answer without a frame. */
    public static final double NONE = 0.0;
    /** Largest anomaly the rule will add either way, degrees C (a wild frame value cannot make a hot or frozen site). */
    public static final double MAX_ABS_C = 60.0;

    private SurfaceTemperatureAnomaly() {}

    /** The anomaly: the live surface temperature minus its climatology, clamped; 0 when either is not finite. */
    public static double anomaly(double atmosSurfaceC, double atmosClimC) {
        if (!Double.isFinite(atmosSurfaceC) || !Double.isFinite(atmosClimC)) return NONE;
        double a = atmosSurfaceC - atmosClimC;
        return a == 0 ? NONE : Math.clamp(a, -MAX_ABS_C, MAX_ABS_C);
    }

    /**
     * The temperature at a site: the microclimate temperature plus the anomaly. A zero anomaly returns {@code microC}
     * itself (bit for bit); a non-finite {@code microC} stays non-finite so the caller's own guard still sees it.
     */
    public static double celsius(double microC, double atmosSurfaceC, double atmosClimC) {
        return withAnomaly(microC, anomaly(atmosSurfaceC, atmosClimC));
    }

    /** {@link #celsius(double, double, double)} for a caller that already holds the anomaly. */
    public static double withAnomaly(double microC, double anomalyC) {
        return anomalyC == 0 || !Double.isFinite(anomalyC) ? microC : microC + anomalyC;
    }
}
