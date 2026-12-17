package org.realisticworldgen.planet.riverform;

/**
 * Per-reach planform parameters (design 5.1): the interface between {@code RiverPlanform} (planet, RR-2), {@code SyntheticAxis}
 * (tests) and {@code PlanformBends}. FROZEN at the RR-0 merge: nobody changes a field, its order or its unit; fill it through
 * {@link MeanderLaw}, {@link HydraulicLaw} and the pattern classifier and never re-implement a formula.
 *
 * @param reach  the reach id (index of the {@code RiverNetwork} reach); dimensionless
 * @param Kt     the planned sinuosity {@code K_t} (arc over axial length), smoothed along the stem; dimensionless, 1 or more
 * @param an     anabranching score in [0, 1]
 * @param wd     wandering score in [0, 1]
 * @param isl    island score in [0, 1]
 * @param label  the pattern label of {@link Label}
 * @param Wwet   the full WETTED width at mid reach, BLOCKS (W of the meander law)
 * @param B      the belt half width (centreline swing), BLOCKS, after every clamp ({@code MeanderLaw.belt})
 * @param intent whether the reach carries overlay bends at all ({@code MeanderLaw.intent}); false means the channel IS the axis
 * @param pins   bit set of {@code PIN_*}: the reasons E ramps to or is held at 0
 * @param room   the room beside the axis, BLOCKS ({@code MeanderLaw.room})
 * @param open   how open the floodplain is, in [0, 1] ({@code MeanderLaw.open}); 1 is an open lowland plain
 * @param floor  the valley floor half width F at mid reach, BLOCKS
 */
public record ReachParams(int reach, float Kt, float an, float wd, float isl, Label label, float Wwet, float B,
                          boolean intent, int pins, float room, float open, float floor) {
    /** Whole-reach pins (E = 0 for the whole reach): fall reach, near-fall cells, lake reach, plateau-carried reach, reach whose
     *  downstream cell is on another CUBE face. */
    public static final int PIN_FALL = 1, PIN_NEAR_FALL = 2, PIN_LAKE = 4, PIN_PLATEAU = 8, PIN_FACE_EDGE = 16;
    /** The union of the whole-reach pins. */
    public static final int PIN_WHOLE = PIN_FALL | PIN_NEAR_FALL | PIN_LAKE | PIN_PLATEAU | PIN_FACE_EDGE;
    /** Ramp pins (E ramps to 0 inside the reach, see {@code MeanderLaw.rampHead / rampRapid / rampEnd}): the reach starts a stem,
     *  holds a rapid window, ends at the sea or a terminal sink, or has a tributary pin (4.7). */
    public static final int PIN_STEM_HEAD = 32, PIN_RAPID = 64, PIN_TERMINAL = 128, PIN_TRIBUTARY = 256;

    public ReachParams {
        if (label == null) throw new IllegalArgumentException("label");
        if (!(open >= 0 && open <= 1)) throw new IllegalArgumentException("open must be in [0, 1]");
        if (!(Kt >= 1)) throw new IllegalArgumentException("Kt must be at least 1");
    }

    /** Whether E is 0 over the whole reach (a whole-reach pin or no intent). */
    public boolean pinnedWhole() {
        return !intent || MeanderLaw.pinned(pins);
    }
}
