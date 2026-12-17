package org.realisticworldgen.planet.atmosphere;

/**
 * One convective cell's rain for one sub-step, as the cell life cycle hands it to the ledger (ATMOSPHERE-DESIGN 2.8 item
 * 6, 2.9, tasks T12 and T16).
 *
 * <p>{@code (x, z)} is the cell's updraft centre in blocks; the ledger moves the rain shaft {@link CellShape#shaftOffset}
 * behind it along the motion {@code (ux, uz)}. {@code r} is the precipitation-core radius in blocks, {@code lobePhase} the
 * shape phase {@code phi} of 2.8 item 4 (the caller adds the slow rotation), and {@code volume} the raw water that reaches
 * the ground, {@code P·(1 − v)}, in ledger mm·block² (before the controller). The record never validates: the ledger
 * counts and books a stamp it cannot place (2.11, so no water silently disappears). A {@code round} stamp (the cyclone
 * rain profile, SV-13) has a plain circular footprint of the same area as the cell shape's edge ellipse (radius
 * {@code r sqrt(1.25)}, the cosine profile of {@link CellShape#profile}) with no lobes and no stretch, which costs one
 * square root and one cosine per model cell instead of six trigonometric calls.
 */
public record PrecipStamp(long cellId, int subStep, double x, double z, double r, double lobePhase, double ux, double uz,
                          double volume, boolean round) {
    /** A convective-cell stamp: the lobed, along-stretched {@link CellShape} footprint. */
    public PrecipStamp(long cellId, int subStep, double x, double z, double r, double lobePhase, double ux, double uz,
                       double volume) {
        this(cellId, subStep, x, z, r, lobePhase, ux, uz, volume, false);
    }
}
