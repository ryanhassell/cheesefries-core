package org.realisticworldgen.planet;

/** R222, R231. WHAT A GEYSER IS, in one place, because there are two places that have one: the fields of them on a
 *  basin's sinter ({@link GeyserBasins}) and the single spouter that stands among the quiet pools of the rare hot spring
 *  cluster that holds one ({@link HotSprings#spout}). Both lay the same block, and the block reads this.
 *
 *  A GEYSER'S CYCLE IS A CLOCK, NOT A TICK. Everything about an eruption — when it starts, how long it lasts, how far
 *  through it is now and how tall its column stands — is a pure function of the vent's own block position and the
 *  world's time. Nothing is stored: no block entity, no saved field, no synchronised block state, no scheduled tick and
 *  no scan of anything. A server spends NOTHING on a geyser, quiet or erupting, however many there are; a client works
 *  out what a vent is doing the moment it looks at one; and every client agrees with every other and with the server
 *  because they are all reading the same function.
 *
 *  Old Faithful's own interval is about ninety minutes, which is a long time to stand and wait in a game. These are
 *  Norris's smaller, busier springs: three quarters of a minute to three minutes between eruptions, each two and a half
 *  to seven and a half seconds long, so a player who walks into a basin sees one go off while they are still crossing
 *  it, and a cone he stops at is worth stopping at. */
public final class Geysers {
    private Geysers() {}
    private static final long SALT=0x6E7A5E11L;
    /** The bounds of a vent's cycle in ticks: the wait between eruptions, and how long one lasts. */
    public static final int PERIOD_MIN=900,PERIOD_MAX=3600,ERUPT_MIN=50,ERUPT_MAX=150;
    /** How tall a jet may stand, in blocks, at its shortest and its tallest. */
    public static final double PLUME_MIN=5,PLUME_MAX=12;
    /** The downward acceleration a thrown drop really gets, in blocks a tick squared: what the client applies to a
     *  gravity-1 particle. The throat throws a drop at sqrt(2gh) to stand a plume h tall, so the column's height is
     *  never drawn anywhere -- it is the ballistics of the drops, and the collapse at the end is free. */
    public static final double DROP_GRAVITY=.04;

    /** A vent's own number, from its block position alone. */
    private static long clock(int x,int y,int z) {
        return Noise.mix((long)x*0x9E3779B97F4A7C15L^(long)z*0x632BE59BD9B4E019L^(long)y*0x2545F4914F6CDD1DL^SALT);
    }
    public static int period(int x,int y,int z) {
        return PERIOD_MIN+(int)(Noise.unit(clock(x,y,z)^1)*(PERIOD_MAX-PERIOD_MIN));
    }
    public static int duration(int x,int y,int z) {
        return ERUPT_MIN+(int)(Noise.unit(clock(x,y,z)^2)*(ERUPT_MAX-ERUPT_MIN));
    }
    /** How far through its eruption a vent is at a time, 0 to 1, or -1 while it is quiet. */
    public static double erupting(int x,int y,int z,long time) {
        long h=clock(x,y,z);
        int period=PERIOD_MIN+(int)(Noise.unit(h^1)*(PERIOD_MAX-PERIOD_MIN)),duration=ERUPT_MIN+(int)(Noise.unit(h^2)*(ERUPT_MAX-ERUPT_MIN));
        long into=Math.floorMod(time-(long)(Noise.unit(h^3)*period),period);
        return into<duration?(double)into/duration:-1;
    }
    /** Ticks from a time until the vent next changes state: the rest of this eruption, or the wait until the next one. */
    public static int until(int x,int y,int z,long time) {
        long h=clock(x,y,z);
        int period=PERIOD_MIN+(int)(Noise.unit(h^1)*(PERIOD_MAX-PERIOD_MIN)),duration=ERUPT_MIN+(int)(Noise.unit(h^2)*(ERUPT_MAX-ERUPT_MIN));
        long into=Math.floorMod(time-(long)(Noise.unit(h^3)*period),period);
        return (int)(into<duration?duration-into:period-into);
    }
    /** How tall the column of water stands at a moment of an eruption, in blocks: up fast, held, and falling away at the
     *  end, so it reads as a jet that starts and stops rather than a lamp switched on. The client turns this into the
     *  speed the drops leave the throat with, and gravity does the rest. */
    public static double plume(int x,int y,int z,double through) {
        if(through<0) return 0;
        double tall=PLUME_MIN+(PLUME_MAX-PLUME_MIN)*Noise.unit(clock(x,y,z)^4);
        double shape=through<.16?Noise.smooth(through/.16):through>.72?1-Noise.smooth((through-.72)/.28):1;
        return tall*shape;
    }
}
