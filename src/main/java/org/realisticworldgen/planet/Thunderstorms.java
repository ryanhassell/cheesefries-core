package org.realisticworldgen.planet;

/** R479. Where thunderstorms reach dune sand, which is where fulgurites are.
 *
 *  A fulgurite is a lightning strike preserved in sand, so it needs two things at once: sand, and lightning. Deserts are
 *  not where lightning is commonest -- the driest core of a sand sea sees almost none, because a thunderstorm is a
 *  column of air lifted by heat and fed by water vapour, and the hyperarid core has the heat without the water. The
 *  strikes come to the MARGINS: the Sahel edge of the Sahara under the monsoon, the Sonoran and Thar under theirs, and
 *  the sand below any range that trips the rising air into storms. So the rule is a CONVECTIVE index built from what
 *  convection needs, read off the model's own fields at the column, multiplied so no one of them carries it alone:
 *  <ul>
 *  <li>HEAT ({@link #HEAT_LOW} to {@link #HEAT_FULL} on the column's temperature): a cold desert's air does not rise
 *      hard enough to build a thunderhead.</li>
 *  <li>VAPOUR ({@link #VAPOUR_LOW} to {@link #VAPOUR_FULL} on the column's moisture): the fuel. Zero in the hyperarid
 *      core (the Atacama's {@link Hyperarid#DRY_FULL} is under it), whole at the wet edge of the dune seas
 *      ({@link Dunes#WET}), so the index rises toward exactly the desert's margin where sand still lies.</li>
 *  <li>A TRIGGER: the orographic lift over the coarse cell ({@link PlanetModel#orographicLift}), up to
 *      {@link #LIFT_GAIN} more where air is forced up a slope.</li>
 *  </ul>
 *  It is not a map of aridity: the aridity that makes the dunes is the opposite of what makes the storms, and the
 *  fulgurites lie where the two overlap. What decides whether a column HAS dune sand is not this class at all but the
 *  block the surface pass left there, read by the decoration: the dune sea is whatever sand the world has. */
public final class Thunderstorms {
    private Thunderstorms() {}
    /** Column temperature at which convection starts to count, and at which it is whole. */
    public static final double HEAT_LOW=-.10,HEAT_FULL=.35;
    /** Column moisture at which there is vapour enough to feed a storm, and at which it is whole. */
    public static final double VAPOUR_LOW=.10,VAPOUR_FULL=.40;
    /** How much more a windward slope's lift makes of the index, at an orographic lift of {@link #LIFT_FULL}. */
    public static final double LIFT_GAIN=.8,LIFT_FULL=.12;

    /** The convective index at a column, 0 to 1. */
    public static double index(double temperature,double moisture,double lift) {
        double heat=Noise.smooth(Noise.clamp((temperature-HEAT_LOW)/(HEAT_FULL-HEAT_LOW),0,1));
        double vapour=Noise.smooth(Noise.clamp((moisture-VAPOUR_LOW)/(VAPOUR_FULL-VAPOUR_LOW),0,1));
        double trigger=1+LIFT_GAIN*Noise.clamp(lift/LIFT_FULL,0,1);
        return Math.min(1,heat*vapour*trigger*STILL);
    }
    /** The index at a column of a planet. */
    public static double index(PlanetModel model,PlanetModel.Sample s,double blockX,double blockZ) {
        return index(s.temperature(),s.moisture(),model.orographicLift(model.grid.cellAt(blockX,blockZ)));
    }

    public static double sandSea(double moisture) {
        return Noise.smooth(Noise.clamp((Dunes.WET-moisture)/(Dunes.WET-SAND_FULL),0,1));
    }
    public static final double SAND_FULL=.30;
    /** The flat-country index is scaled so a whole index needs the trigger: a still, hot, moist plain reaches
     *  {@code STILL} of the most, a windward foot the rest. */
    static final double STILL=.72;

    /** The same over a coarse cell, for the census and the smoke's site: a land cell's stored climate, stormy sand sea. */
    public static double cell(PlanetModel model,int cell) {
        if(model.height(cell)<=model.config.seaLevel()+2) return 0;
        double m=model.moisture(cell);
        return sandSea(m)*index(model.temperature(cell),m,model.orographicLift(cell));
    }
    /** One sand column in this many under the stormiest sky carries a fulgurite at the surface: a strike every few
     *  thousand years on a square metre, and most tubes buried too deep for the wind ever to bare.
     *
     *  MEASURED, not chosen: at 520 the census of real SMALL chunks found three fulgurites in 170 chunks of the strongest
     *  ground (20,000 sand columns), one to every fifty chunks of dune a player crosses, which is a block nobody sees. At
     *  80 the stormiest margin carries one in every nine or so, and the weaker ground (the index is squared) thins to a
     *  find in a long walk. */
    public static final double ONE_IN=80;
    /** Whether the sand at a column shows a fulgurite, from its convective index and a roll in [0, 1). The index is
     *  squared, so the finds crowd the stormiest ground and thin to nothing toward the dry core, never a uniform sprinkle. */
    public static boolean fulgurite(double index,double roll) {return roll<index*index/ONE_IN;}
    /** How many more tubes of the same strike's branching show within a block or two of the first, from a roll. */
    public static int branches(double roll) {return roll<.45?0:roll<.85?1:2;}
}
