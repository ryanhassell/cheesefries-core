package org.realisticworldgen.planet;

/** R484. Where stromatolites still grow: warm, hypersaline shallows too salty for anything to graze the mat.
 *
 *  Living stromatolites were everywhere for two billion years and are nearly gone, because snails and fish eat the mat
 *  that builds them. They survive where the water is too salty for the grazers: Hamelin Pool in Shark Bay, a lagoon of a
 *  hot, dry coast cut off from the ocean behind a bank so that the sun evaporates it to twice the sea's salt; the lagoons
 *  of the Persian Gulf's sabkha coast; and the warm soda lakes, whose alkaline brine keeps them too. So the cause is
 *  WATER THAT EVAPORATES FASTER THAN IT IS REPLACED, in sunlight, a block or three deep, and the model states exactly that
 *  in two places, both read here and neither re-invented:
 *  <ul>
 *  <li>THE SABKHA COAST ({@link Sabkhas#plain}): hot and arid, within the sea's reach, on a flat, and SHELTERED from the
 *      swell ({@link Coasts#exposureField}) -- which is the restricted lagoon behind its bank, the Hamelin Pool clause.
 *      The shallows off that coast are the salt water; the sabkha is the same sea's evaporation on the land beside it.</li>
 *  <li>A HOT SODA LAKE ({@link SodaLakes#hot}): an evaporating closed lake, alkaline and saline, warm enough to bloom.</li>
 *  </ul>
 *  and THE SHALLOWS: {@link #DEPTH_LEAST} to {@link #DEPTH_MOST} blocks of water, whole between one and three, where the
 *  light reaches the mat and a mound one to three blocks tall stands just under the surface, as Shark Bay's do at high
 *  water.
 *
 *  THE FORM ({@link #mound}): clustered heads -- domes and short columns -- in patches that crowd where the cause is
 *  strongest and thin to scattered single heads and then nothing, never a paved floor; each head's height from a roll
 *  and the patch's heart, never standing out of the water. */
public final class Stromatolites {
    private Stromatolites() {}
    /** Blocks of water a head grows in: the least, the most, and the band between in which it grows best. */
    public static final double DEPTH_LEAST=.8,DEPTH_MOST=4.5,DEPTH_FULL_FROM=1.2,DEPTH_FULL_TO=3.2;
    /** The size of a patch of heads, in blocks, about. */
    public static final double PATCH=6.5;
    /** Strength under which nothing grows. */
    public static final double LEAST=.12;

    /** How strongly the shallows at a column grow stromatolites, 0 to 1: the coast's or the lake's cause times the depth. */
    public static double strength(double cause,double depth) {
        if(cause<=0||depth<DEPTH_LEAST||depth>DEPTH_MOST) return 0;
        double d=depth<DEPTH_FULL_FROM?(depth-DEPTH_LEAST)/(DEPTH_FULL_FROM-DEPTH_LEAST)
                :depth>DEPTH_FULL_TO?(DEPTH_MOST-depth)/(DEPTH_MOST-DEPTH_FULL_TO):1;
        return Noise.clamp(cause,0,1)*Noise.smooth(Noise.clamp(d,0,1));
    }
    /** The sea's cause at a column: the sabkha coast, over sea water the sea still joins. */
    public static double coast(PlanetModel model,PlanetModel.Sample s,double blockX,double blockZ) {
        if(!Shores.sea(s,model.config.seaLevel())) return 0;
        var at=model.grid.facePoint(blockX,blockZ);
        return Sabkhas.of(model).plain(at.face(),at.u(),at.v());
    }
    /** A hot soda lake's cause at a column: whole in its water, nothing outside it. */
    public static double lake(PlanetModel model,PlanetModel.Sample s,double blockX,double blockZ) {
        var soda=SodaLakes.of(model);
        if(!soda.water(s,blockX,blockZ)) return 0;
        return soda.hot(soda.lake(s,blockX,blockZ))?.85:0;
    }

    /** The coast's cause over a coarse cell near the waterline, for the census and the smoke's site. */
    public static double cell(PlanetModel model,int cell) {
        int sea=model.config.seaLevel();double h=model.height(cell);
        if(h>sea+3||h<sea-8) return 0;
        var grid=model.grid;
        return Sabkhas.of(model).plain(grid.face(cell),grid.u(cell),grid.v(cell));
    }
    /** The height (0 to 3 blocks) of the head at (x, z) in shallows of {@code strength} with {@code room} blocks of water
     *  over the bed. Patches of about {@link #PATCH} blocks crowd where the strength is high and shrink to single heads
     *  where it is low; inside a patch about half the columns stand a head, taller toward the patch's heart. */
    public static int mound(long seed,int x,int z,double strength,int room) {
        if(strength<LEAST||room<1) return 0;
        double patch=SulfurDressing.blob(seed^0x57A0L,x,z,PATCH);
        double bar=.78-.62*strength;
        if(patch<bar) return 0;
        double roll=SubBiomes.roll(seed,x,z,0x57A1L);
        if(roll>.56) return 0;
        double heart=Noise.clamp((patch-bar)/.5,0,1);
        int h=1+(int)Math.floor((heart*.7+.3*SubBiomes.roll(seed,x,z,0x57A2L))*2.99*strength+.25);
        return Math.clamp(h,1,Math.min(3,room));
    }
}
