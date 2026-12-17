package org.realisticworldgen.planet;

/**
 * The river speed law (design 3.1.2, 3.1.3): pure functions and constants, blocks per tick.
 *
 * <p><b>Thread safety:</b> stateless and immutable; every method is safe on any thread, server or client.</p>
 *
 * <p><b>Both-sides contract:</b> the server and the client evaluate these same functions on the same quantized inputs
 * and so agree bit for bit. The hysteresis helper takes the previous class as an argument; the caller (the client keeps
 * one per column) owns that state.</p>
 *
 * <p>The old path ({@link RiverCurrents#MAX_SPEED_BLOCKS_PER_TICK}, {@code speedForIntensity}) is untouched and lives
 * beside this law; {@link #ABS_CAP} is the new quantization ceiling.</p>
 *
 * <p><b>Reach (RAPIDS-SPEED RS-1): runtime only.</b> No generation code reads {@code u_col}: duckweed is placed from the
 * reach's shelter, slack and still ({@code RiverMargins}), and the boulders and rapid beds read the rapid, not the speed.
 * So a change to the constants here changes the speed, push, look and spray live, in old chunks too, and bumps
 * {@link #FLOW_LAW_VERSION} only (it is the flow field identity), never the ALGORITHM_VERSION.</p>
 */
public final class RiverFlowLaw {
    /** Bump when any constant or formula here changes; part of the flow field identity. */
    public static final int FLOW_LAW_VERSION=3;

    /** {@code rapidClass} value for "no rapid class"; otherwise {@code RiverNetwork.RapidClass.ordinal()}. */
    public static final int RAPID_NONE=-1;
    public static final int RAPID_RIFFLE=0,RAPID_RAPID=1,RAPID_CATARACT=2;

    /** Cap of the fastest column in plain river water (2 m/s). */
    public static final double RUN_CAP=0.10;
    /**
     * Cap of a riffle: at most {@code 0.13 x (1 - 0.12)} = 0.1144 (the RAPID class edge less the renderer's 12 % dither
     * band), so a riffle never draws RAPID, dither included.
     */
    public static final double RIFFLE_CAP=0.114;
    private static final double[] CLASS_CAP={RIFFLE_CAP,0.22,0.28};
    /**
     * Chute scale (RS-1, set by the one rapids-only probe): the rapid speed is
     * {@code K_CHUTE x min(d^(2/3) x S^(1/2) / n, FR_MAX x sqrt(g d))} metres per second, then 0.05 blocks per tick per m/s.
     */
    public static final double K_CHUTE=1.0;
    /** Largest Froude number of a chute (a steep chute may go supercritical). */
    public static final double FR_MAX=1.6;
    /** Water depth clamp of the chute law, blocks (= metres). */
    public static final double CHUTE_DEPTH_MIN=0.5,CHUTE_DEPTH_MAX=3.0;

    public static final double K_PLAIN=0.18;
    /** Roughness floor of the plain law: Manning n of an alluvial channel; the Jarrett steep-stream n takes over above it. */
    public static final double N_PLAIN=0.035;
    /**
     * Share of Jarrett's steep-stream roughness the plain law uses (the chute uses all of it). The alluvial n holds below a
     * slope of about 0.005 (0.006 at 3 m deep, 0.004 at 1.2 m); above it the steep roughness slows the rise of speed with
     * slope from S^0.5 to S^0.12, so a steep reach runs RUN and only the steepest and deepest reach FAST (set by the census).
     */
    public static final double JARRETT_SHARE=0.55;
    /** Blocks per tick per metre per second (20 ticks a second, 1 block a metre). */
    private static final double TICKS_PER_SECOND_INV=0.05;
    /** Quantization ceiling, a flood-cataract 6 m/s. */
    public static final double ABS_CAP=0.30;
    /** At-a-station exponent of the scale response (Leopold and Maddock). */
    public static final double M=0.4;
    /** Largest scale gain, room for floods. */
    public static final double G_MAX=1.6;
    /** Depth profile exponent and clamp (Manning at one slope). */
    public static final double PROFILE_EXPONENT=2.0/3.0;
    public static final double PROFILE_MIN=0.45,PROFILE_MAX=1.30;
    /** A column changes speed class only after passing a boundary by this fraction. */
    public static final double HYSTERESIS=0.06;

    /** Speed classes with their lower-inclusive boundaries and sprite shift (design 3.1.3). */
    public enum SpeedClass {
        STILL(0.0,0.008,"",0.0,0.0),
        SLACK(0.008,0.03,"river_flow_slack",0.25,0.016),
        SLOW(0.03,0.055,"river_flow_slow",0.5,0.031),
        RUN(0.055,0.085,"river_flow_run",1.0,0.0625),
        FAST(0.085,0.13,"river_flow_fast",1.5,0.094),
        RAPID(0.13,0.19,"river_flow_rapid",2.5,0.156),
        TORRENT(0.19,Double.POSITIVE_INFINITY,"river_flow_torrent",3.5,0.219);

        /** Inclusive lower and exclusive upper speed bound in blocks per tick. */
        public final double min,max;
        /** Sprite name under {@code realistic_worldgen:block/} ("" for STILL, which uses vanilla water_still). */
        public final String sprite;
        /** Sprite shift per tick in texture pixels, and the resulting visual speed in blocks per tick. */
        public final double shiftPixelsPerTick,visualSpeed;

        SpeedClass(double min,double max,String sprite,double shift,double visual) {
            this.min=min;this.max=max;this.sprite=sprite;this.shiftPixelsPerTick=shift;this.visualSpeed=visual;
        }

        /** Class of a speed with no memory: boundaries are lower-inclusive. NaN and negatives are STILL. */
        public static SpeedClass of(double speed) {
            if(!(speed>=0))return STILL;
            SpeedClass[] all=values();
            for(int i=all.length-1;i>0;i--)if(speed>=all[i].min)return all[i];
            return STILL;
        }

        /**
         * Class of a speed given the column's previous class: it moves up only when the speed reaches the next
         * boundary x (1+{@link #HYSTERESIS}), and down only when it falls below the current class's lower boundary
         * x (1-{@link #HYSTERESIS}). A null previous class means a fresh column and uses {@link #of(double)}. May cross
         * several classes.
         */
        public static SpeedClass of(double speed,SpeedClass previous) {
            if(previous==null)return of(speed);
            if(!(speed>=0))speed=0;
            SpeedClass[] all=values();
            int i=previous.ordinal();
            while(i+1<all.length&&speed>=all[i+1].min*(1+HYSTERESIS))i++;
            while(i>0&&speed<all[i].min*(1-HYSTERESIS))i--;
            return all[i];
        }
    }

    private RiverFlowLaw() {}

    /** Class cap of a rapid class (RIFFLE, RAPID, CATARACT ordinal); RUN_CAP for any other value. */
    public static double classCap(int rapidClass) {return validClass(rapidClass)?CLASS_CAP[rapidClass]:RUN_CAP;}

    /**
     * cap(ramp,K) = RUN_CAP + ramp x (CLASS_CAP[K] - RUN_CAP); with no rapid class (or ramp = 0) it is RUN_CAP. The ramp is
     * the rapid window's own 0..1 entry and exit ramp, so a rapid's core reaches its kind cap whatever its intensity.
     */
    public static double cap(double rapid,int rapidClass) {
        if(!validClass(rapidClass))return RUN_CAP;
        return RUN_CAP+clamp01(rapid)*(CLASS_CAP[rapidClass]-RUN_CAP);
    }

    /**
     * The chute speed of a rapid column (design RS-1) at the final {@link #K_CHUTE}: blocks per tick from the rapid's mean
     * water slope {@code S} and the water depth {@code d} above the bed in this column.
     */
    public static double chute(double slope,double depth) {return chute(slope,depth,K_CHUTE);}

    /**
     * {@code chute = 0.05 x k x min(d^(2/3) x S^(1/2) / n, FR_MAX x sqrt(9.81 d))} with the steep-stream roughness
     * {@code n = 0.32 x S^0.38 x d^-0.16} (Jarrett, the surf field's own coefficient) and the depth clamped to
     * [{@link #CHUTE_DEPTH_MIN}, {@link #CHUTE_DEPTH_MAX}]. A non-positive or NaN slope gives 0; an unreadable depth counts
     * as the minimum. Monotone in depth and in slope.
     */
    public static double chute(double slope,double depth,double k) {
        if(!(slope>0)||Double.isInfinite(slope)||!(k>0))return 0;
        double d=(depth>0&&depth<Double.POSITIVE_INFINITY)?Math.max(CHUTE_DEPTH_MIN,Math.min(CHUTE_DEPTH_MAX,depth)):CHUTE_DEPTH_MIN;
        double n=0.32*Math.pow(slope,0.38)*Math.pow(d,-0.16);
        double manning=Math.pow(d,2.0/3.0)*Math.sqrt(slope)/n;
        double v=Math.min(manning,FR_MAX*Math.sqrt(9.81*d));
        return TICKS_PER_SECOND_INV*k*v;
    }

    /** The plain-river speed (outside a rapid) at the final {@link #K_PLAIN}; see {@link #plain(double,double,double)}. */
    public static double plain(double slope,double depth) {return plain(slope,depth,K_PLAIN);}

    /**
     * {@code plain = 0.05 x min(k x d^(2/3) x S^(1/2) / n, FR_MAX x sqrt(9.81 d))} with {@code n = max(N_PLAIN,
     * JARRETT_SHARE x 0.32 x S^0.38 x d^-0.16)}: Manning on an alluvial bed for gentle water, Jarrett's steep-stream roughness (the chute's
     * own) once it is rougher, and the depth clamped to [{@link #CHUTE_DEPTH_MIN}, {@link #CHUTE_DEPTH_MAX}]. A slope of 0
     * (held water: a reach backed up by a lake, the sea or a beaver dam) gives 0, as do NaN, negative or infinite slopes;
     * an unreadable depth counts as the minimum. At most {@link #ABS_CAP}. Monotone in depth and in slope (a minimum of
     * increasing terms).
     */
    public static double plain(double slope,double depth,double k) {
        if(!(slope>0)||Double.isInfinite(slope)||!(k>0))return 0;
        double d=(depth>0&&depth<Double.POSITIVE_INFINITY)?Math.max(CHUTE_DEPTH_MIN,Math.min(CHUTE_DEPTH_MAX,depth)):CHUTE_DEPTH_MIN;
        double n=Math.max(N_PLAIN,JARRETT_SHARE*0.32*Math.pow(slope,0.38)*Math.pow(d,-0.16));
        double manning=Math.pow(d,2.0/3.0)*Math.sqrt(slope)/n;
        // the scale sits on the friction term only: the Froude ceiling is a real speed, not scaled
        return Math.min(ABS_CAP,TICKS_PER_SECOND_INV*Math.min(k*manning,FR_MAX*Math.sqrt(9.81*d)));
    }

    /**
     * The continuity speed {@code u0 = DISCHARGE_UNIT x A / (2 w d_r)} of the old law (RiverCurrents.java), without
     * its movement ceiling. On a side thread the caller passes the entry's OWN discharge, width and depth (3.1.2).
     * Non-positive or NaN discharge gives 0; an infinite discharge gives +infinity.
     */
    public static double continuitySpeed(double discharge,double width,double depth) {
        if(Double.isNaN(discharge)||discharge<=0)return 0;
        double area=Math.max(1e-6,2*width*depth);
        if(Double.isNaN(area))return 0;
        return RiverCurrents.DISCHARGE_UNIT*(discharge/area);
    }

    /**
     * Depth profile p = clamp((d_col/d_r)^(2/3), 0.45, 1.30). If the column's bed cannot be read (non-finite or
     * non-positive depth) p = 1.
     */
    public static double profile(double columnDepth,double reachDepth) {
        if(!(columnDepth>0)||!(reachDepth>0)||Double.isInfinite(columnDepth)||Double.isInfinite(reachDepth))return 1;
        return Math.max(PROFILE_MIN,Math.min(PROFILE_MAX,Math.pow(columnDepth/reachDepth,PROFILE_EXPONENT)));
    }

    /**
     * The stored base speed {@code u_col = min(ABS_CAP, cap(ramp,K), max(ramp x chute(S,d), u0 x p))}. With no rapid class
     * the rapid term is absent and this is the plain river law {@code min(ABS_CAP, RUN_CAP, u0 x p)}.
     *
     * @param u0          continuity speed {@code DISCHARGE_UNIT x A / (2 w d_r)}; NaN and negatives count as 0, +infinity as ABS_CAP
     * @param ramp        the rapid window's own 0..1 entry and exit ramp (1 in the core, 0 outside the window)
     * @param rapidClass  {@link #RAPID_NONE} or the {@code RiverNetwork.RapidClass} ordinal
     * @param slope       the rapid's mean water slope (drop over length, dimensionless)
     * @param columnDepth water above the bed in this column, blocks
     */
    public static double baseSpeed(double u0,double ramp,int rapidClass,double profile,double slope,double columnDepth) {
        return baseSpeed(u0,0,0,ramp,rapidClass,profile,slope,columnDepth);
    }

    /**
     * The stored base speed with the plain law: {@code u_col = min(ABS_CAP, cap(ramp,K), max(ramp x chute(S_rapid,d_col),
     * max(u0, plain(S_plain,d_r)) x p))}. Outside a rapid (ramp 0) it is {@code min(RUN_CAP, max(u0, plain) x p)}; at a
     * rapid's edge the chute term fades with the ramp onto the same plain speed, so the two laws join without a step.
     * Held water (plain slope 0) keeps only the tiny continuity speed, so it stays STILL as before.
     *
     * @param plainSlope the reach's plain water slope (drop over traced length, rapids and falls taken out)
     * @param reachDepth the reach's modelled channel depth, blocks
     */
    public static double baseSpeed(double u0,double plainSlope,double reachDepth,double ramp,int rapidClass,double profile,
                                   double slope,double columnDepth) {
        if(Double.isNaN(u0)||u0<0)u0=0;
        else if(u0==Double.POSITIVE_INFINITY)u0=ABS_CAP;
        double p=profile>0?profile:1;
        double rapidTerm=validClass(rapidClass)?clamp01(ramp)*chute(slope,columnDepth):0;
        double river=Math.max(u0,plain(plainSlope,reachDepth));
        return Math.min(ABS_CAP,Math.min(cap(ramp,rapidClass),Math.max(rapidTerm,river*p)));
    }

    /** g(s) = s <= 0 ? 0 : min(G_MAX, s^M); NaN is 0. */
    public static double gain(double scale) {
        if(!(scale>0))return 0;
        return Math.min(G_MAX,Math.pow(scale,M));
    }

    /** u_live = min(ABS_CAP, base x g(s)): the speed every consumer uses. */
    public static double liveSpeed(double base,double scale) {
        if(!(base>0))return 0;
        return Math.min(ABS_CAP,base*gain(scale));
    }

    /**
     * The slowest a river column ever runs, blocks per tick: the lower bound of the SLACK class (the slowest sprite we made).
     * Rivers always flow somewhere, so a river column never reads STILL (user, 2026-10-20: "the stillest a water can be is the
     * slower texture we made"). Lakes, ponds, beaver ponds and the sea are not river columns and never see it.
     */
    public static final double RIVER_FLOOR=0.008;

    /**
     * The speed a river COLUMN runs at: {@link #liveSpeed} but never below {@link #RIVER_FLOOR}, so a dry scale or a flat reach
     * still pushes at the SLACK floor and draws the SLACK sprite. Used by the column samples (server) and the packet (client).
     */
    public static double riverSpeed(double base,double scale) {return Math.max(RIVER_FLOOR,liveSpeed(base,scale));}

    private static boolean validClass(int rapidClass) {return rapidClass>=0&&rapidClass<CLASS_CAP.length;}
    private static double clamp01(double v) {return v>0?Math.min(1,v):0;}
}
