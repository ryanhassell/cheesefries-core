package org.realisticworldgen.planet;

import java.util.List;

/** VX-3. WHAT A STEAM VENT DOES, in one place: a fumarole's orifice ({@link VolcanicGas.Vent}, the top of its sulfur
 *  chimney) blows a column of hot steam on a clock, and a player standing over it is thrown upward.
 *
 *  The pattern is {@link Geysers}': the cycle is a pure function of the vent's own block position and the world's game
 *  time. Nothing is stored -- no block entity, no saved field, no scheduled tick, no block written -- so the server and
 *  every client agree on when a vent blows because they read the same function, and a vent costs nothing while nobody is
 *  near. The numbers differ: a fumarole is a small hissing chimney, not a geyser, so it breathes every 25 to 75 seconds
 *  and blows for 2.5 to 5.5 seconds, with {@link #WARN} ticks of thin wisps first so a player is never lifted without a
 *  sign.
 *
 *  THE LIFT is an updraft, not a launch pad: inside the column the player's upward speed is pulled toward a target that
 *  is strongest at the orifice and thins to nothing at the column's top (as the square root of the height left) ({@link #height}, 5 to 9 blocks), so the player
 *  rides up, hangs near the top as the steam thins and comes down when the burst ends. {@link #PEAK} is the target at
 *  the orifice at the kick of a burst. Falling from the top would hurt, so a lofted player's fall distance is capped
 *  ({@link #cushion}): the risk of a vent is where the steam sets you down, not the landing. */
public final class SteamVents {
    private SteamVents() {}
    private static final long SALT=0x57EA3F17L;
    /** A vent's wait between bursts and the length of a burst, in ticks; and the warning wisps before one. */
    public static final int PERIOD_MIN=500,PERIOD_MAX=1500,BLOW_MIN=50,BLOW_MAX=110,WARN=30;
    /** The column: its radius in blocks, how far below the orifice a player's feet are still caught, and its height range. */
    public static final double RADIUS=1.3,FEET_BELOW=1.5,HEIGHT_MIN=5,HEIGHT_MAX=9;
    /** The most upward speed the steam asks for, in blocks a tick, and the share of the gap to it closed each tick. */
    public static final double PEAK=.9,GRIP=.6;
    /** A lofted player's fall distance never counts for more than this (vanilla takes damage beyond 3). */
    public static final double SAFE_FALL=2.5;

    private static long clock(int x,int y,int z) {
        return Noise.mix((long)x*0x9E3779B97F4A7C15L^(long)z*0x632BE59BD9B4E019L^(long)y*0x2545F4914F6CDD1DL^SALT);
    }
    public static int period(int x,int y,int z) {
        return PERIOD_MIN+(int)(Noise.unit(clock(x,y,z)^1)*(PERIOD_MAX-PERIOD_MIN));
    }
    public static int duration(int x,int y,int z) {
        return BLOW_MIN+(int)(Noise.unit(clock(x,y,z)^2)*(BLOW_MAX-BLOW_MIN));
    }
    /** How tall the steam stands over this orifice, in blocks. */
    public static double height(int x,int y,int z) {
        return HEIGHT_MIN+(HEIGHT_MAX-HEIGHT_MIN)*Noise.unit(clock(x,y,z)^4);
    }
    /** Ticks since this vent's cycle began, 0 to its period (a burst is the first {@link #duration} of them). */
    public static int into(int x,int y,int z,long time) {
        long h=clock(x,y,z);
        int period=PERIOD_MIN+(int)(Noise.unit(h^1)*(PERIOD_MAX-PERIOD_MIN));
        return (int)Math.floorMod(time-(long)(Noise.unit(h^3)*period),period);
    }
    /** How far through its burst a vent is at a time, 0 to 1, or -1 while it is quiet. */
    public static double blowing(int x,int y,int z,long time) {
        int into=into(x,y,z,time),duration=duration(x,y,z);
        return into<duration?(double)into/duration:-1;
    }
    /** Ticks until the next burst when it is within {@link #WARN} ticks (the wisps), else -1; -1 while blowing too. */
    public static int warning(int x,int y,int z,long time) {
        int into=into(x,y,z,time),duration=duration(x,y,z);
        if(into<duration) return -1;
        int left=period(x,y,z)-into;
        return left<=WARN?left:-1;
    }
    /** The share of {@link #PEAK} the steam asks for at a point of a burst: a kick up front, then a held lower push, then
     *  a fade, so it reads as a vent that bursts and thins rather than a lamp switched on. */
    public static double strength(double through) {
        if(through<0||through>=1) return 0;
        if(through<.1) return Noise.smooth(through/.1);
        if(through<.4) return 1-.4*Noise.smooth((through-.1)/.3);
        if(through<.75) return .6;
        return .6*(1-Noise.smooth((through-.75)/.25));
    }

    /** The upward speed one vent asks of a body at a point (feet), in blocks a tick, or 0: quiet, outside the column
     *  sideways, below its reach, or above its top. */
    public static double lift(VolcanicGas.Vent v,double px,double py,double pz,long time) {
        int bx=(int)Math.floor(v.x()),by=(int)Math.floor(v.y()),bz=(int)Math.floor(v.z());
        double through=blowing(bx,by,bz,time);
        if(through<0) return 0;
        double dx=px-v.x(),dz=pz-v.z();
        if(dx*dx+dz*dz>RADIUS*RADIUS) return 0;
        double h=py-v.y(),tall=height(bx,by,bz);
        if(h<-FEET_BELOW||h>=tall) return 0;
        return PEAK*strength(through)*Math.sqrt(1-Math.max(h,0)/tall);
    }
    /** The most any of these vents asks of a body at a point, or 0. */
    public static double lift(List<VolcanicGas.Vent> vents,double px,double py,double pz,long time) {
        double best=0;
        for(var v:vents) best=Math.max(best,lift(v,px,py,pz,time));
        return best;
    }
    /** The upward speed after the steam has pulled on a body moving at vy: never slower than vy. */
    public static double assist(double vy,double target) {
        return target>0&&target>vy?vy+(target-vy)*GRIP:vy;
    }
    /** A lofted player's fall distance after the steam's cushion. */
    public static double cushion(double fall) {return Math.min(fall,SAFE_FALL);}
}
