package org.realisticworldgen.planet;

/** Pure arithmetic shared by the runtime wind cue, its tests and its source-model preview. */
public final class WindCues {
    private WindCues() {}
    public static final double START=.012,FULL=.060;

    /** Visible/audible breeze strength. Heavy rain owns the air and smoothly masks this smaller cue. */
    public static double strength(double wind,double rain) {
        double breeze=smooth((wind-START)/(FULL-START));
        return Math.clamp(breeze*(1-smooth((rain-.05)/.35)),0,1);
    }

    /** Unit direction. Calm has no invented direction. */
    public static double[] direction(double windX,double windZ) {
        double length=Math.hypot(windX,windZ);
        return length<1e-9?new double[]{0,0}:new double[]{windX/length,windZ/length};
    }

    /** Seconds between canopy voices before the shared global atmosphere gate is considered. */
    public static int voiceGap(double strength) {
        return (int)Math.round(28-16*Math.clamp(strength,0,1));
    }

    private static double smooth(double value) {
        double t=Math.clamp(value,0,1);return t*t*(3-2*t);
    }
}
