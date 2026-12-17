package org.realisticworldgen.planet;

/** R480. Desert varnish on standing rock: the dark glaze a cliff face grows where it almost never rains.
 *
 *  Varnish is manganese and iron oxide cemented onto a rock face with clay by bacteria, a hundredth of a millimetre in a
 *  thousand years, from dust and dew. It needs the rock left alone for that long, so it is a thing of the driest
 *  country, where nothing grows on a face to take it off; and it needs the little water there is to reach the face, so
 *  it is laid where the rare runoff goes -- over the LIP of a cliff at a notch or a channel, and down the face in dark
 *  STREAKS from there, the rock between them bare. It is the same varnish that blackens the Atacama's pavement stones
 *  (R387; the tile shares the pavement's varnish tones), grown on a face instead of a clast.
 *
 *  <ul>
 *  <li>THE COUNTRY ({@link #country}): the Atacama's dryness ({@link Hyperarid#DRY_LOW} to {@link Hyperarid#DRY_FULL} on
 *      the column's moisture) in air that does not freeze ({@link SubBiomes#SALT_FROST} with {@link Yardangs#FROST_BAND}),
 *      or a yardang field, whose flanks are the other standing faces of hyperarid ground. The hyperarid biome's own
 *      claim is not used: it asks for stable, flat ground, which is exactly where there are no faces.</li>
 *  <li>THE FACE: only a column that stands {@link #FACE_MIN} blocks or more over a neighbour, and only its blocks that
 *      are open to the air on that side.</li>
 *  <li>THE RUNOFF ({@link #runoff}): water reaches a lip where the ground behind it rises toward it or where the lip is
 *      notched lower than the rim either side, and never over a crest that sheds it the other way.</li>
 *  <li>THE STREAK ({@link #streak}): a fine field a few blocks across, so neighbouring columns of a face share a streak one
 *      to three blocks wide and the gaps between streaks wander; a streak runs down from the lip for part of the face or
 *      all of it ({@link #length}), ending raggedly, never a band at one height.</li>
 *  </ul> */
public final class DesertVarnish {
    private DesertVarnish() {}
    /** The least drop, in blocks, from a column's top to a neighbour's, that is a face and not a step. */
    public static final int FACE_MIN=3;
    /** The deepest face read, in blocks under its lip. */
    public static final int FACE_MOST=28;
    /** Blocks of the field a streak is across, about. */
    public static final double STREAK_WIDTH=2.6;
    /** The bar the streak field, weighed by the country and the runoff, has to clear. */
    public static final double STREAK_BAR=.40;

    /** How hyperarid the country at a column is, 0 to 1. */
    public static double country(double temperature,double moisture,double yardang) {
        double dry=Noise.smooth(Noise.clamp((Hyperarid.DRY_LOW-moisture)/(Hyperarid.DRY_LOW-Hyperarid.DRY_FULL),0,1));
        double unfrozen=Noise.smooth(Noise.clamp((temperature-SubBiomes.SALT_FROST)/Yardangs.FROST_BAND,0,1));
        return Math.max(dry*unfrozen,Noise.clamp(yardang,0,1)*unfrozen);
    }
    /** The same over a coarse cell with the relief to hold faces, for the census and the smoke's site: hyperarid country
     *  (or a yardang field) whose relief is at least the planet's mean over land. */
    public static double cell(PlanetModel model,int cell) {
        if(model.height(cell)<=model.config.seaLevel()+2) return 0;
        double c=country(model.temperature(cell),model.moisture(cell),model.yardangs().cellPotential(cell));
        return c*Noise.clamp(model.relief(cell)/model.typicalRelief-.6,0,1);
    }
    /** How much of the rare runoff reaches a lip, 0 to 1: {@code behind} is how far the ground two blocks back from the
     *  face stands over the lip (negative where it falls away), {@code notch} how far the rim either side along the face
     *  stands over it. */
    public static double runoff(double behind,double notch) {
        return Noise.clamp((behind+1)/4,0,1)+Noise.clamp(notch/2,0,.6);
    }
    /** Whether the column of a face at (x, z) carries a streak, from the country, the runoff and a field. */
    public static boolean streak(long seed,int x,int z,double country,double runoff) {
        if(country<=0||runoff<=0) return false;
        // The warped, turned two-octave field (SulfurDressing.blob), whose contours wander: plain value noise is nearly
        // straight between its lattice points and would space the streaks along a face like fence posts.
        double field=Noise.clamp((SulfurDressing.blob(seed^0x7A2E15L,x,z,STREAK_WIDTH)+1)/2,0,1);
        return field*country*(.45+.75*Math.min(1,runoff))>STREAK_BAR;
    }
    /** Blocks a streak runs down a face {@code face} blocks deep, from a roll in [0, 1): at least two, and anything from
     *  under half the face to the whole of it. */
    public static int length(int face,double roll) {
        return Math.clamp((int)Math.ceil(face*(.4+.6*roll)),Math.min(2,face),face);
    }
}
