package org.realisticworldgen.planet;

/** How rich a placer find is (RIVER-GOLD 3.5): which of the four archaeology loot tables a gilded block carries. Pure, so the
 *  gold rule and the block code can both use it without depending on each other. */
public enum PlacerTier {LEAN, PAYSTREAK, POCKET, BLACK_SAND}
