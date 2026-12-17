package org.realisticworldgen.planet;

/** R482 and R483: what grows on and under the ice of a frozen sea or lake, and why it grows where it does.
 *
 *  <h2>Fresh ice</h2>
 *  Both belong to YOUNG ice. Frost flowers need the briny, still-wet skin of ice formed within the last day or two; a
 *  brinicle needs ice that is still growing downward and so still squeezing brine out of itself. On a frozen sea the
 *  young ice is in and beside the LEADS -- the lanes and pools of open water the sea keeps -- and on a frozen lake it is
 *  the ice over the deep middle, which is the last to freeze. So {@link #lead} and {@link #lakeFreshness} reads just those two things in the
 *  real blocks round an ice block: how near open water is ({@link #lead}), and, on a lake, how far the shore is
 *  ({@link #middle}). It never reads more than {@link #SHORE_REACH} blocks off, which on the world's side stays inside the chunks a feature pass may read.
 *
 *  <h2>Cold</h2>
 *  Frost flowers want air twenty degrees and more under the ice, and a brinicle wants brine far colder than the sea;
 *  both are read as {@link Freezing#hardness}, the model's own measure of how far past freezing moving water a climate
 *  is, lifted a little so every frozen sea carries some ({@link #cold}).
 *
 *  <h2>Night and day</h2>
 *  A frost flower is a night's growth and the first sun takes it: {@link #frostNight} and {@link #thaws} are the two
 *  weathers the block and the ice's random tick read, written once here so the tests read the same rule. */
public final class SeaIce {
    private SeaIce() {}

    /** Blocks from an ice block within which open water still counts as a lead beside it. */
    public static final int OPEN_REACH=4;
    /** Blocks from a lake's shore at which its ice counts as the last to freeze. */
    public static final int SHORE_REACH=6;
    /** How much a lake's middle, far from any open water, counts as fresh against the edge of a lead. */
    public static final double MIDDLE=.45;
    /** One random tick of a block of ice in this many starts a clump on a frost night (then weighed by freshness); one
     *  in this many of a clump's ticks grows it a clump more; one in this many melts one in the thaw. A block of ice
     *  sees a random tick about every seventy seconds, so a lead's edge flowers over a night and melts over a morning. */
    public static final int FORM_ODDS=6,GROW_ODDS=3,MELT_ODDS=3;

    /** A night frost flowers grow in: dark, no rain or snow falling, open sky over the ice, air cold enough to snow. */
    public static boolean frostNight(boolean dark,boolean raining,boolean sky,boolean cold) {return dark&&!raining&&sky&&cold;}
    /** Weather that melts them: the sun on them, air warm enough to rain, or a lamp. */
    public static boolean thaws(boolean dayOnIt,boolean warm,int blockLight) {return dayOnIt||warm||blockLight>11;}

    /** Whether a column's surface block at (x, y, z) is open water: water with air over it that will stay open. */
    @FunctionalInterface public interface Water {boolean open(int x,int y,int z);}
    /** Whether (x, y, z) is still the frozen lake (ice or water at the ice's level) rather than its shore. */
    @FunctionalInterface public interface Lake {boolean ice(int x,int y,int z);}

    static final int[][] RAYS={{1,0},{-1,0},{0,1},{0,-1},{1,1},{1,-1},{-1,1},{-1,-1}};
    /** Nearness to open water, 1 beside it to 0 at {@link #OPEN_REACH}. */
    public static double lead(int x,int y,int z,Water water) {
        for(int d=1;d<=OPEN_REACH;d++)
            for(int[] r:RAYS) if(water.open(x+r[0]*d,y,z+r[1]*d)) return 1-(d-1)/(double)OPEN_REACH;
        return 0;
    }
    /** How far into a frozen lake the ice at (x, y, z) is, 0 at the shore to 1 at {@link #SHORE_REACH} and beyond. */
    public static double middle(int x,int y,int z,Lake lake) {
        for(int d=1;d<=SHORE_REACH;d++)
            for(int[] r:RAYS) if(!lake.ice(x+r[0]*d,y,z+r[1]*d)) return (d-1)/(double)SHORE_REACH;
        return 1;
    }

    public static double lakeFreshness(int x,int y,int z,Water water,Lake lake) {
        return Math.max(lead(x,y,z,water),MIDDLE*middle(x,y,z,lake));
    }

    /** The cold, 0 to 1, a climate at {@code temperature} gives both: {@link Freezing#hardness}, lifted so a sea just at
     *  the freezing line still carries a little, and zero where moving water does not freeze at all. */
    public static double cold(double temperature) {
        if(!Freezing.freezesMovingWater(temperature+COLD_SLACK)) return 0;
        return .25+.75*Freezing.hardness(temperature);
    }
    /** How far above the moving-water line a frozen sea still counts, since vanilla's frozen ocean reaches a little warmer
     *  than the model's line wherever its temperature noise lets it. */
    public static final double COLD_SLACK=.06;

    /** A coarse cell's cold over the sea, for the census and the smoke's site; {@code shallow} asks for sea a brinicle
     *  can reach the floor of. */
    public static double cell(PlanetModel model,int cell,boolean shallow) {
        double depth=model.config.seaLevel()-model.height(cell);
        if(depth<=0||shallow&&(depth<BRINICLE_SHALLOWEST||depth>BRINICLE_DEEPEST)) return 0;
        return cold(model.temperature(cell));
    }

    // ---- Generation ----
    /** The share of the freshest, coldest ice that carries frost flowers at generation. */
    public static final double FLOWER_SHARE=.42;
    /** Frost flower clumps (0 to 4) on an ice block at generation, from its cold and freshness and a roll in [0, 1).
     *  Most blocks of the freshest ice carry one or two, the very edge of a lead up to four. */
    public static int flowers(double cold,double fresh,double roll) {
        double p=FLOWER_SHARE*cold*fresh;
        if(roll>=p) return 0;
        double strength=1-roll/p;
        return Math.clamp(1+(int)(strength*strength*4),1,4);
    }

    /** One column in this many of the freshest, coldest shallow sea ice roots a brinicle. */
    public static final double BRINICLE_ONE_IN=260;
    /** The deepest sea, in blocks from the ice down to the floor, a brinicle is laid in at generation. */
    public static final int BRINICLE_DEEPEST=14;
    /** The shallowest: a brinicle over a floor a block or two down is only a lump of ice. */
    public static final int BRINICLE_SHALLOWEST=3;
    /** Whether a column of sea ice roots a brinicle at generation: shallow enough to reach the floor, cold, and
     *  weighted to young ice, from a roll in [0, 1). */
    public static boolean brinicle(double cold,double fresh,int depth,double roll) {
        if(depth<BRINICLE_SHALLOWEST||depth>BRINICLE_DEEPEST||cold<=0) return false;
        return roll<cold*(.35+.65*fresh)/BRINICLE_ONE_IN;
    }
    /** How long a brinicle laid at generation has grown, from a roll in [0, 1): most have reached the floor (and hold
     *  some web), the rest hang part of the way down, growing. {@code depth} blocks of water under the ice. */
    public static int grown(int depth,double roll) {
        if(roll<.62) return depth;
        return Math.max(1,(int)Math.floor(depth*(.25+.7*(roll-.62)/.38)));
    }
    /** Strands of web a foot laid at generation has frozen, from a roll in [0, 1). */
    public static int web(double roll) {return 3+(int)Math.floor(roll*9);}
}
