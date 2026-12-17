package org.realisticworldgen.planet.atmosphere;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * The atmosphere's water budget (ATMOSPHERE-DESIGN 2.11, task T10): every source, sink, transfer, fixer correction and the
 * controller source of one step, accumulated in {@code double}, and the closure error of the step.
 *
 * <p>All amounts are volumes in ledger millimetres times square blocks (mm·block²): a depth in mm over an atmos cell is
 * booked as {@code depth · cellArea}. The closure of 2.11 is
 *
 * <pre>
 * end store + delivered deposits = start store + sources + controller source
 *   store      = Σ_i A_i (Q + C + H)_i + Σ_cells M          (measured by the caller, from the stored values)
 *   delivered  = raw deposits + controller source           (raw: what left the atmosphere; T16 books the controller)
 *   sources    = ocean evaporation + land ET + nudge + exchange (zero-sum) + boundary flux + fixer residual + rounding
 *                + sanitized
 * </pre>
 *
 * <p>Transport and the fixer (2.3): semi-Lagrangian advection does not conserve water, and the fixer scales each water
 * field so its total after advection equals {@code pre-total + boundary flux} (WRAPPED: the flux is zero). So advection
 * plus fixer is booked as the {@link Term#BOUNDARY_FLUX}; the fixer's own scaling, {@code target − post-advection total},
 * is {@link Term#FIXER_CORRECTION}, reported beside it (the fixer's relative correction, 2.3) and not counted twice; what
 * the fixer could not deliver (float32 storage of the scaled field, or a target it cannot reach) is the measured
 * {@link Term#FIXER_RESIDUAL}. {@link Term#ROUNDING} is the change made by storing the column physics' {@code double}
 * results as {@code float32}, measured cell by cell. Neither residual is a fudge: both are measured from the values, and
 * every physical term is computed independently of the stores, so a missing or double-booked transfer shows in
 * {@link #closureError()}.
 *
 * <p>Transfers (condensation, virga, cloud evaporation and the like) move water between {@code Q}, {@code C}, {@code H}
 * and the cells' {@code M}; they do not change the store and are kept for the readout and the soak only. The soil bucket
 * {@code W} has its own small budget ({@link #soilClosureError()}): delivered rain in, ET and runoff out (2.5, 2.11).
 *
 * <p>Pure, never throws on a numeric value: a non-finite booking is still added (so the closure shows it) and counted in
 * {@link #invalidBookings()}. Not thread-safe; one budget per stepper.
 */
public final class WaterBudget {
    /** How a term enters the closure. */
    public enum Kind {
        /** Adds water to the atmosphere (signed: a negative nudge removes it). */
        SOURCE,
        /** Raw precipitation leaving the atmosphere for the ground (before the controller). */
        SINK,
        /** The controller source {@code Σ (K − 1)·raw} (2.9, 2.10), filled by T16. */
        CONTROLLER,
        /** Moves water inside the atmosphere; not in the closure. */
        TRANSFER,
        /** Reported beside the closure, not in it. */
        REPORTED,
        /** The soil bucket's own budget. */
        SOIL
    }

    /** Every booked quantity. */
    public enum Term {
        OCEAN_EVAPORATION(Kind.SOURCE),
        LAND_ET(Kind.SOURCE),
        /** Vapour relaxation {@code N = (Qclim − Q)·span/τ_Q}, signed (2.5). The soak reports {@code Σ|N| / ΣP}. */
        NUDGE(Kind.SOURCE),
        /**
         * The large-scale moisture exchange (T29f, {@link AtmosColumn#exchange}): vapour leaving sinking air and entering
         * rising air, booked per cell as one signed term. Closed: its step sum is zero up to {@code double} rounding (the
         * gains are scaled to the losses), so it moves water and creates none; it is a source in the closure only so that a
         * rounding difference cannot hide.
         */
        EXCHANGE(Kind.SOURCE),
        /** Net inflow across a BOUNDED edge during advection (2.3); zero on a WRAPPED map. */
        BOUNDARY_FLUX(Kind.SOURCE),
        /** Stored total after the fixer minus its target (float32 storage, unreachable targets), measured. */
        FIXER_RESIDUAL(Kind.SOURCE),
        /** Float32 storage of the column physics' results, measured cell by cell. */
        ROUNDING(Kind.SOURCE),
        /** Water added or removed when the column physics replaced an invalid stored value (counted, never silent). */
        SANITIZED(Kind.SOURCE),
        /** Commanded water (T18 perturbations), if a perturbation adds or removes any. */
        PERTURBATION(Kind.SOURCE),
        /** Ground stratiform precipitation {@code Pls − virga} (2.6). */
        STRATIFORM_DEPOSIT(Kind.SINK),
        /** Ground drizzle {@code Pdz − edz} (2.6). */
        DRIZZLE_DEPOSIT(Kind.SINK),
        /** Convective cell stamps {@code P·(1 − v)} (2.8, T12). */
        CELL_DEPOSIT(Kind.SINK),
        /** {@code Σ (K_m − 1)·raw_m·A_m}, signed (T16). */
        CONTROLLER_SOURCE(Kind.CONTROLLER),
        /** Vapour to cloud ({@code Cond}, including the share that goes to {@code H}). */
        CONDENSATION(Kind.TRANSFER),
        /** The part of the condensate that goes to high cloud when {@code Ta < −10}. */
        ICE_TO_HIGH(Kind.TRANSFER),
        /** Stratiform rain evaporating under the cloud, back to vapour. */
        VIRGA(Kind.TRANSFER),
        /** Drizzle drops evaporating in dry air, back to vapour. */
        DRIZZLE_EVAPORATION(Kind.TRANSFER),
        /** Cloud dissolving in sinking air ({@code Ec}). */
        CLOUD_EVAPORATION(Kind.TRANSFER),
        /** High cloud sublimating ({@code H·span/6,000}). */
        HIGH_DECAY(Kind.TRANSFER),
        /** Vapour drawn into convective cells (T12). */
        CELL_INFLOW(Kind.TRANSFER),
        /** Cell rain evaporating under the core (T12). */
        CELL_VIRGA(Kind.TRANSFER),
        /** Cell inflow detrained to the anvil {@code H} (T12). */
        CELL_ANVIL(Kind.TRANSFER),
        /** A removed cell's remaining water to {@code H} (T12). */
        CELL_REMAINDER(Kind.TRANSFER),
        /** The fixer's scaling {@code target − post-advection total} (2.3), reported. */
        FIXER_CORRECTION(Kind.REPORTED),
        /** Delivered rain into the soil bucket (land). */
        SOIL_RAIN(Kind.SOIL),
        /** Evapotranspiration out of the soil bucket (equals {@link #LAND_ET}). */
        SOIL_ET(Kind.SOIL),
        /** Runoff out of the soil bucket (leaves the atmosphere's budget; 2.5). */
        SOIL_RUNOFF(Kind.SOIL),
        /** Float32 storage of the soil bucket, measured. */
        SOIL_ROUNDING(Kind.SOIL);

        private final Kind kind;

        Term(Kind kind) {
            this.kind = kind;
        }

        public Kind kind() {
            return kind;
        }
    }

    private static final Term[] TERMS = Term.values();

    private final double[] step = new double[TERMS.length];
    private final double[] stepAbs = new double[TERMS.length];
    private final double[] total = new double[TERMS.length];
    private final double[] totalAbs = new double[TERMS.length];

    private double start = Double.NaN, end = Double.NaN;
    private double soilStart = Double.NaN, soilEnd = Double.NaN;
    private double cumulativeClosure, cumulativeAbsClosure, worstRelative;
    private long steps;
    private int invalid;
    private boolean open;

    /** Begins a step with the store measured before any change of the step ({@link #store}). Clears the step terms. */
    public void begin(double startStore) {
        java.util.Arrays.fill(step, 0.0);
        java.util.Arrays.fill(stepAbs, 0.0);
        start = startStore;
        end = Double.NaN;
        soilStart = Double.NaN;
        soilEnd = Double.NaN;
        open = true;
    }

    /** Books {@code amount} (mm·block²) under {@code term}; a non-finite amount is added and counted. */
    public void add(Term term, double amount) {
        if (!Double.isFinite(amount)) invalid++;
        int k = term.ordinal();
        step[k] += amount;
        stepAbs[k] += Math.abs(amount);
    }

    /**
     * Ends the step with the store measured after every change of the step, and adds the step's terms and closure error to
     * the running totals. Calling it twice for one step counts the step twice; the stepper calls it once.
     */
    public void end(double endStore) {
        end = endStore;
        if (!open) return;
        open = false;
        for (int k = 0; k < TERMS.length; k++) {
            total[k] += step[k];
            totalAbs[k] += stepAbs[k];
        }
        double e = closureError();
        cumulativeClosure += e;
        cumulativeAbsClosure += Math.abs(e);
        double r = relativeClosureError();
        if (!(r <= worstRelative)) worstRelative = r;
        steps++;
    }

    /** Records the soil store {@code Σ W_i·land_i·A_i} at the start of the step's soil changes. */
    public void beginSoil(double soilStore) {
        soilStart = soilStore;
    }

    /** Records the soil store at the end of the step's soil changes. */
    public void endSoil(double soilStore) {
        soilEnd = soilStore;
    }

    /** The step's signed sum of one term. */
    public double get(Term term) {
        return step[term.ordinal()];
    }

    /** The step's sum of absolute bookings of one term (per cell for the grid terms). */
    public double absolute(Term term) {
        return stepAbs[term.ordinal()];
    }

    /** The signed sum of one term over every ended step. */
    public double cumulative(Term term) {
        return total[term.ordinal()];
    }

    /** The absolute sum of one term over every ended step. */
    public double cumulativeAbsolute(Term term) {
        return totalAbs[term.ordinal()];
    }

    /** The store given to {@link #begin}. */
    public double startStore() {
        return start;
    }

    /** The store given to {@link #end}; NaN before it. */
    public double endStore() {
        return end;
    }

    /** The step's sources (ocean, ET, nudge, boundary flux, both residuals, perturbations). */
    public double sources() {
        return sumOf(step, Kind.SOURCE);
    }

    /** The step's raw deposits (stratiform, drizzle and cell stamps). */
    public double rawDeposits() {
        return sumOf(step, Kind.SINK);
    }

    /** The step's controller source. */
    public double controllerSource() {
        return step[Term.CONTROLLER_SOURCE.ordinal()];
    }

    /** The step's delivered deposits {@code raw + controller source} (what the ledger receives). */
    public double delivered() {
        return rawDeposits() + controllerSource();
    }

    /**
     * The step's closure error in mm·block²: {@code (end + delivered) − (start + sources + controller source)}. NaN until
     * {@link #end} has been called.
     */
    public double closureError() {
        return (end + delivered()) - (start + sources() + controllerSource());
    }

    /** {@link #closureError()} divided by the larger of the two stores (NaN when both are zero or not set). */
    public double relativeClosureError() {
        double scale = Math.max(Math.abs(start), Math.abs(end));
        return Math.abs(closureError()) / scale;
    }

    /** The sum of the signed closure errors of every ended step. */
    public double cumulativeClosureError() {
        return cumulativeClosure;
    }

    /** The sum of the absolute closure errors of every ended step. */
    public double cumulativeAbsoluteClosureError() {
        return cumulativeAbsClosure;
    }

    /** The largest relative closure error of any ended step (NaN if one was NaN). */
    public double worstRelativeClosureError() {
        return worstRelative;
    }

    /** Steps ended so far. */
    public long steps() {
        return steps;
    }

    /** Non-finite bookings so far. */
    public int invalidBookings() {
        return invalid;
    }

    /**
     * The nudge share of criterion 2 (8.1): {@code Σ|N| / ΣP} over every ended step, with {@code P} the raw deposits. NaN
     * when nothing has rained.
     */
    public double nudgeShare() {
        double p = 0;
        for (Term t : TERMS) if (t.kind == Kind.SINK) p += total[t.ordinal()];
        return totalAbs[Term.NUDGE.ordinal()] / p;
    }

    /**
     * The soil bucket's closure error for the step: {@code soilEnd − (soilStart + rain − ET − runoff + rounding)}. NaN
     * until both soil stores are recorded.
     */
    public double soilClosureError() {
        return soilEnd - (soilStart + get(Term.SOIL_RAIN) - get(Term.SOIL_ET) - get(Term.SOIL_RUNOFF)
                + get(Term.SOIL_ROUNDING));
    }

    /** The step's terms as a map, for readouts (a fresh copy). */
    public Map<Term, Double> snapshot() {
        Map<Term, Double> m = new EnumMap<>(Term.class);
        for (Term t : TERMS) m.put(t, step[t.ordinal()]);
        return m;
    }

    private static double sumOf(double[] values, Kind kind) {
        double s = 0;
        for (Term t : TERMS) if (t.kind == kind) s += values[t.ordinal()];
        return s;
    }

    // ---- stores ----

    /**
     * The water store of 2.11: {@code area · Σ_i (q + c + h)_i}, summed in index order in {@code double}, plus the cells'
     * condensed water {@code Σ M} in list order. Every atmos cell of a plane grid has the same area.
     */
    public static double store(AtmosState state, double cellArea) {
        double grid = 0;
        int n = state.count();
        for (int i = 0; i < n; i++) {
            grid += (double) state.q[i] + (double) state.c[i] + (double) state.h[i];
        }
        double held = cellWater(state.cells);
        if (!state.cyclones.isEmpty()) held += cycloneWater(state.cyclones);
        return grid * cellArea + held;
    }

    /**
     * The condensed water held by tropical cyclones, {@code Σ M} in list order (SV-2): part of the store beside the cells'
     * {@code M}, so inflow, rain, hand-off and removal all close to the same 1e-9. Booked under the cell terms
     * ({@link Term#CELL_INFLOW}, {@link Term#CELL_DEPOSIT}, {@link Term#CELL_REMAINDER}) and not under new terms, because
     * the golden digests hash every term of {@link Term#values()}.
     */
    public static double cycloneWater(List<TropicalCyclone> cyclones) {
        double m = 0;
        for (TropicalCyclone c : cyclones) m += c.water;
        return m;
    }

    /** The condensed water held by convective cells, {@code Σ M} in list order. */
    public static double cellWater(List<ConvectiveCell> cells) {
        double m = 0;
        for (ConvectiveCell c : cells) m += c.water;
        return m;
    }

    /** The soil store {@code area · Σ_i W_i · land_i} in index order. */
    public static double soilStore(AtmosState state, AtmosStatics statics, double cellArea) {
        double s = 0;
        int n = state.count();
        for (int i = 0; i < n; i++) {
            s += (double) state.soil[i] * AtmosMath.clamp(statics.landFrac(i), 0.0, 1.0);
        }
        return s * cellArea;
    }
}
