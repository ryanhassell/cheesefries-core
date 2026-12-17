package org.realisticworldgen.planet;

import java.util.function.IntPredicate;

/** GOLD-PANNING 2.1: whether a player may start a pan on a block. Pure; the item turns the world into these arguments and the
 *  refusal into nothing at all (a pan in the hand never blocks normal building, so a refusal is a plain pass, not a message).
 *
 *  <p>{@code waterAbove} is how many water blocks stand directly above the target before the first non-water block, 0..3, where 3
 *  means "three or more". A shallow pan is 1 or 2: a wrist deep in the bed and no deeper than a standing player can reach. */
public final class PanAction {
    private PanAction() {}

    /** The answer: {@link #OK} or the first rule that failed, in the order the rules are listed in 2.1. */
    public enum Result {
        OK,
        /** The block is neither a pannable bed block nor a gilded one (mud, clay and cobble are refused as plain blocks). */
        NOT_PANNABLE,
        /** No water above the bed block, or the water is more than two blocks deep. */
        BAD_DEPTH,
        /** The player is not in water. */
        NOT_IN_WATER,
        /** The player is swimming under the surface (the eyes are in the water). */
        UNDER_WATER;
        public boolean ok() {return this==OK;}
    }

    /** The shallow band: one or two blocks of water above the bed. */
    public static final int MIN_WATER=1,MAX_WATER=2;

    public static Result check(boolean pannable,boolean gilded,int waterAbove,boolean inWater,boolean underWater) {
        if(!pannable&&!gilded) return Result.NOT_PANNABLE;
        if(waterAbove<MIN_WATER||waterAbove>MAX_WATER) return Result.BAD_DEPTH;
        if(!inWater) return Result.NOT_IN_WATER;
        if(underWater) return Result.UNDER_WATER;
        return Result.OK;
    }

    /** Counts the water blocks above a bed block, stopping at 3: {@code isWaterAtOffset.test(n)} is whether the block n above is water. */
    public static int waterAbove(IntPredicate isWaterAtOffset) {
        int n=0;
        while(n<3&&isWaterAtOffset.test(n+1)) n++;
        return n;
    }
}
