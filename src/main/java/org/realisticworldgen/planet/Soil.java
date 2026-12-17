package org.realisticworldgen.planet;

/** How deep the soil is, as a consequence rather than as a constant.
 *
 *  R187. Vanilla's surface rule puts the same three or four blocks of dirt under the grass everywhere, from
 *  an alpine face to a floodplain, and that single constant is why the rock under it was invisible: a player
 *  never saw the bedrock because the bedrock was never at the surface. Soil is not a covering, it is a
 *  BALANCE — rock weathers into it from below and gravity and water take it away from above — so its depth
 *  follows the three things that set the two sides of that balance:
 *
 *  SLOPE removes it. Past about thirty degrees nothing stays: creep, slides and rain move material downhill
 *  faster than weathering makes it, which is why steep ground anywhere on Earth is bare rock with soil only
 *  in the benches. This is the strongest of the three terms and it is squared, because both the transport
 *  rate and the residence time worsen with gradient.
 *
 *  CLIMATE makes it. Weathering is a chemical process: it needs water to run and warmth to run quickly. Wet
 *  tropics carry metres of it, and cold or arid country carries almost none — not because the rock there is
 *  different but because nothing has broken it down. This is the term that puts bare rock in a cold desert
 *  and deep soil in a warm wet lowland, and it is what makes the same granite read differently in two
 *  climates, which is worth more to a player than another rock type would be.
 *
 *  TIME is the third, and it is the one that a height field alone cannot say. Freshly uplifted rock has not
 *  been standing long enough to have weathered at all, however gentle and however wet it is; an old stable
 *  surface has had the whole of that time. Uplift is the model's measure of how recently the ground was
 *  made, so it is read directly.
 *
 *  Warmth, water and time MULTIPLY, because chemical weathering needs all three and any one of them at zero
 *  stops it: a warm wet surface made yesterday has no soil, and neither has an old wet one in a polar
 *  desert. But their product is not the answer on its own. Frost, salt and wind break rock everywhere and
 *  leave a gritty regolith that owes nothing to climate, so the chemical term is scaled into the range above
 *  {@link #REGOLITH} rather than down to nothing; without that floor, three terms each near their minimum
 *  multiplied out to bare rock over 48.6% of measured land, which is as wrong in its direction as the
 *  constant it replaces is in the other. Slope is the exception and is applied outside the floor, because
 *  gravity does take everything: a face steep enough sheds grit as readily as soil.
 *
 *  R239 separates two questions this class used to answer with one number. HOW MUCH soil is {@link #depth},
 *  unchanged: by thirty degrees it has thinned to nothing worth counting. WHETHER there is any is
 *  {@link #holdingSlope}: a thin mantle of grit and roots stays on a hillside until the slope fails, which for
 *  loose debris is its angle of repose and under a rooted forest is steeper still. Reading the first as the
 *  second rounded every hillside past about eleven degrees to bare rock in any climate short of warm, wet and
 *  old, and the world read as stone. Rock now shows where the ground is steep enough to shed its cover, which
 *  is cliffs, cuts, banks and mountain faces, and where a biome's own surface is rock. */
public final class Soil {
    private Soil() {}
    /** Deepest soil anywhere, in blocks. A warm wet old lowland, and nothing else, reaches this. */
    public static final double MAX_DEPTH=6;
    /** Gradient at which soil is gone: rise over run, so .58 is thirty degrees. */
    private static final double BARE_SLOPE=.58;
    /** Uplift, in the model's units, at which ground counts as freshly made and carries no developed soil. */
    private static final double FRESH_UPLIFT=46;
    /** The share of the full depth that physical weathering alone supplies, on ground gentle enough to hold
     *  it. This is the grit under a tundra or a stony desert: no climate makes it and no climate removes it. */
    private static final double REGOLITH=.18;
    /** Soil depth in blocks at a column.
     *
     *  @param slope       local surface gradient, rise over run
     *  @param temperature climate temperature, -1 to 1
     *  @param moisture    climate moisture, 0 to 1
     *  @param uplift      how hard this ground has been pushed up recently, in the model's uplift units */
    public static double depth(double slope,double temperature,double moisture,double uplift) {
        double gradient=Noise.clamp(1-slope/BARE_SLOPE,0,1);
        // Frost shatters rock but does not rot it, so a cold surface keeps a thin gritty regolith and no more.
        double warm=Noise.clamp((temperature+.55)/1.05,0,1);
        // Not linear in moisture: the difference between a desert and a steppe matters far more to weathering
        // than the difference between a wet forest and a wetter one, which is already saturated.
        double wet=Noise.smooth(Noise.clamp((moisture-.12)/.46,0,1));
        double stable=Noise.clamp(1-uplift/FRESH_UPLIFT,0,1);
        return MAX_DEPTH*gradient*gradient*(REGOLITH+(1-REGOLITH)*warm*wet*stable);
    }
    /** Gradient a mantle of loose grit holds on where nothing binds it: the angle of repose of frost- and
     *  salt-broken debris, about thirty-seven degrees. Cold, dry and new ground loses its cover past this. */
    private static final double HOLD_LOOSE=.75;
    /** Gradient a rooted soil holds on, about fifty degrees: roots tie a forest's soil to slopes far steeper
     *  than loose grit stands at, which is why a humid mountainside is wooded to the foot of its crags. */
    private static final double HOLD_ROOTED=1.2;
    /** The gradient past which the ground at a column is bare rock (R239).
     *
     *  {@link #depth} answers how MUCH soil there is, and rounding that to blocks answered a different
     *  question — whether there is any — by accident: under half a block rounded to none, which bared every
     *  hillside past about eleven degrees in any climate that was not warm, wet and old. Measured at seed 847
     *  that left the top block bare rock on 26-53% of dry land by preset and on 12-28% of land gentler than
     *  twenty-two degrees, and it is why a taiga read as stone. Thin soil is still soil: a grass root mat over a
     *  hand's depth of grit is the ordinary cover of a boreal hillside, and nothing strips it until the slope fails.
     *
     *  So presence is its own term, a failure gradient between the two above, and the same three things that
     *  make soil decide how steep it survives. Water and warmth grow the roots that bind it (water first,
     *  because a cold wet taiga is densely rooted and a warm desert is not), and time is what lets a mantle
     *  form on a slope at all: freshly uplifted ground holds grit only as far as loose grit stands. */
    public static double holdingSlope(double temperature,double moisture,double uplift) {
        return HOLD_LOOSE+(HOLD_ROOTED-HOLD_LOOSE)*rooting(temperature,moisture,uplift);
    }
    /** How well roots bind the ground here, 0 to 1: water first, warmth after it, and time to have grown them. */
    private static double rooting(double temperature,double moisture,double uplift) {
        double warm=Noise.clamp((temperature+.55)/1.05,0,1);
        double wet=Noise.smooth(Noise.clamp((moisture-.12)/.46,0,1));
        double stable=Noise.clamp(1-uplift/FRESH_UPLIFT,0,1);
        return wet*(.4+.6*warm)*(.35+.65*stable);
    }
    /** Whole blocks of soil the surface builder lays at a column: none past the {@link #holdingSlope}, and
     *  otherwise at least one, with {@link #depth} deciding how many more. One dither serves both, so the edge
     *  of the bare ground and the edge of the deep ground are both ragged rather than level sets of a smooth
     *  field drawn across the hillside (R168). */
    public static int blocks(double slope,double temperature,double moisture,double uplift,long seed,int blockX,int blockZ) {
        double dither=Noise.value(seed^0x51C3A7D1L,blockX/7.0,0,blockZ/7.0);
        if(slope>=holdingSlope(temperature,moisture,uplift)*(1+.12*dither)) return 0;
        return Math.max(1,(int)Math.round(depth(slope,temperature,moisture,uplift)+.45*dither));
    }
    /** Gradient below the holding slope across which a mantle is stony where nothing roots it: the width of the
     *  fringe of coarse, thin soil between a grassed slope and a bare face, at no rooting at all. */
    private static final double STONY_BAND=.3;
    /** Whether the soil this column keeps is stony grit with a thin root mat rather than a grassed soil: the
     *  coarse dirt of a dry or cold hillside approaching the gradient where it fails. Where roots bind the ground
     *  the band closes, so a wet warm slope is grassed to the foot of its crag and a steppe's is not; that is
     *  R187's thin soil made visible, and it grades a hillside into its bare face rather than cutting to it. */
    public static boolean stony(double slope,double temperature,double moisture,double uplift,long seed,int blockX,int blockZ) {
        double hold=holdingSlope(temperature,moisture,uplift)*(1+.12*Noise.value(seed^0x51C3A7D1L,blockX/7.0,0,blockZ/7.0));
        if(slope>=hold) return false;
        double band=STONY_BAND*(1-rooting(temperature,moisture,uplift))*(1+.5*Noise.value(seed^0x3C6EF372L,blockX/5.0,0,blockZ/5.0));
        return slope>=hold-band;
    }
}
