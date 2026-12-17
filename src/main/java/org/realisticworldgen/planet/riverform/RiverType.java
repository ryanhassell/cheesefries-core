package org.realisticworldgen.planet.riverform;

/**
 * The river-type catalogue of RIVER-TYPES-V2 section 2.1: T1 to T27, in the design's own numbering. The ordinal is
 * {@code T - 1} and is stored by later cards, so this enum is FROZEN once RT-0 merges: APPEND ONLY, never reorder or remove.
 * The RR {@link Label} enum is a different, frozen enum and is not touched.
 *
 * <p>{@code form} is true for a distinct FORM (a shape in blocks the player can tell apart). Only T4 plane-bed is a variant
 * (a spacing variant of T5). T6 sand-bed counts as a form only once its ripples land (RT-8): use {@link #countsAsForm}.
 * {@code classified} is false for entries the classifier never returns. {@link #EPHEMERAL} is retired and keeps only its reserved ordinal.
 * {@link #FROZEN} and {@link #BEAVER_MEADOW} are modifier bits ({@link #MOD_FROZEN}, {@link #MOD_BEAVER}) on top of a classified type;
 * {@link #NATURAL_BRIDGE} is set by RT-24 from the overlay geometry.
 */
public enum RiverType {
    GORGE(1, true, true), CASCADE(2, true, true), STEP_POOL(3, true, true), PLANE_BED(4, false, true), RIFFLE_POOL(5, true, true),
    SAND_BED(6, true, true), WANDERING(7, true, true), BRAIDED(8, true, true), MEANDERING(9, true, true),
    CONFINED_MEANDER(10, true, true), ANASTOMOSING(11, true, true), TERRACED(12, true, true),
    /** Retired dry-riverbed feature. Its ordinal remains reserved for compatibility. */
    EPHEMERAL(13, false, false),
    KARST_SINK(14, true, true), TUFA(15, true, true), GEOTHERMAL(16, true, true), FROZEN(17, true, false),
    LAKE_CHAIN(18, true, true), FALL_STAIRS(19, true, true), DELTA(20, true, true), ESTUARY(21, true, true),
    BEAVER_MEADOW(22, true, false), SPRING_CREEK(23, true, true), HANGING_FALLS(24, true, true), UNDERFIT(25, true, true),
    LAVA_FLOW(26, true, true), NATURAL_BRIDGE(27, true, false);

    /** Modifier bits (an overlay on any type; separate from the type). */
    public static final int MOD_FROZEN = 1, MOD_AUFEIS = 2, MOD_BEAVER = 4, MOD_NATURAL_BRIDGE = 8,
            /** CONFINED_MEANDER variant: hard rock and 20 m of relief (goosenecks). */
            MOD_ENTRENCHED = 16,
            /** GORGE variant: the slot canyon (arid and small). */
            MOD_SLOT = 32;

    /** The design's number, 1 to 27. */
    public final int t;
    /** A distinct form (false for T4 plane-bed). */
    public final boolean form;
    /** True when {@link RiverTypeLaw#classify} can return it. */
    public final boolean classified;

    RiverType(int t, boolean form, boolean classified) {
        this.t = t;
        this.form = form;
        this.classified = classified;
    }

    /** Whether this type counts toward the variety bar: T4 never; T6 only after its ripples land (RT-8). */
    public boolean countsAsForm(boolean sandRipplesLanded) {
        return form && (this != SAND_BED || sandRipplesLanded);
    }

    /** The bed forms of the run pass (2.2a): their minimum run is {@code max(32 blocks, 6 W)}. Types the design lists nowhere
     *  (EPHEMERAL, GEOTHERMAL, TERRACED, NATURAL_BRIDGE, and the modifier-only entries) are treated as bed forms. */
    public boolean planform() {
        return this == MEANDERING || this == CONFINED_MEANDER || this == WANDERING || this == BRAIDED || this == ANASTOMOSING
                || this == UNDERFIT;
    }

    /** The site forms of the run pass: exempt from any minimum run. */
    public boolean site() {
        return this == FALL_STAIRS || this == HANGING_FALLS || this == KARST_SINK || this == LAKE_CHAIN || this == DELTA
                || this == ESTUARY || this == SPRING_CREEK || this == LAVA_FLOW;
    }

    /** The water-colour classes of 2.1 (an overlay via river biomes with their own {@code water_color}). They are palette
     *  variants and never count as a form. {@code VANILLA} is the unchanged vanilla {@code river} water. */
    public enum WaterClass {
        VANILLA, MUDDY, CLEAR, BLACK, MILKY, TURQUOISE;

        /** Water classes never count toward a type bar. */
        public boolean form() {
            return false;
        }
    }
}
