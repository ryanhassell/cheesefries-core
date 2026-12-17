package org.realisticworldgen.planet;

/** Icicles in the cold country: where they hang, and how long, from what causes one.
 *
 *  An icicle is a drip that froze before it fell. So it needs three things at once, and each of them is something the
 *  world already knows at the block it would hang from:
 *  <ul>
 *  <li>COLD ({@link #cold}): a winter that holds ice. Warmer than {@link #WARM} -- the model's line at
 *      which the year's ice lasts, the glaciers' equilibrium line ({@link Glaciers#ELA}, the same value as
 *      {@link Glaciation#FREEZING}) -- no icicle forms at all; the cold is full at {@link #FULL}, the line at which the
 *      model freezes moving water ({@link Freezing#MOVING_WATER}), where the frozen falls and the ice caves already hang
 *      theirs. Between the two they thin out, because a drip is a thin film and freezes in a winter a river runs
 *      through, but only on the coldest nights. The temperature is the SURFACE's over the ceiling -- read at its
 *      column's top ({@link Glaciers#temperature(PlanetModel,double,double,double)}), so it falls with altitude as the
 *      columns' does and a mountain's overhangs carry icicles its valley's do not -- because a cave roof keeps the winter
 *      of the ground over it, not the free air's at its own depth.</li>
 *  <li>WATER to drip ({@link #supply}): a ceiling of ice is its own meltwater and drips wherever it is -- a glacier's
 *      snout cave, a firn bridge over a crevasse, the lip of a frozen fall; a ceiling of rock or soil drips what soaks
 *      down through it from the snow over it, fully under a thin lip ({@link #SEEP_FULL}) and not at all through
 *      {@link #SEEP_GONE} blocks of rock, which is why a near-surface cave's roof has icicles and a deep one has none.</li>
 *  <li>A DRIP EDGE: water running along the underside of an overhang drips off its LIP, and that is where a fringe hangs
 *      -- a ceiling block with open air beside it at its own level ({@link #EDGE}); under the body of a roof the drips
 *      come only where joints let them through ({@link #ROOF}).</li>
 *  </ul>
 *  and air under the ceiling for the icicle to hang in, with a block of air left under its point, so an icicle never
 *  reaches the floor. Never scattered in open air: nothing here places anything that does not hang from a ceiling.
 *
 *  Icicles come in FRINGES, not a scatter: a field a few blocks across ({@link #cluster}) gathers them into runs along
 *  an edge and leaves stretches of the same edge bare, and it grows them longer where they are gathered. Lengths run
 *  one to {@link #LONGEST} blocks, longer where the water is plenty and the cold hard. Every decision is a hash of the
 *  block's own position, so a chunk decides the same icicles whatever was generated first. */
public final class Icicles {
    private Icicles() {}
    /** The warm edge: no icicles over this temperature (the year's ice does not last). */
    public static final double WARM=Glaciers.ELA;
    /** The full cold: moving water freezes, as it does at every frozen fall and ice cave. */
    public static final double FULL=Freezing.MOVING_WATER;
    /** The longest icicle, in blocks: a drip's worth of water in a winter, and pointed dripstone's own reach. */
    public static final int LONGEST=4;
    /** Blocks of rock or soil over a ceiling that meltwater soaks through undiminished, and through which none reaches it. */
    public static final int SEEP_FULL=3,SEEP_GONE=20;
    /** How far under a column's top the generator looks for ceilings: the deepest roof an ice ceiling of a glacier's cave
     *  can stand under. Rock is not dripped on so deep ({@link #SEEP_GONE}); ice is its own water. */
    public static final int REACH=48;
    /** The share of ceilings that carry an icicle where every cause is at its strongest: on a drip edge, and under the
     *  body of a roof. */
    public static final double EDGE=.62,ROOF=.16;

    /** What an icicle freezes onto: ice (its own meltwater), rock, or soil. */
    public enum Host {ICE,ROCK,SOIL}

    /** The cold at a temperature, 0 at {@link #WARM} and over, 1 at {@link #FULL} and under. */
    public static double cold(double temperature) {return Noise.smooth(Noise.clamp((WARM-temperature)/(WARM-FULL),0,1));}
    /** The water that reaches a ceiling, 0 to 1, under {@code depth} blocks of whatever is over it. */
    public static double supply(Host host,int depth) {
        if(host==Host.ICE) return 1;
        return 1-Noise.clamp((depth-SEEP_FULL)/(double)(SEEP_GONE-SEEP_FULL),0,1);
    }
    /** The fringe field at a block, 0 to 1: high along a run of edge that carries icicles, low along a bare one. */
    public static double cluster(long seed,int x,int y,int z) {
        double f=.5+.5*(.7*Noise.value(seed^0x1C1C1EL,x/5.0,y/3.0,z/5.0)+.3*Noise.value(seed^0x1C1C1FL,x/1.9,y/1.9,z/1.9));
        return Noise.smooth(Noise.clamp((f-.34)/.36,0,1));
    }

    /** How long an icicle hangs from the ceiling block at (x, y, z), 0 for none. {@code temperature} is the surface's
     *  over the ceiling; {@code depth} is how many blocks stand over it to its column's top; {@code edge} whether it is a drip edge;
     *  {@code room} how many blocks of air stand under it (counted to {@link #LONGEST} + 1 at most). */
    public static int length(long seed,int x,int y,int z,double temperature,Host host,int depth,boolean edge,int room) {
        if(host==null||room<2) return 0;
        double cold=cold(temperature);
        if(cold<=0) return 0;
        double water=supply(host,depth);
        if(water<=0) return 0;
        double gathered=cluster(seed,x,y,z);
        double chance=(edge?EDGE:ROOF)*cold*water*gathered;
        long h=Noise.mix(seed^0x1C1C1CL^(long)x*0x9E3779B97F4A7C15L^(long)y*0xC2B2AE3D27D4EB4FL^(long)z*0x632BE59BD9B4E019L);
        if(Noise.unit(h)>=chance) return 0;
        double grow=water*(.45+.55*cold)*(.35+.65*gathered);
        int length=1+(int)Math.floor(LONGEST*grow*Noise.unit(h^0x5EEDL));
        return Math.min(Math.min(length,LONGEST),room-1);
    }
}
