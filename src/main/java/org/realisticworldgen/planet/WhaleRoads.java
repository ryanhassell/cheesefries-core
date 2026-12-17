package org.realisticworldgen.planet;

/** R319, R202. THE WATER A GREAT WHALE CROSSES, and the two ends it crosses it between.
 *
 *  R319's whole geography is one sentence -- "they travel the same routes between cold feeding water and warm calving
 *  water with the seasons" -- and that sentence names three different places, not one habitat:
 *  <ul>
 *  <li>the FEEDING ground, cold and fed. A rorqual eats for half the year and starves for the other half, and where it
 *      eats is where the sea is productive: the same {@code productivity} field the seabirds' shoal is read from
 *      ({@link org.realisticworldgen.fabric.mob.MobSpawns#SHOAL}), at the cold end of the temperature scale;</li>
 *  <li>the CALVING ground, warm and -- this is the part that surprises people -- barren. A calf is born with no blubber
 *      and cannot survive in feeding water; the warm sea it is born in has almost nothing in it to eat, which is why
 *      the mother fasts. So the calving rule takes warmth and does NOT take productivity, and the two grounds are
 *      therefore disjoint by construction rather than by a constant somebody chose;</li>
 *  <li>and the ROAD between them, which is simply open sea deep enough to swim. That is most of an ocean, and it should
 *      be: a whale in transit is the thing a player sees from a boat in the middle of nowhere.</li>
 *  </ul>
 *
 *  ONE FIELD DOES THE MIGRATION, and it is the same field that made the two ends different. The grounds are at
 *  different temperatures, temperature on this planet falls off with latitude, so "go to the feeding ground" is "go
 *  toward the pole" and "go to the calving ground" is "go toward the equator" -- which is what a whale's migration
 *  actually is, and which means the route needs no stored path, no waypoint list and no second field. A whale asks
 *  which hemisphere it is in ({@link org.realisticworldgen.fabric.bird.BirdSeason#southern}) and swims north or south.
 *
 *  Pure column arithmetic, no blocks: the census offline and the spawn rule in the game ask exactly these methods. */
public final class WhaleRoads {
    private WhaleRoads() {}

    /** Metres of water a great whale wants under it. It is not a shelf animal and it is fourteen blocks long: past this
     *  line there is room to dive, and inside it there is a beach to strand on. Deliberately the same order as the
     *  narwhal's deep water, because they are the same kind of animal asking the same question of the same sea. */
    public static final double ROAD_DEEP=22;
    /** How open the water has to be for a road to run through it, on R227's own fetch ring. A whale crosses an OCEAN;
     *  a fjord, a lagoon and a strait two dozen blocks wide are not roads, and the fetch ring is what already knows the
     *  difference -- it is the same test that decides whether a coast grows a beach. Looser than the seabirds' .35,
     *  because a whale will come down a wide sound and a gannet will not work one. */
    public static final double OPEN=.28;
    /** The cold end and the warm end of the sea a whale uses, on the climate table's own scale. Below the cold line is
     *  water with a lid on it -- that is the narwhal's (R364) and not this animal's -- and above the warm line there is
     *  no sea left on the scale. */
    public static final double COLDEST=Freezing.MOVING_WATER,WARMEST=1;
    /** The scale those two sit on is the climate table's own -1 to 1, the same one
     *  {@link org.realisticworldgen.fabric.mob.MobSpawns#SEA_COLD} and {@code SEA_WARM} cut the seabirds' coasts at. The
     *  numbers below are deliberately THE SAME LINES, so a player sailing a meridian meets the penguin's water, then the
     *  whale's feeding ground, then the road, then the pelican's water and the calving ground, in that order and at the
     *  same latitudes. They are repeated here rather than imported because this package knows nothing of the game.
     *
     *  The temperature under which water is FEEDING water, and over which it is CALVING water. The gap between them is
     *  the road, and it is wide on purpose: an animal that is at one of its two ends at every moment is never seen
     *  travelling, and the travelling is what R319 asks a player to see. */
    public static final double FEED_WARMEST=.30,CALVE_COLDEST=.55;
    /** Productivity at which a cold sea is worth crossing an ocean to eat in. The seabirds' shoal bar, raised: a
     *  feeding ground is not merely fed, it is the best water on the planet, which is why the animal goes so far. */
    public static final double FEED_RICH=.42;

    /** THE ROAD: open sea, deep enough to swim, unfrozen. What a whale may be anywhere on. */
    public static boolean road(PlanetModel planet,int blockX,int blockZ) {
        var column=planet.column(blockX,blockZ);
        return road(planet,column,blockX,blockZ);
    }
    public static boolean road(PlanetModel planet,PlanetModel.Sample column,int blockX,int blockZ) {
        int sea=planet.config.seaLevel();
        if(sea-column.height()<ROAD_DEEP) return false;
        if(column.temperature()<COLDEST||column.temperature()>WARMEST) return false;
        return Shores.openness(planet,blockX,blockZ,sea)>=OPEN;
    }
    /** THE FEEDING GROUND: the cold, rich end of the road. */
    public static boolean feeding(PlanetModel planet,int blockX,int blockZ) {
        var column=planet.column(blockX,blockZ);
        if(column.temperature()>FEED_WARMEST) return false;
        if(column.productivity()<FEED_RICH) return false;
        return road(planet,column,blockX,blockZ);
    }
    /** THE CALVING GROUND: the warm end of it, and nothing said about food, because there is none. */
    public static boolean calving(PlanetModel planet,int blockX,int blockZ) {
        var column=planet.column(blockX,blockZ);
        if(column.temperature()<CALVE_COLDEST) return false;
        return road(planet,column,blockX,blockZ);
    }

    /** R333. THE ORCA'S WATER: cold and polar seas, and they are a shelf-and-deep animal rather than a deep one.
     *
     *  R333 says "cold and polar seas" in as many words, so the rule is the cold end of the same sea the whale feeds in
     *  -- which is also the seam the requirement asks for, since a pod that harries a whale has to be in water the
     *  whale is in. It does NOT take the productivity bar: a pod hunts seals along pack ice as readily as it drives a
     *  shoal, and the ice of R257 is at the cold end where the shoals are thinnest. */
    public static final double ORCA_WARMEST=.30;
    /** Metres of water a pod will work. Shallower than a great whale's road: an orca washes a seal off a floe at the
     *  ice edge, which is shelf water, and hunts a shoal over a bank. */
    public static final double ORCA_DEEP=12;
    public static boolean orcaWater(PlanetModel planet,int blockX,int blockZ) {
        var column=planet.column(blockX,blockZ);
        int sea=planet.config.seaLevel();
        if(sea-column.height()<ORCA_DEEP) return false;
        // NO COLD BOUND. The whale's road stops at the ice because a rorqual cannot live under a lid; a pod works the
        // EDGE of that lid, which is the coldest water there is, and R333 puts its seal hunt on the floes of R257.
        if(column.temperature()>ORCA_WARMEST) return false;
        return Shores.openness(planet,blockX,blockZ,sea)>=OPEN;
    }
}
