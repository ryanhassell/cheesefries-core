package org.realisticworldgen.planet;

/** RIVER-GOLD 6.3: where a river lays its gold down, as nine named TRAP terms at a column, each 0..1. The adapter between the
 *  placer rule ({@link PlacerGold}) and whatever describes the river: today the traced network ({@link NetworkPlacerTraps}), later
 *  the planform ({@code PlanformPlacerTraps}, RG-13), swapped by one line in {@link #of}. Pure in (model, x, z, sample); no read
 *  touches a neighbouring chunk. */
public interface PlacerTraps {
    /** The trap terms at a column and the reach facts the rule also reads.
     *  {@code reach} is the governing reach's cell, {@code t} its parameter, {@code bend} negative toward the inside of a bend.
     *  {@code bar} the point bar, {@code lee} behind a boulder, {@code plunge} the pool below a fall, {@code runout} below a rapid,
     *  {@code braid} a braid-bar lag, {@code rapidGravel} between a rapid's boulders, {@code riffleTail} where a riffle shoals into
     *  its pool. */
    record Site(int reach,double t,double bend,double gradient,double grain,double poolRiffle,double shelter,double slack,
                double bar,double lee,double plunge,double runout,double braid,double rapidGravel,double riffleTail) {}

    /** The trap terms at a column, each 0..1, or null where no channel governs it. Pure in (model, x, z, sample). */
    Site at(int x,int z,PlanetModel.Sample s);

    /** The adapter in force. RG-13 swaps its sources here, one line each, in the bump commit that ships the matching world feature. */
    static PlacerTraps of(PlanetModel m) {return new NetworkPlacerTraps(m);}
}
