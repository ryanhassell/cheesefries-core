package org.realisticworldgen.planet;

/** R348. The water a flying fish lives over. Exocoetidae are an epipelagic animal of the warm and temperate open sea: they
 *  hold in the top few metres of blue water, and the gliding is an escape from what hunts them there -- a dorado, a tuna,
 *  and, for a player, the bow wave of a boat, which reads to a school exactly as a predator's does.
 *
 *  Vanilla's biome is too coarse to say this: {@code minecraft:ocean} is every sea from the tropics to the ice, and a spawner
 *  list on it would put flying fish in cold water where none has ever lived. So the biome's list is the coarse gate and this
 *  is the fine one, read from the model's own fields at the column a spawn is attempted in and by the census offline, so the
 *  game and the census ask one question:
 *  <ul>
 *  <li>WARM or TEMPERATE: the column's sea-level temperature, the one the circulation's warm and cold currents carry
 *      ({@link OceanCirculation#warmth}). Gone at {@link #TEMPERATE_EDGE} and full at {@link #WARM_FULL}, which is R042's
 *      reef line -- tropical water is where they swarm, and the temperate edge is the limit of the ones that stray.</li>
 *  <li>OPEN: metres of water under the surface, gone at {@link #OPEN_GONE} and full at {@link #OPEN_FULL}. A flying fish
 *      needs room to land in and is not a lagoon or a surf-zone animal; this also keeps it off the reef flats and out of
 *      the bays, which have their own life.</li>
 *  </ul>
 *  Pure Java at a column, nothing built and nothing cached. */
public final class FlyingFishWater {
    /** Sea-level temperature (the climate table's scale) at which the water is too cool to hold them at all, and at which it
     *  is fully theirs. {@link KelpForests#REEF_LINE} is the warm end: a kelp coast is cold water and holds none. */
    public static final double TEMPERATE_EDGE=.02,WARM_FULL=.20;
    /** Metres of water: gone at or under {@link #OPEN_GONE}, full from {@link #OPEN_FULL}. */
    public static final double OPEN_GONE=7,OPEN_FULL=22;
    /** The bar at which a column counts as flying-fish water, for the census and for a spawn attempt. */
    public static final double WATER=.35;

    private FlyingFishWater() {}

    /** How far a column is a flying fish's water, 0 to 1. Zero anywhere that is not the sea's own open surface. */
    public static double habitat(PlanetModel.Sample s,int sea) {
        if(!Shores.sea(s,sea)) return 0;
        double t=s.temperature();
        if(t<=TEMPERATE_EDGE) return 0;
        double depth=sea-s.height();
        if(depth<=OPEN_GONE) return 0;
        double warm=Noise.smooth(Noise.clamp((t-TEMPERATE_EDGE)/(WARM_FULL-TEMPERATE_EDGE),0,1));
        double open=Noise.smooth(Noise.clamp((depth-OPEN_GONE)/(OPEN_FULL-OPEN_GONE),0,1));
        return warm*open;
    }
    /** Whether a column's water is flying-fish water: what the spawn rule and the census both ask. */
    public static boolean water(PlanetModel.Sample s,int sea) {return habitat(s,sea)>=WATER;}
    public static boolean water(PlanetModel model,int blockX,int blockZ) {
        return water(model.column(blockX,blockZ),model.config.seaLevel());
    }
}
