package org.realisticworldgen.planet;

/**
 * RIVER-TYPES-V2 RT-11a: the karst river stages of a planet, built once on first use and held beside it. The native cross sections
 * of every accepted transfer ({@link KarstRiverSections}) are rated by {@link KarstRiverStages} (the relative-conveyance response of
 * the river below a swallet), and the committed swallets and their water budget ({@link KarstSwallets}) are held with them. Nothing
 * here changes terrain, water or blocks: the surface consumers (RT-11b: the dry valley, the swallow-hole mouth, the resurgence
 * pool) read these stages; until they land the stages are evidence only.
 */
public final class KarstStages {
    /** The quantisation policy of the rating (the largest gap allowed between the target flow ratio and the one a full block of
     *  water realises), the value the phase-20 preview used. */
    public static final double MAX_QUANTIZED_RATIO_ERROR = .18;

    private final KarstSwallets swallets;
    private final KarstRiverSections sections;
    private final KarstRiverStages.Solution solution;

    public static KarstStages of(PlanetModel model) {
        return model.deriveOnce(KarstStages.class, () -> new KarstStages(model));
    }

    private KarstStages(PlanetModel model) {
        swallets = KarstSwallets.of(model);
        sections = KarstRiverSections.of(model);
        solution = KarstRiverStages.solve(sections.stageInputs(), MAX_QUANTIZED_RATIO_ERROR);
    }

    public KarstSwallets swallets() { return swallets; }
    public KarstRiverSections sections() { return sections; }
    public KarstRiverStages.Solution solution() { return solution; }
}
