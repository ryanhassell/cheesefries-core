package org.realisticworldgen.planet;

import java.util.Arrays;
import java.util.List;
import java.util.function.DoubleBinaryOperator;

/** The rule of a dry wash's flash flood (PHASE3 P3-10, design 5.3): pure functions, no game object, no clock of their own.
 *
 *  A wash is the shallow floor of a stony desert ({@code StonyDesert.Cover.WASH}) a few blocks across. It has no canyon walls
 *  to stand a flood deep, so the flood here is a sheet of fast water at most a block deep, which is enough to push what
 *  stands in it down the slope and not enough to drown it. The rule has the same timeline as a slot canyon's
 *  ({@link SlotCanyons#flood}) because the water travels the same way: nothing for {@link SlotCanyons#LAG} ticks after the
 *  rain reaches the catchment (21 s), a rise over {@link SlotCanyons#RISE}, a hold while it rains plus
 *  {@link SlotCanyons#HOLD}, a fall over {@link SlotCanyons#FALL}.
 *
 *  <ul>
 *  <li>THE CATCHMENT is the 3 x 3 model cells around the column ({@link #catchment}); on a WRAPPED plane the cells across
 *      the seam are the same cells, so a wash on either side of the seam is fed by the rain on both.</li>
 *  <li>THE DEPTH is {@code min(1, 0.3 + 0.35 * log2(r / r0))} blocks, {@code r} the catchment's peak rate in mm a tick and
 *      {@link #R0} (0.002, the trigger's begin rate) the rate that gives 0.3 (CAL).</li>
 *  <li>THE FLOW runs down the local heightmap gradient over +-{@link #REACH} blocks ({@link #downhill}).</li>
 *  <li>THE PUSH is {@link #PUSH_PER_DEPTH} per block of depth, at most {@link #PUSH_MAX} ({@link #carry}); there is no
 *      drowning, a wash is too shallow for that.</li>
 *  </ul> */
public final class DryWashSurge {
    private DryWashSurge() {}

    /** The catchment rate, mm a tick, at which the depth is {@link #DEPTH_BASE} (CAL). The trigger's begin rate. */
    public static final double R0=FlashFloodTrigger.BEGIN_RATE;
    public static final double DEPTH_BASE=.3,DEPTH_PER_DOUBLING=.35,DEPTH_CAP=1.0;
    /** The timeline: the same ticks as a slot canyon's. */
    public static final int LAG=SlotCanyons.LAG,RISE=SlotCanyons.RISE,HOLD=SlotCanyons.HOLD,FALL=SlotCanyons.FALL;
    /** Blocks either side of a column the heightmap gradient is read over. */
    public static final int REACH=4;
    /** The push, blocks a tick of velocity added a pass, per block of depth and at the most. */
    public static final double PUSH_PER_DEPTH=.15,PUSH_MAX=.25;
    /** The shallowest level that carries anything or shows spray, in blocks. */
    public static final double SHALLOWEST=.1;
    /** The roar: heard this many blocks from the nearest flooding wash column, at this pitch. */
    public static final double HEARD=60,ROAR_PITCH=.5;
    /** The spray is shown on wash columns within this many blocks of a player. */
    public static final double SPLASH_REACH=24;
    /** The legacy catalog's rain intensity (0 to 1) over a wash's catchment above which it floods, and the mm a tick one
     *  unit of that intensity stands for: the trigger's begin rate is about a 0.11 intensity (CAL). */
    public static final double LEGACY_RAIN=.3,LEGACY_MM_PER_INTENSITY=.0182;

    /** The sheet's depth in blocks at the catchment's peak rate {@code rate} (mm a tick); 0 for no rain. */
    public static double depth(double rate) {
        if(Double.isNaN(rate)||rate<=0) return 0;
        if(Double.isInfinite(rate)) return DEPTH_CAP;
        double d=DEPTH_BASE+DEPTH_PER_DOUBLING*(Math.log(rate/R0)/Math.log(2));
        return Math.max(0,Math.min(DEPTH_CAP,d));
    }

    /** The water level over a wash column's floor, in blocks, {@code age} ticks into a storm of peak rate {@code rate}:
     *  zero until {@link #LAG}, rising smoothly over {@link #RISE}, held while it rains and {@link #HOLD} after, falling
     *  away over {@link #FALL}. {@code since} is the ticks since the storm stopped (ignored while raining). */
    public static double level(double rate,int age,boolean raining,int since) {
        double peak=depth(rate);
        if(peak<=0||age<=LAG) return 0;
        double rise=Noise.smooth(Noise.clamp((age-LAG)/(double)RISE,0,1));
        double drain=raining?1:1-Noise.smooth(Noise.clamp((since-(double)HOLD)/FALL,0,1));
        return peak*rise*drain;
    }

    /** The unit vector in X and Z the water runs: downhill over +-{@link #REACH} blocks of {@code height}. A flat patch (or
     *  heights that are not numbers) gives {0, 0}: still water has no direction. */
    public static double[] downhill(DoubleBinaryOperator height,int x,int z) {
        double gx=drop(height.applyAsDouble(x-REACH,z),height.applyAsDouble(x+REACH,z));
        double gz=drop(height.applyAsDouble(x,z-REACH),height.applyAsDouble(x,z+REACH));
        double l=Math.hypot(gx,gz);
        return l<1e-9?new double[]{0,0}:new double[]{gx/l,gz/l};
    }
    private static double drop(double behind,double ahead) {
        return Double.isFinite(behind)&&Double.isFinite(ahead)?behind-ahead:0;
    }

    /** Velocity added in one pass to a thing standing in the flood, per block of depth, capped. */
    public static double push(double level) {return Math.min(PUSH_MAX,PUSH_PER_DEPTH*Math.max(0,level));}

    /** What one pass does to a living thing: the velocity {vx, vz} to add, or null when it is left alone.
     *  {@code onWash} whether its column is a wash floor; {@code exempt} whether it is creative, flying or a spectator;
     *  {@code surfaceY} the top of the sheet in world Y and {@code feetY} the thing's own Y. Nothing else is touched: there
     *  is no drowning and no damage. */
    public static double[] carry(boolean onWash,boolean exempt,double surfaceY,double feetY,double level,double[] flow) {
        if(!onWash||exempt||level<SHALLOWEST||feetY>=surfaceY) return null;
        double p=push(level);
        return new double[]{flow[0]*p,flow[1]*p};
    }

    /** The roar's volume, 0 to 1, for a flood at {@code level} whose nearest wash column is {@code distance} blocks away:
     *  silent when dry or past {@link #HEARD}, louder as it nears. */
    public static float roar(double level,double distance) {
        if(level<SHALLOWEST||!(distance<HEARD)) return 0;
        return (float)(.25+.75*(1-Math.max(0,distance)/HEARD));
    }

    /** The cells of the 3 x 3 catchment around a column, distinct and ascending. Neighbours go through the grid, so a WRAPPED
     *  plane reads the far edge across its seam, a BOUNDED one leaves off-map cells out and a cube unfolds across its edge. */
    public static int[] catchment(PlanetGrid grid,double blockX,double blockZ) {
        int centre=grid.cellAt(blockX,blockZ);
        int[] cells=new int[9];
        int n=0;
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) cells[n++]=grid.neighbor(centre,dx,dz);
        Arrays.sort(cells);
        int unique=0;
        for(int i=0;i<cells.length;i++) if(i==0||cells[i]!=cells[i-1]) cells[unique++]=cells[i];
        return Arrays.copyOf(cells,unique);
    }

    /** The highest rate, mm a tick, of the ring steps from {@code began} up to {@code now}: the storm's peak. */
    public static double peakRate(List<FlashFloodTrigger.Step> steps,long began,long now) {
        double peak=0;
        if(steps==null) return 0;
        for(var step:steps) {
            if(step.startTick()>=now) break;
            if(step.endTick()<=began) continue;
            peak=Math.max(peak,step.rate());
        }
        return peak;
    }

    /** The catalog's rain intensity as a rate, mm a tick. */
    public static double legacyRate(double intensity) {return Math.max(0,intensity)*LEGACY_MM_PER_INTENSITY;}
}
