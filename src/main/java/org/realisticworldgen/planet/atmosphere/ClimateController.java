package org.realisticworldgen.planet.atmosphere;

import org.realisticworldgen.planet.Year;

import java.util.Objects;

/**
 * The climate controller (ATMOSPHERE-DESIGN 2.10, task T17, revision 1): one deficit store {@code D} per atmos cell whose
 * log-multiplier {@code lnK} scales how much water each event delivers, and nothing else. It never touches births,
 * thresholds, drizzle, phase or any sampled quantity other than the delivered rate, so frequency, timing and form stay
 * with the physics. {@code lnK} is read only by the deposition of T16 (through {@link #k}) and by the readout.
 *
 * <p>Per step, {@link #computeLnK} derives {@code lnK = clamp(lnK0 + box3x3(D / pAnn) / G, ln(1/3), ln 5)} for every
 * atmos cell, then {@link #afterDeposit} books {@code D += pAnn·span/Year.TICKS − delivered} for every cell not excluded,
 * skipping a cell whose {@code lnK} sits at a bound while the increment would push it further (anti-windup).
 *
 * <p>Pure: imports only {@code java.*} and the planet package. Nothing throws on a numeric value: a non-finite input is
 * replaced by zero and counted in the return value. Array sizes that disagree with the grid are a caller bug and are
 * refused with an {@link IllegalArgumentException}. Transcendental calls use {@link StrictMath}.
 */
public final class ClimateController {
    /** Relaxation time of the controller in climate years: the deficit law's time constant (2.10, CAL). */
    public static final double G_YEARS = 1.0;
    /** Lower bound of {@code lnK}: a multiplier of one third. */
    public static final double LN_MIN = StrictMath.log(1.0 / 3.0);
    /**
     * Upper bound of {@code lnK}: a multiplier of five. Raised from three (ln 3) by T29k, Fallback B: with the water
     * amount of T29b1 the raw rain still fell short on the large planet (MEDIUM land 0.69 of target, MARITIME 0.42,
     * MOUNTAIN_LEE 0.25), and the controller sat at the old bound in about 29 percent of the cells, so it could not
     * deliver the missing water. The lower bound is unchanged.
     */
    public static final double LN_MAX = StrictMath.log(5.0);

    private ClimateController() {}

    /**
     * Derives {@code lnK} of every atmos cell from the deficit store and writes it to {@code s.lnK}:
     * {@code clamp(lnK0 + box3x3(D / pAnn) / G, LN_MIN, LN_MAX)}, where {@code lnK0} is {@link AtmosCalibration#lnK0} of
     * the cell, the 3 x 3 box is the mean over the cell and its existing neighbours ({@code topo} decides which exist
     * and whether they wrap), and a cell with {@code pAnn <= 0} has a zero ratio.
     *
     * @return how many non-finite inputs or intermediate values were replaced by zero
     */
    public static int computeLnK(AtmosState s, AtmosStatics st, AtmosTopology topo) {
        Objects.requireNonNull(s, "state");
        Objects.requireNonNull(st, "statics");
        Objects.requireNonNull(topo, "topology");
        int n = s.count();
        if (st.count() != n || topo.grid().count() != n) {
            throw new IllegalArgumentException("controller state, statics and topology are laid over different grids");
        }
        int replaced = 0;
        double[] ratio = new double[n];
        for (int i = 0; i < n; i++) {
            double d = s.deficit[i];
            if (!Double.isFinite(d)) {
                d = 0;
                replaced++;
            }
            double pAnn = st.pAnn(i);
            double r = pAnn > 0 ? d / pAnn : 0;
            if (!Double.isFinite(r)) {
                r = 0;
                replaced++;
            }
            ratio[i] = r;
        }
        double[] box = new double[n];
        box3x3(ratio, box, topo, null);
        for (int i = 0; i < n; i++) {
            double base = AtmosCalibration.lnK0(st.moisture(i), st.tModel(i), st.dOcean(i), st.hMeanY(i),
                    Math.abs(st.latC(i)));
            if (!Double.isFinite(base)) {
                base = 0;
                replaced++;
            }
            double v = base + box[i] / G_YEARS;
            if (!Double.isFinite(v)) {
                v = 0;
                replaced++;
            }
            s.lnK[i] = (float) AtmosMath.clamp(v, LN_MIN, LN_MAX);
        }
        return replaced;
    }

    /**
     * Books this step's deposit against the deficit store: for every atmos cell not in {@code excluded},
     * {@code inc = pAnn·span/Year.TICKS − deliveredMm[i]}, skipped when {@code s.lnK[i]} is at {@link #LN_MAX} and
     * {@code inc > 0}, or at {@link #LN_MIN} and {@code inc < 0} (anti-windup); otherwise {@code D += inc}. The
     * {@code lnK} read here is the one {@link #computeLnK} wrote for this step.
     *
     * @param deliveredMm natural deposits the atmosphere delivered into each cell this step, ledger mm (area mean)
     * @param excluded    cells inside an active perturbation footprint (or within a day after it); {@code null} for none
     * @param span        ticks the step covers
     * @return how many non-finite inputs or stored values were replaced by zero
     */
    public static int afterDeposit(AtmosState s, AtmosStatics st, double[] deliveredMm, boolean[] excluded, int span) {
        Objects.requireNonNull(s, "state");
        Objects.requireNonNull(st, "statics");
        int n = s.count();
        if (st.count() != n) throw new IllegalArgumentException("controller state and statics are laid over different grids");
        if (deliveredMm == null || deliveredMm.length != n) {
            throw new IllegalArgumentException("delivered deposits must have one value per atmos cell");
        }
        if (excluded != null && excluded.length != n) {
            throw new IllegalArgumentException("excluded flags must have one value per atmos cell");
        }
        final float lnMax = (float) LN_MAX, lnMin = (float) LN_MIN;
        int replaced = 0;
        for (int i = 0; i < n; i++) {
            if (excluded != null && excluded[i]) continue;
            double target = st.pAnn(i) * span / (double) Year.TICKS;
            double delivered = deliveredMm[i];
            if (!Double.isFinite(delivered)) {
                delivered = 0;
                replaced++;
            }
            double inc = target - delivered;
            float lnK = s.lnK[i];
            if (inc > 0 && lnK >= lnMax) continue;
            if (inc < 0 && lnK <= lnMin) continue;
            double d = s.deficit[i];
            if (!Double.isFinite(d)) {
                d = 0;
                replaced++;
            }
            float next = (float) (d + inc);
            if (!Float.isFinite(next)) {
                next = (float) d;
                replaced++;
            }
            s.deficit[i] = next;
        }
        return replaced;
    }

    /** The deposit multiplier of a log-multiplier: {@code exp(lnK)}, computed with {@link StrictMath}. */
    public static double k(double lnK) {
        return StrictMath.exp(lnK);
    }

    /**
     * The 3 x 3 box mean of {@code field} into {@code out}, one value per cell, computed in index order into the caller's
     * array. A cell's box is the mean over the cell and its existing neighbours; a BOUNDED edge averages only the
     * neighbours on the map and a WRAPPED one wraps through {@code topo}. {@code order}, when given, is the order in
     * which cells are visited; the result must not depend on it (tested), so {@code null} means index order.
     */
    static void box3x3(double[] field, double[] out, AtmosTopology topo, int[] order) {
        AtmosGrid g = topo.grid();
        int n = field.length;
        for (int j = 0; j < n; j++) {
            int i = order == null ? j : order[j];
            int x = g.x(i), z = g.z(i);
            double sum = 0;
            int present = 0;
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    int k = topo.cellOrMinusOne(x + dx, z + dz);
                    if (k < 0) continue;
                    sum += field[k];
                    present++;
                }
            }
            out[i] = present > 0 ? sum / present : field[i];
        }
    }
}
