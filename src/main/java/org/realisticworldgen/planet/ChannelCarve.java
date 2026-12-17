package org.realisticworldgen.planet;

/** R168: the shape of the envelope the generator holds clear of the cave carvers around a river or a lake.
 *
 *  The generator protects the ground a water body stands in, because a vanilla carver that opens a channel bed
 *  or a bank drains the river through the hole. That protection used to be a constant: a fixed 2.5 channel
 *  widths out from the centreline, a fixed twelve blocks below the bed and a fixed three above the water. A
 *  constant radius around a curve is a tube, and what a player standing in a cave sees at its boundary is a
 *  smooth cylindrical wall running the length of the valley with every cave mouth on it sheared off along the
 *  same surface — an envelope that reads as the arithmetic that produced it rather than as rock.
 *
 *  So the envelope is a noise field instead of a number. The radius wanders along the reach at a few tens of
 *  metres and is ragged at a few metres, and it varies with DEPTH as well, so the cross section is a lopsided
 *  irregular shape rather than a circle and the whole thing is a knobbly sleeve rather than a pipe. Caves now
 *  break off at different distances at different heights, which is what a cave running into resistant,
 *  water-logged valley fill actually does.
 *
 *  Every term ADDS. The minimum of the field is exactly the constant it replaced, so the protected volume is a
 *  superset of the old one and no column that used to be shielded has stopped being shielded: the containment
 *  guarantee is stronger than before, not traded away for the shape. And every term is a smooth value-noise
 *  sum, so the boundary is continuous and cannot print a facet. */
public final class ChannelCarve {
    private ChannelCarve() {}
    /** Guaranteed protection, in channel widths from the centreline: the wetted core, the containment bank and
     *  the levee behind it. This is the old constant and it is the FLOOR of the field, never the value. */
    public static final double CORE=2.5;
    /** How much further the envelope can swell, in channel widths. */
    public static final double SWELL=1.6;
    /** Guaranteed blocks of bed protected below the model's ground, and the extra the field can add. */
    public static final int FLOOR=12,FLOOR_SWELL=13;
    /** Guaranteed blocks protected above the water surface, and the extra the field can add. */
    public static final int ROOF=3,ROOF_SWELL=6;
    /** Wavelengths in blocks: one that wanders along a reach, one that frays the boundary at cave scale. The
     *  vertical wavelengths are shorter than the horizontal ones on purpose — a sleeve whose radius changed
     *  only as slowly with depth as it does along the valley would still read as a tube in cross section. */
    private static final double LONG=53,LONG_Y=29,SHORT=13,SHORT_Y=8;
    /** Zero to one, the irregular field the three envelope dimensions are all driven from. */
    private static double field(long seed,double x,double y,double z) {
        double coarse=Noise.value(Noise.mix(seed^0x3C1A9D2B7E5F0113L),x/LONG,y/LONG_Y,z/LONG);
        double fine=Noise.value(Noise.mix(seed^0x51E2B7C46A9D3F85L),x/SHORT,y/SHORT_Y,z/SHORT);
        return Noise.clamp(.5+.5*(.66*coarse+.34*fine),0,1);
    }
    /** How far out the envelope reaches at this block, in channel widths. Never below {@link #CORE}. */
    public static double reach(long seed,double x,double y,double z) {
        return CORE+SWELL*field(seed,x,y,z);
    }
    /** Blocks of bed held below the ground under this column. Never below {@link #FLOOR}. */
    public static int floorDrop(long seed,double x,double z) {
        return FLOOR+(int)(FLOOR_SWELL*field(seed^0x6D2A31B9F0C74E15L,x,0,z));
    }
    /** Blocks of rock held above the water over this column. Never below {@link #ROOF}. */
    public static int roofRise(long seed,double x,double z) {
        return ROOF+(int)(ROOF_SWELL*field(seed^0x1B9C5E73A2D4086FL,x,0,z));
    }
}
