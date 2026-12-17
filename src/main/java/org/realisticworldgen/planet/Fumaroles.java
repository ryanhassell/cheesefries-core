package org.realisticworldgen.planet;

/** Where a sulfur crust is possible: hydrothermal ground with something underneath it to vent.
 *
 *  Sulfur is not a rock and not a sediment, and making it either would have been the wrong shape. It is not
 *  weathered from a parent, it is not transported and sorted, and it does not tile a region — it is a vapour
 *  deposit, a crust a few metres across that grows where hot gas reaches the air and condenses. So it is an
 *  ACCENT: a rare surface overprint on a province, not a province of its own, and adding it costs the
 *  Province and Sediment enums nothing.
 *
 *  Two conditions, and the class only owns one of them. This class answers "is the GROUND hydrothermal
 *  here" — volcanic or cinnabar rock, air not frozen, inside a vent field. The other condition is that
 *  there is actually a void below for the gas to have come up through, and this model does not contain one:
 *  the caves in this mod are vanilla's noise caves and carvers, not a modelled system, so there is nothing
 *  here to ask. That half is answered in the surface builder against the blocks that exist by then, which
 *  is the honest place to ask it — the chunk's own voids, rather than a guess about where they might be.
 *
 *  The vent field is two scales because one produces the wrong picture. The district scale decides which
 *  volcanoes are venting at all — most are not — and the pocket scale breaks that district into separate
 *  crusts tens of metres across, so the result is patches around vents rather than a yellow wash over a
 *  whole mountain.
 */
public final class Fumaroles {
    /** District width in coarse cells, and the bar it must clear. */
    private static final double DISTRICT_CELLS=3.0,DISTRICT_BAR=.45;
    /** Pocket width in BLOCKS, and its bar. Sized in metres: a fumarole crust is the same size on every preset. */
    private static final double POCKET_BLOCKS=37,POCKET_BAR=.62;
    /** Below this the ground is frozen and the vapour rimes as ice rather than crusting as sulfur. */
    private static final double FROZEN=-.2;
    private final PlanetGrid grid;
    private final Geology geology;
    private final long seed;
    Fumaroles(long seed,PlanetGrid grid,Geology geology) {this.seed=seed;this.grid=grid;this.geology=geology;}
    /** Whether a sulfur crust belongs on this column IF something is venting under it. The caller supplies
     *  the temperature it already sampled rather than this re-deriving it. */
    public boolean hydrothermalSurface(double blockX,double blockZ,double temperature) {
        if(temperature<FROZEN) return false;
        var rock=geology.at(blockX,blockZ);
        if(rock!=Geology.Province.VOLCANIC&&rock!=Geology.Province.CINNABAR) return false;
        var p=grid.facePoint(blockX,blockZ);
        double cells=grid.n*.5;
        if(district(p.face(),p.u(),p.v())<DISTRICT_BAR) return false;
        return PlanetModel.fieldNoise(grid.config,seed^0x2C9E38A1L,p.face(),p.u(),p.v(),
                cells*grid.config.cellWidth()/POCKET_BLOCKS)>POCKET_BAR;
    }
    /** The district field: which heat sources are venting at all. {@link #hydrothermalSurface} holds it against its
     *  district bar; R205's sulfur flats read the same field ({@link SulfurFlats}), so a basin vents where the country
     *  round it does. */
    public double district(int face,double u,double v) {
        return PlanetModel.fieldNoise(grid.config,seed^0x5F1B70C4L,face,u,v,grid.n*.5/DISTRICT_CELLS);
    }
    /** How far below the surface a vent may still count as the cave that fed it, in blocks. A crust sits over
     *  a shallow system, but "shallow" here has to reach the noise caves, whose roofs on this generator are
     *  far deeper than thirty blocks: at a reach of 28 the first in-game run found a void under NONE of 1403
     *  candidate columns and placed no crust at all. The caves here are vanilla's, and they sit in vanilla's
     *  band while this generator's volcanic ground stands well above it, so the reach has to cross that gap.
     *  Ninety-six metres is still a shallow system for hydrothermal plumbing, which runs to kilometres. */
    public static final int VENT_REACH=96;
    /** The margin above the waterline that the swash can reach: the berm of {@link Shores}. Inside it the surface
     *  builder lays beach sediment wherever the biome there is a shore (R227), and a crust never sits in it — it
     *  would be a yellow patch in the middle of a beach. */
    public static final int SHORE_MARGIN=4;
    /** Dry land clear of the shore margin: the only ground either a sediment cover or a crust may skip. */
    public static boolean dryGround(int seaLevel,double height,double water) {
        return !Double.isFinite(water)&&height>seaLevel+SHORE_MARGIN;
    }
}
