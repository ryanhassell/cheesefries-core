package org.realisticworldgen.planet;

/** A small, local model for radiation mist lying on damp ground.
 *
 * <p>{@code wetness} is deliberately precipitation memory, not measured humidity. The client can observe the
 * authoritative local rain and snow sample, so it remembers that water for a few minutes and asks whether the air is
 * cool, calm and close enough to the terrain for it to condense. Annual worldgen moisture is never used as live
 * humidity.</p> */
public final class GroundMist {
    private GroundMist() {}
    /** About five minutes from saturated to dry at twenty ticks per second. */
    static final double DRY_PER_TICK=1.0/(20*60*5);

    /** Advance the recent-precipitation reservoir by one client tick, from 0 (dry) to 1 (recently saturated). */
    public static double wetness(double previous,double rain,double snow) {
        double supply=Math.clamp(rain+snow*.55,0,1);
        if(supply>0) return Math.clamp(previous+supply*.0025,0,1);
        return Math.max(0,previous-DRY_PER_TICK);
    }
    /** Applies modeled tile saturation as a bounded fog gate; null/unavailable callers retain deterministic fallback. */
    public static double atmosphereWetness(double wetness,double relativeSaturation) {
        if(!Double.isFinite(wetness)||!Double.isFinite(relativeSaturation)||wetness<0||wetness>1||relativeSaturation<0||relativeSaturation>1)
            throw new IllegalArgumentException("mist moisture inputs must be in 0..1");
        return wetness*(.35+.65*relativeSaturation);
    }

    /** Whether a bounded terrain survey is due, including first use and a world clock moving backwards. */
    public static boolean surveyDue(long sampledAt,long now,long interval) {
        return sampledAt==Long.MIN_VALUE||now<sampledAt||now-sampledAt>=interval;
    }

    /** Fog optical strength, 0 to 1.
     *
     * @param wetness recent local precipitation memory
     * @param temperature biome temperature at the observer (a local thermal proxy, not air-station data)
     * @param cooling darkness/cooling of the current day, 0 by day and 1 at full night
     * @param wind blocks per tick of the authoritative local wind when available
     * @param hollow surrounding-ground mean minus local ground, in blocks
     * @param aboveGround observer eyes above the motion-blocking ground, in blocks
     */
    public static double strength(double wetness,double temperature,double cooling,double wind,
                                  double hollow,double aboveGround) {
        double damp=ramp(wetness,.10,.72);
        double cool=ramp(.92-temperature,0,.62);
        double night=ramp(cooling,.30,.90);
        double calm=1-ramp(wind,.010,.060);
        double pool=.55+.45*ramp(hollow,0,7);
        double low=1-ramp(aboveGround,2.5,9.5);
        return Math.clamp(damp*cool*night*calm*pool*low,0,1);
    }

    /** Camera sample of a layered fog field. This is not a raymarch: it drives the game's existing bounded fog pass. */
    public record Field(double density,double groundLayer,double upperLayer,double start,double end) {}

    /** Integrate one wind component without multiplying a new sample by the world's entire age. */
    public static double advect(double displacement,double wind,long previousTick,long now) {
        if(previousTick==Long.MIN_VALUE||now<=previousTick) return displacement;
        return displacement+wind*(now-previousTick);
    }

    /** Dense air against the ground plus broken, wind-advected wisps above it. */
    public static Field field(double wetness,double temperature,double cooling,double wind,
                              double displacementX,double displacementZ,double hollow,double aboveGround,
                              double x,double z) {
        // Ask the established thermodynamic gates at eye-height, then give the accepted potential a vertical shape.
        double potential=strength(wetness,temperature,cooling,wind,hollow,2);
        double ground=potential*(1-ramp(aboveGround,2.4,5.8));
        double envelope=ramp(aboveGround,2.0,3.8)*(1-ramp(aboveGround,6.2,9.8));
        // Material coordinates: a parcel travelling with the sampled wind keeps the same phase.
        double phase=(x-displacementX)*.055+(z-displacementZ)*.041;
        double bands=ramp(.5+.5*Math.sin(phase),.32,.78);
        double upper=potential*envelope*bands*.72;
        double density=Math.clamp(ground+upper,0,1);
        double end=72-50*density-8*ground;
        double start=2.2+8.8*(1-density);
        return new Field(density,ground,upper,start,Math.max(start+8,end));
    }

    static double ramp(double value,double from,double to) {
        if(to<=from) return value>=to?1:0;
        double t=Math.clamp((value-from)/(to-from),0,1);
        return t*t*(3-2*t);
    }
}
