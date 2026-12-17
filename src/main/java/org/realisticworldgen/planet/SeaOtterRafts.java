package org.realisticworldgen.planet;

/** R296. The water a sea otter rafts in: a kelp forest of R215 ({@link KelpForests}) shallow enough to feed in. An otter has
 *  no blubber and no fat to spare; it eats a quarter of its own weight a day off the floor, so it lives where the floor is
 *  within a breath-hold of the surface and where the canopy it sleeps wrapped in reaches that surface. It is not a general
 *  sea animal, and this is why the census counts raft water rather than ocean: a forest in forty metres of water is a forest
 *  no otter can work.
 *
 *  So: the forest's own habitat at or over {@link KelpForests#FOREST}, in {@link #DIVE_LIMIT} metres of water or less. The
 *  kelp forest biome is placed by the same {@link KelpForests#forest} test, so the biome's spawner list is the coarse gate
 *  and the depth here the fine one -- an otter never spawns over the deep outer edge of its own forest.
 *
 *  Pure Java at a column, so the census, the report and the spawn rule ask one question. */
public final class SeaOtterRafts {
    /** Metres of water an otter will work the floor of. Enhydra dives to about 25 m and feeds mostly far shallower; past
     *  this the forest stands in water it cannot reach the bottom of. */
    public static final double DIVE_LIMIT=25;
    /** Metres of water under which a floor is too shallow to hold a raft: the surf breaks on it. */
    public static final double SURF=Shores.SHALLOW;

    private SeaOtterRafts() {}

    /** Whether a column is raft water: a kelp forest whose floor an otter can reach. */
    public static boolean raft(KelpForests kelp,PlanetModel.Sample s,int sea,int blockX,int blockZ) {
        double depth=sea-s.height();
        if(depth<=SURF||depth>DIVE_LIMIT) return false;
        return kelp.forest(s,blockX,blockZ);
    }
    public static boolean raft(PlanetModel model,int blockX,int blockZ) {
        return raft(KelpForests.of(model),model.column(blockX,blockZ),model.config.seaLevel(),blockX,blockZ);
    }
}
