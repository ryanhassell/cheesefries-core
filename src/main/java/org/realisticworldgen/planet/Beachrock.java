package org.realisticworldgen.planet;

/** R485. Beachrock of coquina: a beach turned to stone in its own intertidal band.
 *
 *  On a warm coast the sea water in a beach's sand is saturated with carbonate, and where it is wetted and dried twice a
 *  day -- the intertidal band and nowhere else -- aragonite and calcite cement the grains and the broken shells together
 *  within a few decades into slabs of rock: long, thin ledges lying in the beach parallel to the waterline and dipping
 *  gently to the sea, exposed where the loose sand is stripped off them, often in two or three bands that record where the
 *  shoreline stood. Where the beach is made of shells, the rock is COQUINA.
 *
 *  The cause is three things, each read from the model or from the beach itself:
 *  <ul>
 *  <li>WARM WATER ({@link #WARM_LOW} to {@link #WARM_FULL} on the column's temperature): beachrock is a thing of the
 *      tropics and the subtropics; a cold sea dissolves carbonate rather than precipitating it.</li>
 *  <li>SHELLS: a carbonate shore ({@link Sediment#CARBONATE}) makes the most, any warm sand beach some, and the
 *      productive water ({@link PlanetModel.Sample#productivity}) that grows the shells more again.</li>
 *  <li>THE INTERTIDAL BAND: the ground's height near the waterline, read against a LINE of its own ({@link #ledge}) --
 *      two old shorelines a few tenths of a block apart, each wandering along the coast -- so a ledge follows a contour
 *      of the beach, a block to a few wide as the beach is steep or gentle, and breaks into slabs where the field says
 *      the sand still covers it.</li>
 *  </ul>
 *  The decoration lays it only in sand the beach has (and in a sabkha shore's own sand and mud), so it is always the
 *  beach itself turned to rock and never rock laid on something else. */
public final class Beachrock {
    private Beachrock() {}
    /** Column temperature at which beachrock begins to form, and at which it is whole. */
    public static final double WARM_LOW=.02,WARM_FULL=.30;
    /** The shorelines a ledge follows, in blocks over the sea's surface (the top water block's top is at +1 over the
     *  model's sea level, so 0 is a hand under the water's edge). */
    static final double[] LINES={-.35,.45};
    /** How far either side of its line, across the ground's own gradient, a ledge reaches: half a block. */
    static final double HALF=.5;

    /** How strongly a warm beach at a column makes beachrock, 0 to 1. */
    public static double strength(double temperature,Sediment sediment,double productivity) {
        double warm=Noise.smooth(Noise.clamp((temperature-WARM_LOW)/(WARM_FULL-WARM_LOW),0,1));
        if(warm<=0) return 0;
        double shells=sediment==Sediment.CARBONATE?1:.55+.45*Noise.clamp(productivity,0,1);
        return warm*shells;
    }
    /** A coarse cell at the waterline's warmth and shells, for the census and the smoke's site. */
    public static double cell(PlanetModel model,int cell) {
        int sea=model.config.seaLevel();double h=model.height(cell);
        if(Math.abs(h-sea)>4) return 0;
        return strength(model.temperature(cell),Sediment.values()[model.sediment(cell)],0);
    }
    /** Whether the column at (x, z), {@code above} blocks of ground over the sea's surface on a beach whose ground falls
     *  {@code grade} blocks a block, is a ledge of beachrock in a beach of {@code strength}. */
    public static boolean ledge(long seed,int x,int z,double above,double grade,double strength) {
        if(strength<=0) return false;
        double g=Math.max(.05,grade);
        for(int k=0;k<LINES.length;k++) {
            double line=LINES[k]+.18*Noise.value(seed^(0xBEAC4L+k),x/47.0,0,z/47.0);
            if(Math.abs(above-line)>HALF*Math.max(1,g*2.2)) continue;
            // Slabs: the sand still lies over the rest, more of it the weaker the cause, so the ledge thins out into
            // single slabs and then nothing along a coast that cools.
            double open=SulfurDressing.blob(seed^(0xBEAC8L+k),x,z,5.5);
            if(open>.62-.7*strength-(k==0?.1:0)) return true;
        }
        return false;
    }
}
