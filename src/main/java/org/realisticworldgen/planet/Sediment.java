package org.realisticworldgen.planet;

/** Sediment grades. Cells are classified in {@link SedimentTransport}, from the dominant deposited grain
 *  plus provenance and the littoral sorting rule — not from a standalone predicate here. An earlier
 *  unreferenced classify() lived in this class and read like the real thing, which cost a wrong diagnosis;
 *  keep the classification in one place, next to the transport state it depends on. */
public enum Sediment {
    GRAVEL, SAND, SILT, CLAY, ORGANIC, VOLCANIC, CARBONATE, ABYSSAL,
    /** What a basin leaves behind when its water evaporates instead of draining: a playa or salt flat. New
     *  values go on the END, because the ordinal is what a saved planet stores for every cell. */
    EVAPORITE
}
