package org.realisticworldgen.surf;

/** R379. Everything about ONE FRAME that the surf is drawn against: the clock, the eye, the sun and how far out the
 *  waves are drawn.
 *
 *  THE CLOCK is the reason this exists. A wave's phase is its frequency times the time, and the time is a world clock
 *  that runs for months: a float holding it cannot tell one tick from the next after a few hours, and wrapping it (as
 *  the first pass did, every 2^20 ticks) is a cut, because nothing in five incommensurate periods comes back to where
 *  it started at the wrap. So each train's phase is taken modulo a whole turn IN DOUBLE, once a frame, and handed out
 *  as a float that is always small; the whole number of turns is kept beside it, so anything keyed to WHICH crest it
 *  is keeps counting through. Nothing that moves ever snaps back.
 *
 *  THE FLOW is the same care for things that drift rather than oscillate -- foam carried by the wind, by a river, by
 *  the drift along a beach. A pattern that is moved by the clock drifts further away forever, so it is drawn twice,
 *  half a cycle apart, each faded out while it is far from where it started; and each cycle is a NEW pattern, not the
 *  same one again, so nothing a player watches ever visibly comes round. (The first pass used one pattern and reset
 *  it every 1.8 seconds, which is exactly a loop.) */
public final class SurfView {
    /** Seconds of world time, full precision. */
    public double seconds;
    /** Per train: its phase advance modulo a whole turn, and the whole turns. */
    public final float[] clock=new float[SurfField.TRAINS];
    public final long[] turns=new long[SurfField.TRAINS];
    /** The eye, in world coordinates. */
    public double eyeX,eyeY,eyeZ;
    /** The unit vector toward the sun, and how much sun there is: 0 at night or under cloud, 1 at a clear noon. */
    public float sunX,sunY=1,sunZ,sun;
    /** The wave distance: the sheet fades out between these, in blocks from the eye, and is not drawn past the far one.
     *  The fade is long and smooth on purpose, so there is no line on the water where the surf stops. */
    public float fadeFrom=104,fadeTo=128;
    /** Seconds wrapped to an hour, for things that are chaos anyway (spray off a rock, a sheet torn over a boulder):
     *  their pattern changing once an hour is invisible, and they need no more care than that. */
    public float chaos;

    /** How long one cycle of a drifting pattern lasts, in seconds, and the two cycles' state this frame. */
    public static final float FLOW=6F;
    public float flowA,flowB,flowWeightA,flowWeightB;
    public long flowCycleA,flowCycleB;

    /** Sets the clock. */
    public SurfView at(double seconds) {
        this.seconds=seconds;
        for(int t=0;t<SurfField.TRAINS;t++) {
            double turn=SurfField.omega(t)*seconds/(2*Math.PI);
            long whole=(long)Math.floor(turn);
            turns[t]=whole;
            clock[t]=(float)((turn-whole)*2*Math.PI);
        }
        chaos=(float)(seconds-Math.floor(seconds/3600)*3600);
        double u=seconds/FLOW,ub=u+.5;
        flowCycleA=(long)Math.floor(u);flowCycleB=(long)Math.floor(ub);
        flowA=(float)(u-flowCycleA);flowB=(float)(ub-flowCycleB);
        // Two triangle waves half a cycle apart: each is zero at its own reset, and they always sum to one.
        flowWeightA=1-Math.abs(2*flowA-1);flowWeightB=1-flowWeightA;
        return this;
    }
    public SurfView eye(double x,double y,double z) {eyeX=x;eyeY=y;eyeZ=z;return this;}
    public SurfView sun(float x,float y,float z,float amount) {
        float l=(float)Math.sqrt(x*x+y*y+z*z);
        if(l<1e-5F) {sunX=0;sunY=1;sunZ=0;} else {sunX=x/l;sunY=y/l;sunZ=z/l;}
        sun=Math.max(0,Math.min(1,amount));
        return this;
    }
    public SurfView distance(float to) {fadeTo=Math.max(16,to);fadeFrom=fadeTo*.72F;return this;}

    /** How much of the sheet is left at this distance from the eye: one inside the wave distance, zero past it, and a
     *  long smooth fall between. */
    public float fade(float distance) {return 1-SurfWaves.step(fadeFrom,fadeTo,distance);}

    public float flow(long seed,float x,float z,float driftX,float driftZ,float scaleX,float scaleZ,
                      float alongX,float alongZ) {
        float a=draw(seed+flowCycleA*0x632BE59BD9B4E019L,x-driftX*flowA,z-driftZ*flowA,scaleX,scaleZ,alongX,alongZ);
        float b=draw(seed+flowCycleB*0x632BE59BD9B4E019L+0x51ED27L,x-driftX*flowB,z-driftZ*flowB,scaleX,scaleZ,alongX,alongZ);
        float wa=flowWeightA,wb=flowWeightB;
        return (a*wa+b*wb)/(float)Math.sqrt(wa*wa+wb*wb);
    }
    private static float draw(long seed,float x,float z,float scaleX,float scaleZ,float alongX,float alongZ) {
        float u=x*alongX+z*alongZ,v=-x*alongZ+z*alongX;
        return SurfNoise.value(seed,u/scaleX,v/scaleZ);
    }
}
