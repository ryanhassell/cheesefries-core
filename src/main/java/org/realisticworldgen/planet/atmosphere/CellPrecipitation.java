package org.realisticworldgen.planet.atmosphere;

/**
 * Delivered precipitation of one model cell over one weather interval, from the precipitation ledger
 * (ATMOSPHERE-DESIGN 5.1, task T16).
 *
 * <p>{@code liquidMm} and {@code solidMm} are ledger mm of water (snow as its water equivalent). {@code complete} is false
 * when part of the interval has no ledger record: before the ledger began, after the newest deposited step, or in a slice
 * that is no longer retained; that part counts as dry. {@code timed} is true when every part of the interval took its
 * timing from the watched ring (per-step deposits split linearly inside a step); false when some part was spread
 * uniformly over its slice. The mass is exact either way: the slice (or the open slice's accumulator) is the authority
 * for how much fell, and the ring only says when.
 *
 * <p>Why not {@code planet.CellPrecipitation}: that record holds a total and a rain fraction (so liquid and solid are not
 * kept exactly) and throws on an out-of-range value, which the pure atmosphere package must not do. {@link #toPlanet()}
 * converts for the phase-3 consumers that take the old shape. Never throws: the compact constructor maps a non-finite
 * or negative amount to 0.
 */
public record CellPrecipitation(double liquidMm, double solidMm, boolean complete, boolean timed) {
    public CellPrecipitation {
        if (!(liquidMm >= 0) || Double.isInfinite(liquidMm)) liquidMm = 0;
        if (!(solidMm >= 0) || Double.isInfinite(solidMm)) solidMm = 0;
    }

    /** A dry interval with full ledger coverage. */
    public static final CellPrecipitation DRY = new CellPrecipitation(0, 0, true, true);

    /** Liquid plus solid, ledger mm. */
    public double totalMm() {
        return liquidMm + solidMm;
    }

    /** Liquid share of the total in [0, 1]; 0 for a dry interval (the canonical phase of {@code planet.CellPrecipitation}). */
    public double rainFraction() {
        double t = totalMm();
        return t > 0 ? AtmosMath.clamp(liquidMm / t, 0, 1) : 0;
    }

    /** The same water in the legacy shape (total and rain fraction). */
    public org.realisticworldgen.planet.CellPrecipitation toPlanet() {
        return new org.realisticworldgen.planet.CellPrecipitation(totalMm(), rainFraction());
    }
}
