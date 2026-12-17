package org.realisticworldgen.planet;

/**
 * One live discharge-scale ramp of a scale key (design 3.2.3): {@code value(t) = from + (to - from) x
 * clamp((t - rampStart) / 200, 0, 1)}, in quantized units of 1/16384 (scale 0 to 3.99994).
 *
 * <p><b>Thread safety:</b> immutable record of pure arithmetic; any thread, server or client.</p>
 *
 * <p><b>Both-sides contract:</b> the server sends {@code (fromQ, toQ, rampStart)} and each side evaluates {@link #value}
 * at its own game time, so server and client see the same scale within the time-packet skew. The evaluation uses only
 * the quantized integers and one division, so two sides given the same track and the same tick agree bit for bit.</p>
 */
public record RiverScaleTrack(int fromQ,int toQ,long rampStart) {
    /** Length of a ramp in game ticks (10 s). */
    public static final int RAMP_TICKS=200;
    /** Quantization: scale x 16384 in a u16. */
    public static final int ONE_Q=16384,MAX_Q=65535;
    /** A quantized change under 1/512 (32 units) is not worth a delta on the wire. */
    public static final int MIN_SEND_DELTA_Q=ONE_Q/512;
    /** A key the server never published: scale 1.0 ("as generated"), never 0. */
    public static final RiverScaleTrack ONE=new RiverScaleTrack(ONE_Q,ONE_Q,0);

    public RiverScaleTrack {
        if(fromQ<0||fromQ>MAX_Q||toQ<0||toQ>MAX_Q)throw new IllegalArgumentException("scale outside u16: "+fromQ+","+toQ);
    }

    /** scale to u16; NaN reads as 1.0, negatives as 0, anything above the u16 ceiling as the ceiling. */
    public static int quantize(double scale) {
        if(Double.isNaN(scale))return ONE_Q;
        double q=Math.rint(scale*ONE_Q);
        return q<=0?0:q>=MAX_Q?MAX_Q:(int)q;
    }

    public static double dequantize(int q) {return (double)q/ONE_Q;}

    /** The scale at game time {@code now}; a time before the ramp started reads the start value. */
    public double value(long now) {
        double f=Math.max(0,Math.min(1,(double)(now-rampStart)/RAMP_TICKS));
        return (fromQ+(toQ-fromQ)*f)/ONE_Q;
    }

    /** The target of this track as a scale. */
    public double target() {return dequantize(toQ);}

    /** The track a new target begins at {@code now}: it starts from the value this track has at that moment. */
    public RiverScaleTrack retarget(long now,double newScale) {
        int from=quantize(value(now));
        return new RiverScaleTrack(from,quantize(newScale),now);
    }

    /** True when a change of the target from {@code oldToQ} to {@code newToQ} is large enough to send. */
    public static boolean worthSending(int oldToQ,int newToQ) {return Math.abs(newToQ-oldToQ)>=MIN_SEND_DELTA_Q;}
}
