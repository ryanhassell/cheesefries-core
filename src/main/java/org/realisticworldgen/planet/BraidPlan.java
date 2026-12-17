package org.realisticworldgen.planet;

import org.realisticworldgen.planet.riverform.BraidReach;
import org.realisticworldgen.planet.riverform.RiverPlanform;
import org.realisticworldgen.planet.riverform.RiverType;
import org.realisticworldgen.planet.riverform.RiverTypeLaw;
import org.realisticworldgen.planet.riverform.RiverTypeRuns;

/**
 * RIVER-TYPES-V2 RT-19: where the sampler braids. One half-envelope (blocks) per station, 17 per reach, 0 where the station is not
 * BRAIDED. It is the station TYPE (the classifier of 2.2 and its run pass) that decides, never {@code braidStrength}; the envelope is
 * {@code min(rho_b, 12) W / 2} with the room {@code rho} read from the valley floor ({@code F+ + F-}, so a bar can never stand off the
 * floor), capped at {@code WIDE_CAP} cells on a reach the build stamped wide ({@link RiverNetwork#braidCap}) and {@code NEAR_CAP} cells elsewhere (the reach scan's
 * completeness bound, {@link RiverNetwork#NEAR_CAP}).
 *
 * <p>Built lazily on the first braided column of a finished planet, from stored fields only: the same stem walk as
 * {@link RiverTypes#build} but without the heat and geyser fields (those are built from finished columns, and the sampler is what
 * builds columns, so a plan that read them would wait on itself). The only stations that can differ from the type store are therefore
 * geothermal ones, which the store types GEOTHERMAL and the plan may type BRAIDED.
 */
public final class BraidPlan {
    /** {@code rho_b = min(rho_k, 12)} (design 4.1a). */
    public static final double RHO_CAP = 12;
    /** The envelope never passes the floor: half the room (F+ + F-) is the most a half-envelope may be. */
    static final double FLOOR_MARGIN = 1.0;

    /** RT-25b. {@code rho_a = min(rho_k, 8)}: the anabranch envelope of an ANASTOMOSING station (2-3 arms round islands), and
     *  {@code rho_w = min(rho_k, 3)}: the mid-bar envelope of a WANDERING one (a main thread with occasional bars). */
    public static final double RHO_ARMS = 8, RHO_WANDER = 3;

    /** Half-envelope per station, {@code slot * 17 + k}. */
    public final float[] half;
    /** RT-25b. Half-envelope of the ANASTOMOSING stations (islands, 2-3 arms), same indexing; 0 elsewhere. */
    public final float[] armHalf;
    /** RT-25b. Half-envelope of the WANDERING stations (mid-channel bars), same indexing; 0 elsewhere. */
    public final float[] wanderHalf;
    /** The reach supply the braid index target rises with, per slot. */
    public final float[] phi;
    public final int reaches;
    private final boolean any, anyMulti;

    BraidPlan(float[] half, float[] phi) {
        this(half, new float[half.length], new float[half.length], phi);
    }

    BraidPlan(float[] half, float[] armHalf, float[] wanderHalf, float[] phi) {
        this.half = half;
        this.armHalf = armHalf;
        this.wanderHalf = wanderHalf;
        this.phi = phi;
        this.reaches = phi.length;
        boolean a = false, m = false;
        for (float h : half) if (h > 0) {a = true; break;}
        for (float h : armHalf) if (h > 0) {m = true; break;}
        if (!m) for (float h : wanderHalf) if (h > 0) {m = true; break;}
        this.any = a;
        this.anyMulti = m;
    }

    /** A plan with no braided station: every answer is the legacy one (the BEFORE of the pictures and tests). */
    public static BraidPlan none(int reaches) {
        return new BraidPlan(new float[reaches * RiverTypes.STATIONS], new float[reaches]);
    }

    public boolean any() {
        return any;
    }

    /** RT-25b. True when some station is ANASTOMOSING or WANDERING with an envelope (the multi-thread half of the plan). */
    public boolean anyMulti() {
        return anyMulti;
    }

    /** The cap on a half-envelope at {@code cell}: a wide-stamped reach may reach {@code WIDE_CAP}, any other only {@code NEAR_CAP}. */
    static double cap(PlanetModel model, int cell) {
        return model.rivers.braidCap(cell);
    }

    /** The half-envelope of a BRAIDED station: {@code min(rho_k, 12)} half-widths, where {@code rho_k = room / W_full}. */
    public static double halfEnvelope(double room, double halfWidth, double cap) {
        return halfEnvelope(room, halfWidth, cap, RHO_CAP);
    }

    /** {@link #halfEnvelope(double, double, double)} with the room multiple capped at {@code rhoCap} (RT-25b: {@link #RHO_ARMS}, {@link #RHO_WANDER}). */
    public static double halfEnvelope(double room, double halfWidth, double cap, double rhoCap) {
        double rhoK = room / Math.max(.5, 2 * halfWidth);
        double e = Math.min(rhoCap, rhoK) * halfWidth;
        e = Math.min(e, FLOOR_MARGIN * .5 * room);
        return Math.min(e, cap);
    }

    public static BraidPlan build(PlanetModel model) {
        RiverNetwork rivers = model.rivers;
        int n = rivers.reachCount();
        float[] half = new float[n * RiverTypes.STATIONS], arms = new float[n * RiverTypes.STATIONS], wander = new float[n * RiverTypes.STATIONS];
        float[] phi = new float[n];
        RiverPlanform rp = RiverPlanform.build(model);
        RiverTypeStations.walkWithoutHeat(model, rp, (stem, stemCells, arc, st) -> {
            RiverTypeLaw.Result[] res = RiverTypeRuns.classifyStem(st, arc);
            for (int j = 0; j < stemCells.length; j++) {
                int cell = stemCells[j], slot = rivers.reachSlot(cell);
                if (slot < 0 || rivers.waterfall(cell) != null) continue;
                double cap = Double.NaN;
                for (int k = 0; k <= 16; k++) {
                    int p = j == 0 ? k : 16 * j + k;
                    RiverType type = res[p].type();
                    if (type != RiverType.BRAIDED && type != RiverType.ANASTOMOSING && type != RiverType.WANDERING) continue;
                    // A cap can demand a lazy migrated curve. Only an actual multi-thread
                    // station needs it, and every such station of this reach shares it.
                    if (Double.isNaN(cap)) cap = cap(model, cell);
                    var in = st[p];
                    double hw = rivers.width(cell, k / 16.0, 0);
                    double rhoCap = type == RiverType.BRAIDED ? RHO_CAP : type == RiverType.ANASTOMOSING ? RHO_ARMS : RHO_WANDER;
                    double e = halfEnvelope(in.rho() * in.W(), hw, cap, rhoCap);
                    if (e < BraidReach.MIN_HALF) continue;
                    float[] into = type == RiverType.BRAIDED ? half : type == RiverType.ANASTOMOSING ? arms : wander;
                    into[slot * RiverTypes.STATIONS + k] = (float) e;
                    phi[slot] = (float) Math.max(phi[slot], in.phi());
                }
            }
        });
        return new BraidPlan(half, arms, wander, phi);
    }
}
