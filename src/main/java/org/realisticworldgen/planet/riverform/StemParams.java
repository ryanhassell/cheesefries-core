package org.realisticworldgen.planet.riverform;

/**
 * Per-stem planform parameters (design 5.1): the reaches of one stem, from its head to its mouth, and the hashed draws that
 * seed every per-bend decision. FROZEN at the RR-0 merge. Build one with {@link #of}, which makes every draw through
 * {@link MeanderLaw}; the per-bend skew and flatness are then closed forms ({@link MeanderLaw#skew}, {@link MeanderLaw#flatness})
 * of {@code seed}, so bends can be built in any order.
 *
 * @param stem     the stem id; dimensionless
 * @param seed     the stem's hash seed: every per-stem and per-bend draw is {@code RiverMath.unit(seed, ...)}
 * @param reaches  the reach ids of the stem in downstream order (head first); the array is owned by the record
 * @param Js       the stem's base skew draw in [-.04, .04], dimensionless ({@link MeanderLaw#stemSkew})
 * @param phi1     phase of the 5.3 Theta-period drift term, radians in [0, 2 pi)
 * @param phi2     phase of the 8.9 Theta-period drift term, radians
 * @param phi3     phase of the 3.7 ell0-period lattice-density term, radians
 * @param phi4     phase of the 6.1 ell0-period lattice-density term, radians
 * @param rhoUnit  the stem's radius-jitter draw in [0, 1) ({@link MeanderLaw#stemRhoUnit})
 * @param endKind  how the stem ends
 */
public record StemParams(int stem, long seed, int[] reaches, float Js, float phi1, float phi2, float phi3, float phi4,
                         float rhoUnit, EndKind endKind) {
    /** How a stem ends: the envelope ramps to 0 over the last {@code ell} of a {@link #MARINE} or {@link #SINK} end. */
    public enum EndKind {
        /** Joins a larger stem (a tributary: the join is handled by the confluence pass). */
        CONFLUENCE,
        /** Reaches the sea (the delta and estuary flare keep their geometry). */
        MARINE,
        /** Ends in a lake or an inland sink. */
        SINK,
        /** Leaves the world or crosses to another cube face. */
        EDGE
    }

    public StemParams {
        if (reaches == null || reaches.length == 0) throw new IllegalArgumentException("a stem has at least one reach");
        if (endKind == null) throw new IllegalArgumentException("endKind");
        reaches = reaches.clone();
    }

    /** Makes the draws of a stem through {@link MeanderLaw}; {@code seed} should mix the world seed and the stem id. */
    public static StemParams of(int stem, long seed, int[] reaches, EndKind endKind) {
        return new StemParams(stem, seed, reaches, (float) MeanderLaw.stemSkew(seed),
                (float) MeanderLaw.stemPhase(seed, 1), (float) MeanderLaw.stemPhase(seed, 2),
                (float) MeanderLaw.stemPhase(seed, 3), (float) MeanderLaw.stemPhase(seed, 4),
                (float) MeanderLaw.stemRhoUnit(seed), endKind);
    }

    @Override
    public int[] reaches() {
        return reaches.clone();
    }
}
