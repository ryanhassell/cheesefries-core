package org.realisticworldgen.surf;

/** R379. The one thing the surf asks of the world it is drawn in: where the water is, how deep, and what it lies on.
 *
 *  The surf never reads a block to change it, and never asks the planet model for anything: it is a client-side overlay,
 *  so everything it knows it must be able to see from a loaded chunk. Keeping that behind an interface is what lets the
 *  same wave field be drawn offline over a coastline made of numbers (SurfPreviewMain) and in the game over one made of
 *  blocks, and be looked at side by side.
 *
 *  Coordinates are world block coordinates. Heights are block indices, not render heights: the water at y means the
 *  water block whose top face the surf is drawn a fraction above. */
public interface SurfSampler {
    /** Returned by {@link #waterTop} where there is no water, and by {@link #floorTop} where nothing is loaded. */
    int NONE=Integer.MIN_VALUE;
    /** The shore is loose grain the swash can wet and darken: sand, gravel, mud. */
    int SANDY=1;
    /** The shore is rock the wave breaks white against instead of running up. */
    int ROCKY=2;
    /** The water is roofed -- ice over it, a slab or a lily pad on it, a cave above it -- so no surf is drawn. */
    int COVERED=4;
    /** Nothing is loaded here. Treated as neither land nor sea, so an unloaded edge grows no false shoreline. */
    int UNLOADED=8;

    /** The topmost water block at this column, or {@link #NONE}. */
    int waterTop(int x,int z);
    /** The topmost solid block under the water (or the ground, on land), or {@link #NONE} when nothing is loaded. */
    int floorTop(int x,int z);
    /** {@link #SANDY}, {@link #ROCKY}, {@link #COVERED}, {@link #UNLOADED}, or'd together. */
    int flags(int x,int z);

    /** The top water block and the flags in one, WITHOUT sounding for the bed: {@code waterTop << 32 | flags}. What the
     *  open sea past the coast needs, and a fraction of the cost of {@link #floorTop} on deep water. */
    default long skim(int x,int z) {return (long)waterTop(x,z)<<32|(flags(x,z)&0xFFFFFFFFL);}

    /** The light in the air over this column's water, or over its ground where it has none: {@code sky << 4 | block},
     *  each 0 to 15, or {@code -1} where it cannot be read. The same light the game lights that water's top face with,
     *  so the sheet is lit as the water under it is and not by whatever block one of its corners happens to fall in. */
    default int light(int x,int z) {return 15<<4;}
}
