package org.realisticworldgen.planet;

/** R377. The coastal fog bank, in one place, because it is now read by two lanes and there must be only one of it.
 *
 *  THE BANK IS ALREADY BUILT, in the atmosphere lane's {@code WaterAir}: air that has crossed cold upwelling water
 *  arrives over warmer land already saturated, and at dusk, when the land stops heating it, the bank that has been
 *  sitting offshore all afternoon comes in with the sea breeze and pours over the first ridge it meets. That class
 *  decides, per column, whether the bank lies there, and it decides it with three numbers: the HOURS it stands in, how
 *  far ABOVE THE SEA the ground it lies on may stand, and how far the SEA is looked for to windward. Those three
 *  numbers are here, and {@code WaterAir} reads them from here, so the fog a player walks through at dusk and the fog
 *  R388's lomas are watered by are the same fog and cannot drift apart.
 *
 *  Nothing here decides anything. It is three constants and the one sentence that makes each of them physical:
 *  <ul>
 *  <li>{@link #RISE} -- the bank is a shallow layer under a temperature inversion, and the inversion is what stops it:
 *      over ground standing higher than this the air is above the inversion and dry, which is why a fog coast has a
 *      sharp top to its cloud and bare rock over it.</li>
 *  <li>{@link #DEPTH} -- how deep the bank lies on the ground it reaches, which is what {@code WaterAir} draws.</li>
 *  <li>{@link #LOOK} -- how far from open water the bank comes in. A sea breeze carries it ashore and the land it
 *      crosses warms it, so it is a thing of the shore and not of the interior.</li>
 *  <li>{@link #FROM} and {@link #TO} -- the hours, in the world's own day, the bank stands in.</li>
 *  </ul>
 *
 *  That the numbers are small is the point and not a compromise: the bank a player sees is a layer a few blocks deep
 *  lying on the first twenty metres of a coast, and R388's green band is exactly that layer's footprint. Move
 *  {@link #RISE} and the fog's ceiling and the lomas band's ceiling move together, because they are one number. */
public final class CoastalFog {
    private CoastalFog() {}
    /** Metres over the sea the bank reaches, and over which the air is above the inversion and dry. */
    public static final int RISE=22;
    /** Blocks deep the bank lies on the ground it reaches: what {@code WaterAir} spreads its fog through. */
    public static final double DEPTH=3.2;
    /** Metres of open water to windward within which the bank comes ashore. */
    public static final int LOOK=22;
    /** The hours the bank stands in, in the world's own day: dusk, when the land stops heating the air over it. */
    public static final int FROM=11000,TO=14000;

    /** R377. When the bank is THICKEST, and when it is gone.
     *
     *  {@link #FROM} and {@link #TO} are when the bank first comes ashore, and they are the hours R388's lomas is
     *  keyed to. They are not the whole of it. A fog coast's day is one long curve and every part of it is a
     *  different piece of physics: through the afternoon the bank sits offshore because the land is hotter than the
     *  sea and the breeze blows off the land; at dusk the land stops heating and the breeze turns, and the bank
     *  comes in over the first ridge; through the night it thickens, because the land goes on cooling and the air
     *  over it keeps saturating; it is deepest at first light, which is why the camanchaca and the Namib's fog are
     *  both dawn things; and then the sun comes up, the ground warms, the inversion lifts and by mid-morning there
     *  is nothing there at all. That is a day, not a window, and {@link #strength} is that day.
     *
     *  The burn-off is the part that has to be a curve rather than an edge. Fog does not stop: it thins from
     *  underneath as the ground warms, so the last of it is a ragged ceiling hanging on the high ground while the
     *  shore below is already clear. A player who walks up a hill through the morning walks back INTO it, which is
     *  the whole reason the lomas band sits where it does. */
    public static final int PEAK=23500,BURN=5000;

    /** How thick the bank is at this hour of the world's day, 0 to 1.
     *
     *  Zero from mid-morning to dusk, climbing from {@link #FROM} to {@link #PEAK} at first light, and falling away
     *  to nothing by {@link #BURN}. Both limbs are smoothed, because a fog bank that arrived on a tick would be a
     *  switch, and a switch is the fault R367 exists to correct in the rain.
     *
     *  Pure arithmetic on one integer, so {@code AtmosphereCheckMain} exercises it without a world. */
    public static double strength(int timeOfDay) {
        int t=Math.floorMod(timeOfDay,24000);
        double building=forward(FROM,PEAK),burning=forward(PEAK,BURN);
        double since=forward(FROM,t);
        if(since<=building) return smooth(since/building);
        double after=forward(PEAK,t);
        if(after<=burning) return smooth(1-after/burning);
        return 0;
    }

    /** Ticks forward round the clock from one hour to another, always positive. */
    static double forward(int from,int to) {return Math.floorMod(to-from,24000);}
    /** The one easing both limbs use: flat at each end, steepest in the middle. */
    static double smooth(double t) {double k=Math.clamp(t,0,1);return k*k*(3-2*k);}
}
