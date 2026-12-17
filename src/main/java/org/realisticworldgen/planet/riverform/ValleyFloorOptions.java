package org.realisticworldgen.planet.riverform;

/**
 * The three LOOK knobs of the valley-floor law (design RIVER-TYPES-V2 3.2), as a pure value. {@code R_LV}, {@code DEP_MIN} and
 * {@code S_C20} are PHYSICS constants and are deliberately NOT here: a look setting must never be able to make room that the erosion
 * did not. None of the three knobs can make room on low ground either: {@code hRef} only prices a metre of bank, {@code eMax} only
 * stops the walk at a wall, and {@code lfCap} is a safety cap whose binding is counted (stop reason CAP; the census bar is 5 %).
 *
 * <p>Units: {@code hRef} and {@code eMax} in METRES, {@code lfCap} in BLOCKS (one block is one metre).
 *
 * @param hRef  bank height used to price the walk budget: {@code V = Lmax * hRef} (default 6 m)
 * @param eMax  a bank taller than this stays a wall, the walk stops (default 25 m)
 * @param lfCap absolute safety cap on a floor's half width from the reach line (default 384 blocks)
 */
public record ValleyFloorOptions(double hRef, double eMax, double lfCap) {
    /** Production default of {@code hRef}, metres. */
    public static final double H_REF = 6;
    /** Production default of {@code eMax}, metres. */
    public static final double E_MAX = 25;
    /** Production default of {@code lfCap}, blocks. */
    public static final double LF_CAP = 384;

    /** The production knobs. */
    public static final ValleyFloorOptions DEFAULT = new ValleyFloorOptions(H_REF, E_MAX, LF_CAP);

    public ValleyFloorOptions {
        if (!(hRef > 0) || Double.isInfinite(hRef)) throw new IllegalArgumentException("hRef must be finite and > 0: " + hRef);
        if (!(eMax > 0) || Double.isInfinite(eMax)) throw new IllegalArgumentException("eMax must be finite and > 0: " + eMax);
        if (!(lfCap > 0) || Double.isInfinite(lfCap)) throw new IllegalArgumentException("lfCap must be finite and > 0: " + lfCap);
    }

    public ValleyFloorOptions withHRef(double metres) {
        return new ValleyFloorOptions(metres, eMax, lfCap);
    }

    public ValleyFloorOptions withEMax(double metres) {
        return new ValleyFloorOptions(hRef, metres, lfCap);
    }

    public ValleyFloorOptions withLfCap(double blocks) {
        return new ValleyFloorOptions(hRef, eMax, blocks);
    }
}
