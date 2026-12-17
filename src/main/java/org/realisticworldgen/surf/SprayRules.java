package org.realisticworldgen.surf;

import org.realisticworldgen.planet.RiverNetwork;

/** RL-3. THE RULES OF RAPID SPRAY, as arithmetic and nothing else: no level, no particle, no client class, so the
 *  pictures made by {@code RapidPreviewMain} and the game's {@code RapidSpray} (RL-13) read the same numbers.
 *
 *  Three things live here. {@link #isFoot} is what counts as a WATERFALL's foot, so that {@code WaterfallSpray} throws
 *  for falls only and a one- or two-block step of a rapid is left to the emitters of {@link RapidEmitters}. The live
 *  factors are what the flow field says about the river right now: how much of it is broken at its present size and how
 *  much a reach of its class throws. And {@link #weight} is the share an emitter has in a tick's spray. */
public final class SprayRules {
    private SprayRules() {}

    /** A fall is at least this many blocks high; a step below it is a rapid's, and is not a fall. */
    public static final int MIN_DROP=3;

    /** Whether a column of falling water is the foot of a WATERFALL: {@code drop} blocks from the top of the run to the
     *  pool, {@code falling} of them blocks of falling water. A plunge of one or two blocks is a riser in a rapid; a
     *  column with no falling water at all is not falling. */
    public static boolean isFoot(int drop,int falling) {return falling>0&&drop>=MIN_DROP;}

    /** {@code clamp((v-a)/(b-a), 0, 1)}. */
    public static double ramp(double v,double a,double b) {
        return Math.clamp((v-a)/(b-a),0.0,1.0);
    }

    /** The live scale a river may be read at: a quarter of its authored size to four times it. */
    public static final double SCALE_MIN=.25,SCALE_MAX=4;
    public static double clampScale(double s) {return Math.clamp(s,SCALE_MIN,SCALE_MAX);}

    /** The share of a reach that is broken at live scale {@code s}: {@code 1 - (1 - broken)^(s^.5)}. More water breaks
     *  over the same rock, so a storm-swollen run is whiter and a drought's is not; unchanged at {@code s = 1}. */
    public static double liveBroken(double broken,double s) {
        double b=Math.clamp(broken,0.0,1.0);
        if(s==1) return b;
        return 1-Math.pow(1-b,Math.sqrt(clampScale(s)));
    }

    /** The gain of a reach by its class: none, riffle, rapid, cataract. */
    public static final double GAIN_NONE=.3,GAIN_RIFFLE=.45,GAIN_RAPID=1.0,GAIN_CATARACT=1.7;

    /** The gain of the flow sample's own class of the reach, null for none. */
    public static double gain(RiverNetwork.RapidClass kind) {
        if(kind==null) return GAIN_NONE;
        return switch(kind) {case RIFFLE->GAIN_RIFFLE;case RAPID->GAIN_RAPID;case CATARACT->GAIN_CATARACT;};
    }

    /** The gain read from the bin's {@link RapidVoice} power when the flow field has no class: a riffle below 5, a rapid
     *  below 6.5, a cataract above. A bin with no voice (power under the floor) is {@link #GAIN_NONE}. */
    public static double gainOfPower(double power) {
        if(!(power>RapidVoice.POWER_FLOOR)) return GAIN_NONE;
        return power<RapidVoice.RIFFLE_BELOW?GAIN_RIFFLE:power<RapidVoice.RUN_BELOW?GAIN_RAPID:GAIN_CATARACT;
    }

    /** The base of an emitter at live broken share {@code b}: a rock face and a hole spray what breaks, so their
     *  {@code coef} scales {@code b}; a lip sprays by its Froude number alone (its coef already is the base). */
    public static double base(RapidEmitters.Type type,double coef,double b) {
        return type==RapidEmitters.Type.LIP?coef:coef*b;
    }

    /** What the speed of the water does to an emitter: a rock face needs fast water (a square, so a trickle throws
     *  nothing), a lip a quick run, a hole a faster one. {@code v} in blocks a second. */
    public static double speedFactor(RapidEmitters.Type type,double v) {
        return switch(type) {
            case ROCK->{double r=ramp(v,1.2,4.0);yield r*r;}
            case LIP->ramp(v,1.0,3.5);
            case HOLE->ramp(v,1.5,4.0);
        };
    }

    /** The weight of one emitter in a tick's spray, before distance and sight: {@code base x gain x speedFactor}. */
    public static double weight(RapidEmitters.Type type,double base,double gain,double v) {
        return base*gain*speedFactor(type,v);
    }
}
