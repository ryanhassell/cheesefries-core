package org.realisticworldgen.planet;

/** R481. Where a snowfield is carved into penitentes, and how a field of them stands.
 *
 *  THE CAUSE is narrow, and every clause is a field the model holds, MULTIPLIED so none of them carries it alone:
 *  <ul>
 *  <li>PERMANENT SNOW: the column's own temperature, with its lapse ({@link Glaciers#temperature}), past the equilibrium
 *      line ({@link Glaciers#ELA}), whole {@link #COLD_SPAN} beyond it. A snowfield that melts each summer has nothing to
 *      sculpt.</li>
 *  <li>DRY AIR ({@link #DRY_FULL} to {@link #DRY_GONE} on the column's moisture). This is the clause that makes them:
 *      in dry air the sun's energy goes into SUBLIMATION, which cools the snow it leaves, so a hollow deepens faster than
 *      the ridge beside it; in humid air it melts, meltwater fills the hollows and the surface smooths. The wet end is
 *      the glaciers' snow-fed line ({@link Glaciers#SNOW_FULL}): the thickest ice grows where penitentes never do.</li>
 *  <li>A HIGH SUN ({@link #SUN_FULL} to {@link #SUN_GONE} of latitude, from the planet's geometry as
 *      {@link Ecoregions#latitude} reads it): the energy that sublimes them. The dry Andes and the Himalaya at thirty
 *      degrees have them; the dry polar snow does not, because its sun is too low. A tropical column that is past the
 *      snowline is past it because it is HIGH, which is the altitude clause without a number in metres.</li>
 *  </ul>
 *  So the place is the dry high Andes -- the puna's summits over the salars, the snowfields of the Atacama's volcanoes --
 *  and not every glacier. The block is laid only on real snow and ice the world already has there (the decoration reads
 *  the block); this class says how strongly the country makes them and how a field of them is set out.
 *
 *  THE FIELD. The blades stand in RANKS across the line to the noon sun ({@link #row}): a trough between each rank and
 *  the next, the ranks wandering and breaking, the blades along a rank separated by notches, all leaning toward the sun.
 *  Their height follows the cause: tallest (four blocks, over a player's head) where it is strongest, two where it
 *  gives out, and nothing past that, so a field thins out into plain snow instead of stopping at a line. */
public final class Penitentes {
    private Penitentes() {}
    /** Past the equilibrium line on the climate scale at which the snow is wholly permanent. */
    public static final double COLD_SPAN=.12;
    /** Moisture at and under which the air is dry enough to sublime the snow into blades, and at which none form. */
    public static final double DRY_FULL=.30,DRY_GONE=Glaciers.SNOW_FULL;
    /** Latitude (0 at the equator, 1 at a pole) up to which the sun is high enough, and past which it is not. */
    public static final double SUN_FULL=.35,SUN_GONE=.52;
    /** Blocks over the sea a column must stand: a tropical snowfield is a summit, never a coast. */
    public static final double HIGH=70;
    /** Blocks from one rank to the next, trough included, and how far a rank wanders either way. */
    public static final double SPACING=2.5,WANDER=1.15;
    /** The strength under which nothing stands. */
    public static final double LEAST=.18;

    /** How strongly a column's climate makes penitentes, 0 to 1. */
    public static double strength(double temperature,double moisture,double latitude,double height,int sea) {
        if(height<sea+HIGH) return 0;
        double cold=Noise.smooth(Noise.clamp((Glaciers.ELA-temperature)/COLD_SPAN,0,1));
        if(cold<=0) return 0;
        double dry=Noise.smooth(Noise.clamp((DRY_GONE-moisture)/(DRY_GONE-DRY_FULL),0,1));
        double sun=Noise.smooth(Noise.clamp((SUN_GONE-Math.abs(latitude))/(SUN_GONE-SUN_FULL),0,1));
        return cold*dry*sun;
    }
    /** The same at a column of a planet: its lapsed temperature at the height given, and its latitude. */
    public static double strength(PlanetModel model,PlanetModel.Sample s,double blockX,double blockZ,double height) {
        var at=model.grid.facePoint(blockX,blockZ);
        double latitude=model.ecoregions().latitude(at.face(),at.u(),at.v());
        return strength(Glaciers.temperature(model,blockX,blockZ,height),s.moisture(),latitude,height,model.config.seaLevel());
    }

    /** The same over a coarse cell, for the census and the smoke's site: its lapse-corrected temperature, moisture,
     *  latitude and height. */
    public static double cell(PlanetModel model,int cell) {
        var grid=model.grid;
        double latitude=model.ecoregions().latitude(grid.face(cell),grid.u(cell),grid.v(cell));
        return strength(Glaciers.temperature(model,cell),model.moisture(cell),latitude,model.height(cell),model.config.seaLevel());
    }
    /** The height (0, or 2 to 4) of the blade at (x, z) in a field of {@code strength}, with the sun along the z axis
     *  ({@code sunAlongZ}) or the x axis. A rank stands where the wandering coordinate along the sun's line comes round to
     *  a whole multiple of {@link #SPACING}; along the rank, notches break it into blades; the height is the strength
     *  with a roll, tallest in the heart of the field. */
    public static int row(long seed,int x,int z,boolean sunAlongZ,double strength) {
        if(strength<LEAST) return 0;
        double along=sunAlongZ?z:x,across=sunAlongZ?x:z;
        // The ranks wander: the coordinate along the sun's line is pushed by a field of about a dozen blocks, so a rank
        // bends and two ranks drift nearer and further apart instead of ruling parallel lines.
        double warp=WANDER*SulfurDressing.blob(seed^0x9E417EL,x,z,12);
        double phase=(along+warp)/SPACING;
        double off=Math.abs(phase-Math.floor(phase+.5));
        if(off>.235) return 0;
        // Notches along the rank, and whole stretches of it gone where the field is weakest.
        double notch=SulfurDressing.blob(seed^0x9E4180L,(int)Math.floor(across),(int)Math.floor(along/SPACING)*7,2.2);
        if(notch<.55-.9*strength) return 0;
        double roll=SubBiomes.roll(seed,x,z,0x9E4181L);
        int h=(int)Math.floor(1.6+2.8*strength*(.5+.5*roll));
        return h<2?0:Math.min(h,4);
    }
}
