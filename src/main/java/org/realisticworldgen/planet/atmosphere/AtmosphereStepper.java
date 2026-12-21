package org.realisticworldgen.planet.atmosphere;

import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.Year;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.function.LongUnaryOperator;

/**
 * The atmosphere stepper (ATMOSPHERE-DESIGN 2, 2.12, 3.1 to 3.5, 3.9, task T19): one step {@code S_k → S_{k+1}} in the
 * fixed order of section 2, the fast step, the 8-day spin-up, sanitising and rejection, and the water budget with the
 * controller source.
 *
 * <p><b>Order</b> (part of the determinism contract):
 * <ol start="0">
 *   <li>inputs: {@code StepInput{k, span, sunTick, new perturbations}}; the input state is checked (non-finite cells);</li>
 *   <li>wind and pressure ({@link AtmosWind#diagnose}) from state {@code k}, plus the WIND perturbations' {@code Vpert}
 *       (2.2: added to both {@code V_low} and {@code V_steer} before the single soft limit of 45 m/s);</li>
 *   <li>initial lift and low cloud for the step's climatology ({@link AtmosColumn.Climate}) at weather tick
 *       {@code 100k} and the step's sun tick;</li>
 *   <li>advection with the water fixer ({@link AtmosColumn#advect}; {@code A} travels with {@code Ts} and {@code Q});</li>
 *   <li>to 6. lift, sources, condensation, drizzle and the 2.6.1 geometry ({@link AtmosColumn#physics}); the lift
 *       includes the perturbations' {@code Σ_pert w_pert} ({@link Perturbations#liftAt}: the {@code here} rain's
 *       {@code w += 0.3i}) before its soft limit;</li>
 *   <li value="7">synoptic systems ({@link AtmosSystems#step});</li>
 *   <li>convective cells in 5 sub-steps ({@link AtmosCells#step}); the CLEAR birth block of 6.1 caps the cells it
 *       covers (their {@code wcin} is set out of reach, so no cell is born there, and no daughter is placed there); the
 *       cells a hail, thundersnow or haboob command spawned keep their commanded updraft or outflow while the command is
 *       active ({@link Perturbations#holds});</li>
 *   <li>perturbations ({@link Perturbations#apply}); the water they add or remove is booked as
 *       {@link WaterBudget.Term#PERTURBATION};</li>
 *   <li>the controller's {@code lnK} from the deficit of state {@code k} ({@link ClimateController#computeLnK});</li>
 *   <li>the ledger ({@link PrecipitationLedger#deposit}): stratiform, drizzle and cell stamps onto model cells, raw ×
 *       {@code K} = delivered, the deficit update, the slice accumulation and closing; then the soil bucket takes the
 *       delivered rain ({@link AtmosColumn#soilRain});</li>
 *   <li>sanitise and publish.</li>
 * </ol>
 *
 * <p><b>Rejection</b> (3.9). The ledger is not transactional, so the step is checked twice before it: on input and after
 * step 10's inputs are complete (after step 9). If more than {@link #REJECT_SHARE} of the atmos cells hold a non-finite
 * value at either check, or a module throws before the ledger, the step is rejected: the result carries a copy of the
 * input state, no diagnostics and no precipitation, and the ledger and the budget's totals are untouched. Below the
 * threshold every non-finite value is replaced by its climatology ({@link AtmosState#sanitize}) and counted; water the
 * replacement adds or removes inside the step is booked as {@link WaterBudget.Term#SANITIZED}. After the ledger only
 * replacement remains (counted, never a rejection, because the ledger has committed the step). A module that throws after
 * the ledger has begun the step still rejects it, but the ledger may hold part of the step's water:
 * {@link #lastRejectionCommittedLedger()} says so, and the caller must not retry that step from the same input (3.9).
 *
 * <p><b>Fast steps</b> (2.12). A span of 400 ticks scales every rate; objects take 5 sub-steps of 80 ticks; births scale
 * by {@code span/100}; the ledger closes coarse day slices while they run. Any other requested span is taken as the
 * nearer of 100 and 400 (counted in {@link #clampedSpans()}).
 *
 * <p><b>Threads.</b> {@code threads} row bands ({@link RowBands}) run the per-cell grid loops: the start-of-step low
 * cloud, the climatology, the wind diagnosis (T29p: its temperatures, anomaly, gradients, the systems' and cold pools'
 * terms and the winds, each band adding the objects' terms to its own cells in list order), the perturbations' wind and
 * lift, the advection kernel and the column physics. Each band writes only its own rows; every reduction (fixer totals,
 * the column bookings, the controller's box, the ledger) runs afterwards sequentially in index order, so no result
 * depends on the band count (tested bit for bit, and against the pre-T29p digests). The bands run on reused worker
 * threads, the calling thread taking the first band. The lift's object terms, the objects themselves and the ledger run
 * on the calling thread. The step's wind arrays and the diagnosis's working arrays belong to the stepper and are reused
 * from step to step (T29p).
 *
 * <p><b>Determinism.</b> A step reads only the state, the statics and its input: the start-of-step low cloud that damps the
 * diurnal cycle (2.1, {@code cloudLow_prev}) is diagnosed from state {@code k} itself ({@link #startCloudLow}), so a
 * copied or reloaded state steps exactly like the original. The stepper's own caches (the day table of {@code Vclim}) are
 * recomputed identically after a reload, and the ledger's slice bookkeeping never feeds back into the physics.
 *
 * <p>Pure: imports only {@code java.*} and {@code org.realisticworldgen.planet.*}. Not thread-safe: one worker owns a
 * stepper. Only a caller bug (null argument, a state over another grid) throws.
 */
public final class AtmosphereStepper {
    /** Normal and fast step spans, ticks (1.1, 2.12). */
    public static final int NORMAL_SPAN = AtmosState.STEP_TICKS, FAST_SPAN = 4 * AtmosState.STEP_TICKS;
    /** More non-finite atmos cells than this share rejects a step (3.9). */
    public static final double REJECT_SHARE = 0.01;
    /** The spin-up: 480 fast steps, 8 game days, before the first published tick (3.5). */
    public static final int SPIN_UP_STEPS = 480;
    public static final long SPIN_UP_TICKS = (long) SPIN_UP_STEPS * FAST_SPAN;
    /** The cap a CLEAR sets on the cells it covers so that no cell is born there (m/s; far beyond any lift). */
    static final double BLOCKED_CAP = 1.0e6;

    private final AtmosStatics statics;
    private final AtmosTopology topo;
    private final AtmosGrid grid;
    private final long seed;
    private final int threads;
    private final AtmosClimatology.VclimCache vclim;
    private final AtmosSystems.Terrain terrain;
    private final AtmosSystems.Params systemParams;
    private final AtmosCells.Params cellParams;
    private final float[] modelHeights;
    private final int keepWithoutConsumers;
    private final WaterBudget budget = new WaterBudget();
    private PrecipitationLedger ledger;
    /** The step's wind, pressure and climatological wind arrays and the wind diagnosis's working arrays (T29p). */
    private final double[] windLowX, windLowZ, windSteerX, windSteerZ, windPressure, climWindX, climWindZ;
    private final AtmosWind.Scratch windScratch;
    /** Copies of the soft-limited BASE wind, kept while a cyclone adds its vortex part (SV-2); allocated on first use. */
    private double[] baseLowX, baseLowZ, baseSteerX, baseSteerZ;

    private long steps, rejectedSteps, clampedSpans;
    private String lastRejection = "";
    private boolean lastRejectionCommittedLedger;
    /**
     * Test seam: when set, called with the open budget just before the step's stores are closed, so a test can book a
     * term (a non-finite one, say) and see how the step reports its closure. Null in every real run.
     */
    java.util.function.Consumer<WaterBudget> beforeBudgetCloses;

    /** A stepper with the design's calibration (T29 moves it), keeping 6 slices while no consumer is registered. */
    public AtmosphereStepper(PlanetModel model, AtmosStatics statics, long seed, int threads) {
        this(model, statics, seed, threads, AtmosCells.Params.of(statics.grid()), AtmosSystems.Params.DEFAULT,
                LedgerSliceStore.DEFAULT_KEEP_WITHOUT_CONSUMERS);
    }

    /**
     * @param model       the planet the statics were built from (its day table of {@code Vclim} and model heights)
     * @param statics     the atmos statics of {@code model}
     * @param seed        the world seed every hash stream of 3.1 uses
     * @param threads     row bands for the grid loops that run banded (clamped to at least 1); results do not depend on it
     * @param cellParams  {@code λ0} and the cell cap (null for the design's)
     * @param systemParams {@code ν0} (null for the design's)
     * @param keepWithoutConsumers slices the ledger keeps while no consumer is registered (5.1)
     */
    public AtmosphereStepper(PlanetModel model, AtmosStatics statics, long seed, int threads,
                             AtmosCells.Params cellParams, AtmosSystems.Params systemParams, int keepWithoutConsumers) {
        Objects.requireNonNull(model, "model");
        this.statics = Objects.requireNonNull(statics, "statics");
        this.topo = statics.topology();
        this.grid = statics.grid();
        this.seed = seed;
        this.threads = Math.max(1, threads);
        this.vclim = new AtmosClimatology.VclimCache(model, grid, topo);
        this.terrain = AtmosSystems.Terrain.of(statics);
        this.cellParams = cellParams == null ? AtmosCells.Params.of(grid) : cellParams;
        this.systemParams = systemParams == null ? AtmosSystems.Params.DEFAULT : systemParams;
        int models = statics.modelCount();
        this.modelHeights = new float[models];
        for (int m = 0; m < models; m++) modelHeights[m] = model.height(m);
        this.keepWithoutConsumers = Math.max(0, keepWithoutConsumers);
        int n = grid.count();
        windLowX = new double[n];
        windLowZ = new double[n];
        windSteerX = new double[n];
        windSteerZ = new double[n];
        windPressure = new double[n];
        climWindX = new double[n];
        climWindZ = new double[n];
        windScratch = new AtmosWind.Scratch(n);
    }

    /** A stepper over a plane planet with statics built here (BOUNDED or WRAPPED; a cube is refused by the topology). */
    public static AtmosphereStepper of(PlanetModel model, long seed, int threads) {
        AtmosGrid g = AtmosGrid.of(model.config);
        AtmosTopology t = AtmosTopology.of(g, model.config);
        return new AtmosphereStepper(model, AtmosStatics.of(model, g, t), seed, threads);
    }

    // ---- accessors ---------------------------------------------------------------------------------------------------

    public AtmosStatics statics() { return statics; }

    public AtmosClimatology.VclimCache vclim() { return vclim; }

    /** The ledger the stepper deposits into; null until the first committed step or spin-up step creates it. */
    public PrecipitationLedger ledger() { return ledger; }

    /**
     * Hands the stepper a ledger (a decoded one, T20/T25). Its next step must start at the ledger's tick for the slices
     * to continue without a gap (the ledger counts a discontinuity otherwise; it never throws).
     */
    public void useLedger(PrecipitationLedger ledger) {
        this.ledger = Objects.requireNonNull(ledger, "ledger");
    }

    /** The water budget of the committed steps (the last committed step's terms, and the running totals). */
    public WaterBudget budget() { return budget; }

    public long steps() { return steps; }

    public long rejectedSteps() { return rejectedSteps; }

    /** Requested spans that were neither 100 nor 400 and were taken as the nearer of the two. */
    public long clampedSpans() { return clampedSpans; }

    /** Why the last rejected step was rejected ("" when none was). */
    public String lastRejection() { return lastRejection; }

    /**
     * Whether the last rejected step was rejected after the ledger had begun it (a module threw during or after the
     * deposit). Its water may then be partly in the ledger, so retrying the step from the same input would book it twice
     * (3.9); the service should continue from a fresh state instead. False when no step was rejected, or the last
     * rejection came before the ledger.
     */
    public boolean lastRejectionCommittedLedger() { return lastRejectionCommittedLedger; }

    /** The climatological state at a weather tick (3.5: the start of a world, and the fallback of a failed decode). */
    public AtmosState climatology(long weatherTick, long sunTick) {
        return AtmosState.climatology(statics, vclim, weatherTick, sunTick);
    }

    // ---- stepping ----------------------------------------------------------------------------------------------------

    /**
     * Steps {@code sk} by one step of {@code in.span()} ticks. {@code sk} is not modified. {@code in.step()} must equal
     * {@code sk.step}; a mismatch is rejected (counted), never thrown.
     */
    public StepResult step(AtmosState sk, StepInput in) {
        return run(sk, in, false, null, null);
    }

    /**
     * The controller-free replay of one step (8.1 criterion 2): the same step with every {@code lnK} set to 0 after step
     * 10, deposited into a throwaway ledger and budget, so the stepper's own ledger and totals are untouched. It differs
     * from {@link #step} only in the delivered deposits, the deficit store, {@code lnK} itself, the soil bucket that takes
     * the delivered rain, and the booked controller source, which is the structural proof that {@code lnK} enters no
     * birth, threshold or phase.
     */
    public StepResult replayControllerFree(AtmosState sk, StepInput in) {
        PrecipitationLedger scratch = new PrecipitationLedger(statics, modelHeights, sk.step * AtmosState.STEP_TICKS,
                keepWithoutConsumers);
        return run(sk, in, true, scratch, new WaterBudget());
    }

    /**
     * Steps a backlog in one batch (3.4, 3.6): each input is applied to the state the previous one produced. Stops at the
     * first rejected step (the inputs after it are for steps that did not happen) and returns the results so far.
     */
    public List<StepResult> stepAll(AtmosState start, List<StepInput> inputs) {
        Objects.requireNonNull(start, "start");
        Objects.requireNonNull(inputs, "inputs");
        List<StepResult> out = new ArrayList<>(inputs.size());
        AtmosState s = start;
        for (StepInput in : inputs) {
            StepResult r = step(s, in);
            out.add(r);
            if (r.rejected()) break;
            s = r.next();
        }
        return out;
    }

    /** The outcome of {@link #spinUp}. */
    public record SpinUp(AtmosState state, int steps, int rejected, int sanitized, double worstClosure) {}

    /**
     * The 8-day spin-up of 3.5: the state at climatology at {@code t0 − 8 days} (the step at or before it), then
     * {@link #SPIN_UP_STEPS} fast steps of 400 ticks, each with {@code sunAt(start tick of the step)} as its sun tick, so
     * the returned state is at the step of {@code t0} (rounded down to a step). Negative ticks are fine; every phase uses
     * {@code floorMod}. The deposits go into the stepper's ledger as coarse day slices. A rejected spin-up step (none is
     * expected) restarts the state from climatology at that step and is counted.
     *
     * <p>Note for the ledger's consumers (phase 3, 5.2): the spin-up's slices are real slices of the ledger, ending before
     * {@code t0}, and the coarse slice open at {@code t0} already holds the spin-up's water from the last day boundary to
     * {@code t0}. A consumer that wants only published weather starts reading at the first slice that begins at or after
     * {@code t0}.
     */
    public SpinUp spinUp(long t0, LongUnaryOperator sunAt) {
        Objects.requireNonNull(sunAt, "sunAt");
        long kEnd = Math.floorDiv(t0, (long) AtmosState.STEP_TICKS);
        long k = kEnd - SPIN_UP_TICKS / AtmosState.STEP_TICKS;
        AtmosState s = climatology(k * AtmosState.STEP_TICKS, sunAt.applyAsLong(k * AtmosState.STEP_TICKS));
        int rejected = 0, sanitized = 0, done = 0;
        double worst = 0;
        for (int i = 0; i < SPIN_UP_STEPS; i++) {
            long tick = s.step * AtmosState.STEP_TICKS;
            StepResult r = step(s, new StepInput(s.step, FAST_SPAN, sunAt.applyAsLong(tick), List.of()));
            done++;
            sanitized += r.sanitized();
            if (r.rejected()) {
                rejected++;
                long next = s.step + FAST_SPAN / AtmosState.STEP_TICKS;
                s = climatology(next * AtmosState.STEP_TICKS, sunAt.applyAsLong(next * AtmosState.STEP_TICKS));
                continue;
            }
            if (!(r.closureError() <= worst)) worst = r.closureError();
            s = r.next();
        }
        return new SpinUp(s, done, rejected, sanitized, worst);
    }

    // ---- the step itself -----------------------------------------------------------------------------------------------

    private StepResult run(AtmosState sk, StepInput in, boolean controllerFree, PrecipitationLedger useLedger,
                           WaterBudget useBudget) {
        Objects.requireNonNull(sk, "state");
        Objects.requireNonNull(in, "input");
        int n = grid.count();
        if (sk.count() != n) throw new IllegalArgumentException("state is laid over another grid");
        boolean scratch = useBudget != null;
        WaterBudget bud = scratch ? useBudget : budget;
        if (in.step() != sk.step) {
            return reject(sk, "the input is for step " + in.step() + ", the state is at step " + sk.step, scratch,
                    false);
        }
        int span = in.span() == NORMAL_SPAN || in.span() == FAST_SPAN ? in.span()
                : in.span() < (NORMAL_SPAN + FAST_SPAN) / 2 ? NORMAL_SPAN : FAST_SPAN;
        if (span != in.span() && !scratch) clampedSpans++;
        StepInput input = span == in.span() ? in : new StepInput(in.step(), span, in.sunTick(), in.newPerturbations(), in.naturalGenesis(), in.motionScale());
        LedgerSliceStore stepStore = null;
        try {
            long k = sk.step;
            long tick0 = k * AtmosState.STEP_TICKS;
            long sunTick = input.sunTick();
            double area = grid.areaBlocks2();
            AtmosState work = sk.copy();
            work.span = span;
            int sanitized = 0;

            // 0. inputs: the state as given.
            int badIn = nonFiniteCells(work);
            if (badIn > REJECT_SHARE * n) {
                return reject(sk, badIn + " of " + n + " atmos cells were not finite on input", scratch, false);
            }
            if (badIn > 0 || nonFiniteObjects(work) > 0) sanitized += AtmosState.sanitize(work, climatology(tick0, sunTick));

            // Older saves can contain a newly commanded low on another copy of the map.
            // Fold the working copy before wind and steering read the system's latitude.
            if (topo.wrapped()) {
                for (var system : work.systems) {
                    if (topo.onMap(system.x, system.z)) continue;
                    double[] position = topo.wrap(system.x, system.z);
                    system.x = position[0];
                    system.z = position[1];
                }
            }

            // 1. wind and pressure from state k.
            // The step's wind arrays are the stepper's own, reused every step (T29p): each is written in full before it
            // is read, and nothing the step returns keeps a reference to one (the frame copies them).
            double[] lx = windLowX, lz = windLowZ, sx = windSteerX, sz = windSteerZ, pp = windPressure;
            double[] vcx = climWindX, vcz = climWindZ;
            AtmosWind.diagnose(work, statics, vclim, topo, lx, lz, sx, sz, pp, threads, windScratch);
            addPerturbationWind(work, tick0 + span / 2, lx, lz, sx, sz);
            double[] wPert = perturbationLift(work, tick0 + span / 2);
            vclim.fill(tick0, vcx, vcz);

            // 1b. cyclones (SV-2, advisor edit 4): the soft-limited base wind is kept apart (the frame stores it), and the
            // resolved vortex part is added AFTER the limit for the stepper's own consumers: V_low = soft(V0) + Vg and
            // V_steer = soft(V0) + 0.6 Vg. With no cyclone alive nothing is copied and nothing is added.
            double[] blx = lx, blz = lz, bsx = sx, bsz = sz;
            if (!work.cyclones.isEmpty()) {
                int cnt = lx.length;
                if (baseLowX == null || baseLowX.length != cnt) {
                    baseLowX = new double[cnt];
                    baseLowZ = new double[cnt];
                    baseSteerX = new double[cnt];
                    baseSteerZ = new double[cnt];
                }
                System.arraycopy(lx, 0, baseLowX, 0, cnt);
                System.arraycopy(lz, 0, baseLowZ, 0, cnt);
                System.arraycopy(sx, 0, baseSteerX, 0, cnt);
                System.arraycopy(sz, 0, baseSteerZ, 0, cnt);
                blx = baseLowX;
                blz = baseLowZ;
                bsx = baseSteerX;
                bsz = baseSteerZ;
                AtmosTropical.addWind(work, statics, topo, lx, lz, sx, sz);
            }

            // 2. The boundary climate is needed before advection. Use the same winds and lift law as the columns,
            // then let physics recalculate lift from the advected temperature gradients in step 4.
            double[] initialLift = new double[n];
            AtmosColumn.lift(work, statics, lx, lz, wPert, initialLift, null, null, null, vcx, vcz);
            AtmosColumn.Climate clim = AtmosColumn.Climate.of(statics, tick0, sunTick,
                    startCloudLow(work, sunTick, initialLift), threads);

            bud.begin(WaterBudget.store(work, area));
            bud.beginSoil(WaterBudget.soilStore(work, statics, area));

            // 3. advection and the water fixer.
            // Weather motion (AtmosMotion): the cloud-carrying steering wind is scaled here; the wind itself, and the Ts/Q/A
            // advection by V_low, stay real. A scale of 1.0 passes the arrays through untouched.
            final double motion = input.motionScale();
            AtmosColumn.AdvectionReport adv = AtmosColumn.advect(work, statics, clim, lx, lz, sx, sz, span, bud, threads,
                    motion);

            // 4 to 6. lift, sources, condensation, drizzle, the cloud geometry.
            AtmosColumn.Diagnostics col = new AtmosColumn.Diagnostics(n);
            AtmosColumn.physics(work, statics, clim, lx, lz, span, bud, col, threads, wPert, vcx, vcz);

            // 7. synoptic systems.
            AtmosSystems.Report sys = AtmosSystems.step(work, terrain,
                    AtmosSystems.Inputs.of(lx, lz, sx, sz, vcx, vcz, col), seed, span, systemParams, motion);

            // 7b. tropical cyclones (SV-1 seam: a stub while the vortex slot is disabled, so nothing changes in phase 2).
            AtmosDiagnostics diag = new AtmosDiagnostics(n);
            List<PrecipStamp> stamps = new ArrayList<>();
            VortexStepContext vortexCtx = new VortexStepContext(work, statics, topo, terrain, seed, k, span, lx, lz, sx, sz,
                    col, bud, stamps, diag, input.naturalGenesis());
            vortexCtx.motionScale = motion;
            vortexCtx.baseLowX = blx;
            vortexCtx.baseLowZ = blz;
            vortexCtx.baseSteerX = bsx;
            vortexCtx.baseSteerZ = bsz;
            vortexCtx.sstClim = clim.sstClim;
            AtmosTropical.step(vortexCtx);
            diag.tropical = vortexCtx.report;

            // 8. convective cells.
            AtmosCells.Env env = AtmosCells.Env.of(statics, col, lx, lz, sx, sz);
            boolean[] blocked = Perturbations.birthBlockMask(work, topo);
            AtmosTropical.markBirthBlock(work, topo, blocked);
            for (int i = 0; i < n; i++) if (blocked[i]) env.wcin[i] = BLOCKED_CAP;
            env.birthBlocked = blocked;
            env.motionScale = motion;
            env.holds.putAll(Perturbations.holds(work, seed, topo, tick0 + span / 2));
            AtmosCells.Report cells = new AtmosCells.Report();
            AtmosCells.step(work, env, seed, k, span, cellParams, bud, stamps, diag, cells);

            // 8b. tornadoes and waterspouts, right after their parent cells (SV-1 seam, a stub while disabled).
            vortexCtx.env = env;
            vortexCtx.cellsReport = cells;
            AtmosTornadoes.step(vortexCtx);

            // 9. perturbations; the water a command adds or removes is a booked source.
            double beforePert = WaterBudget.store(work, area);
            Perturbations.Report pert = Perturbations.apply(work, statics, topo, input, sx, sz, seed);
            bud.add(WaterBudget.Term.PERTURBATION, WaterBudget.store(work, area) - beforePert);

            // The last check before the ledger, which cannot be undone.
            int badOut = nonFiniteCells(work);
            if (badOut > REJECT_SHARE * n) {
                return reject(sk, badOut + " of " + n + " atmos cells were not finite before the ledger", scratch,
                        false);
            }
            if (badOut > 0 || nonFiniteObjects(work) > 0) sanitized += sanitizeBooked(work, tick0, sunTick, bud, area);

            // 10. the controller's multiplier from the deficit of state k.
            ClimateController.computeLnK(work, statics, topo);
            if (controllerFree) Arrays.fill(work.lnK, 0f);

            // The frame's fields that the slice means read (rh, wind, low cloud) come before the deposit.
            diag.motionScale = motion;
            diag.advection = adv;
            diag.systems = sys;
            diag.cells = cells;
            diag.perturbations = pert;
            fillFrame(diag, col, work, blx, blz, bsx, bsz, pp, k, span, sunTick);

            // 11. the ledger, then the soil bucket with the delivered rain.
            PrecipitationLedger led = useLedger != null ? useLedger : ledger();
            if (led == null) {
                led = new PrecipitationLedger(statics, modelHeights, tick0, keepWithoutConsumers);
                ledger = led;
            }
            boolean[] excluded = Perturbations.footprintMask(work, topo);
            // The initial lift is no longer read after step 2. Reuse its buffer for P_land.
            double[] soilMm = initialLift;
            stepStore = led.store().beginStep(tick0);
            PrecipStep precip = led.deposit(work, k, span, col.stratiformMm, col.drizzleMm, stamps, excluded, diag,
                    AtmosClimatology.sun(sunTick), soilMm);
            bud.add(WaterBudget.Term.CONTROLLER_SOURCE, precip.controllerSource());
            for (int i = 0; i < n; i++) {
                if (statics.landFrac(i) > 0) AtmosColumn.soilRain(work, statics, i, soilMm[i], bud);
            }
            fillPrecipitation(diag, precip, work, led, span);

            // 12. sanitise (counted; the step is committed) and publish.
            if (nonFiniteCells(work) > 0 || nonFiniteObjects(work) > 0) {
                sanitized += sanitizeBooked(work, tick0, sunTick, bud, area);
            }
            work.step = k + span / AtmosState.STEP_TICKS;
            work.sortById();
            if (beforeBudgetCloses != null) beforeBudgetCloses.accept(bud);
            bud.endSoil(WaterBudget.soilStore(work, statics, area));
            bud.end(WaterBudget.store(work, area));
            var result = new StepResult(work, diag, precip, precip.closedSlice(), reportedClosure(bud), sanitized, false,
                    col.nudgeMm);
            stepStore.finishStep(true);
            if (!scratch) steps++;
            return result;
        } catch (RuntimeException e) {
            boolean ledgerStarted = stepStore != null;
            if (ledgerStarted) stepStore.finishStep(false);
            String why = "a module failed" + (ledgerStarted ? " after the ledger began the step" : "") + ": " + e;
            return reject(sk, why, scratch, ledgerStarted);
        }
    }

    /**
     * The closure a committed step reports: {@link WaterBudget#relativeClosureError()}, or
     * {@link Double#POSITIVE_INFINITY} when that is not finite (a booking or a store went non-finite), so a broken budget
     * fails every {@code closureError() <= tolerance} check. The one exception is an exactly closed empty budget (both
     * stores zero and a zero error), which reports 0.
     */
    static double reportedClosure(WaterBudget b) {
        double r = b.relativeClosureError();
        if (Double.isFinite(r)) return r;
        return b.closureError() == 0 ? 0.0 : Double.POSITIVE_INFINITY;
    }

    private StepResult reject(AtmosState sk, String why, boolean scratch, boolean ledgerBegun) {
        if (!scratch) {
            rejectedSteps++;
            lastRejection = "step " + sk.step + ": " + why;
            lastRejectionCommittedLedger = ledgerBegun;
        }
        return new StepResult(sk.copy(), null, null, null, 0.0, 0, true);
    }

    /** {@link AtmosState#sanitize} inside an open budget: the water the replacement changes is booked as SANITIZED. */
    private int sanitizeBooked(AtmosState work, long tick0, long sunTick, WaterBudget bud, double area) {
        double before = WaterBudget.store(work, area);
        double soilBefore = WaterBudget.soilStore(work, statics, area);
        int replaced = AtmosState.sanitize(work, climatology(tick0, sunTick));
        double after = WaterBudget.store(work, area);
        if (Double.isFinite(before) && Double.isFinite(after)) bud.add(WaterBudget.Term.SANITIZED, after - before);
        double soilAfter = WaterBudget.soilStore(work, statics, area);
        if (Double.isFinite(soilBefore) && Double.isFinite(soilAfter)) {
            bud.add(WaterBudget.Term.SOIL_ROUNDING, soilAfter - soilBefore);
        }
        return replaced;
    }

    // ---- pieces of the step ------------------------------------------------------------------------------------------

    /**
     * Low cloud at the start of the step (2.1). Rising air puts part of the water into mid-level cloud (2.6).
     * Diagnose lift from the input state each step so reloads and copies need no previous frame.
     */
    float[] startCloudLow(AtmosState s, long sunTick, double[] initialLift) {
        int n = s.count();
        boolean daylight = AtmosClimatology.daylight(sunTick);
        float[] out = new float[n];
        int rowLength = grid.n();
        RowBands.run(grid.n(), threads, (z0, z1) -> {
            AtmosMicrophysics.CloudTypes t = new AtmosMicrophysics.CloudTypes();
            for (int i = z0 * rowLength; i < Math.min(n, z1 * rowLength); i++) {
                double ts = s.ts[i], ta = s.ta[i];
                double rh = AtmosMath.rh(s.q[i], ts);
                double rh1 = AtmosMath.clamp(rh, 0, 1);
                double bu = (ts - ta) - AtmosColumn.BU_OFFSET + AtmosColumn.BU_RH_GAIN * (rh1 - AtmosColumn.BU_RH_REF);
                double lcl = CloudGeometry.lclBlocks(ts, rh1);
                AtmosMicrophysics.cloudTypes(s.c[i], rh1, bu, initialLift[i], s.h[i], daylight, statics.landFrac(i), 0.0,
                        !daylight, false, 0.0, lcl, t);
                out[i] = (float) t.cloudLow();
            }
        });
        return out;
    }

    /**
     * The perturbations' lift {@code Σ_pert w_pert} of 2.4 per atmos cell at the step's middle tick
     * ({@link Perturbations#liftAt}), or null when no perturbation lifts (every cell is then exactly as without it).
     */
    double[] perturbationLift(AtmosState s, long midTick) {
        boolean any = false;
        for (Perturbation p : s.perturbations) {
            // Expired commands remain for the controller for a day. They cannot lift air.
            if (p != null && p.kind == Perturbation.Kind.RAIN && Perturbations.ramp(p, midTick) > 0) {
                any = true;
                break;
            }
        }
        if (!any) return null;
        int n = s.count();
        double[] out = new double[n];
        int rowLength = grid.n();
        // Each cell is independent: row bands (T29p), each writing its own cells.
        RowBands.run(n / rowLength, threads, (z0, z1) -> {
            for (int i = z0 * rowLength, end = z1 * rowLength; i < end; i++) {
                out[i] = Perturbations.liftAt(s, topo, topo.blockX(grid.x(i)), topo.blockZ(grid.z(i)), midTick);
            }
        });
        boolean lifted = false;
        for (int i = 0; i < n && !lifted; i++) lifted = out[i] != 0;
        return lifted ? out : null;
    }

    /**
     * Adds {@code Σ Vpert} of the WIND perturbations (2.2) to {@code V_low} and {@code V_steer} at every atmos cell they
     * reach, at the step's middle tick. {@link AtmosWind#diagnose} has already soft-limited the rest of the wind, so the
     * limit is undone ({@code |V| = 45·atanh(|V'|/45)}), the anomaly added, and the limit applied once to the sum.
     */
    void addPerturbationWind(AtmosState s, long midTick, double[] lx, double[] lz, double[] sx, double[] sz) {
        boolean any = false;
        for (Perturbation p : s.perturbations) {
            if (p != null && p.kind == Perturbation.Kind.WIND && Perturbations.windFactor(p, midTick) > 0) {
                any = true;
                break;
            }
        }
        if (!any) return;
        int n = s.count();
        int rowLength = grid.n();
        // Each cell reads and writes only its own entries: row bands (T29p).
        RowBands.run(n / rowLength, threads, (z0, z1) -> {
            for (int i = z0 * rowLength, end = z1 * rowLength; i < end; i++) {
                AtmosMath.Vec2 v = Perturbations.windAt(s, topo, topo.blockX(grid.x(i)), topo.blockZ(grid.z(i)),
                        midTick);
                if (v.x() == 0 && v.z() == 0) continue;
                addLimited(lx, lz, i, v.x(), v.z());
                addLimited(sx, sz, i, v.x(), v.z());
            }
        });
    }

    private static void addLimited(double[] vx, double[] vz, int i, double ax, double az) {
        double cap = AtmosWind.SOFT_LIMIT_MPS;
        double m = StrictMath.hypot(vx[i], vz[i]);
        double rx = 0, rz = 0;
        if (m > 0 && Double.isFinite(m)) {
            double u = Math.min(m / cap, 1.0 - 1e-12);
            double raw = cap * 0.5 * StrictMath.log((1 + u) / (1 - u));
            rx = vx[i] * raw / m;
            rz = vz[i] * raw / m;
        }
        double x = rx + ax, z = rz + az;
        double mm = StrictMath.hypot(x, z);
        if (!(mm > 0) || !Double.isFinite(mm)) {
            vx[i] = 0;
            vz[i] = 0;
            return;
        }
        double sc = AtmosMath.softLimit(mm, cap) / mm;
        vx[i] = x * sc;
        vz[i] = z * sc;
    }

    /** The frame fields known before the deposit: column fields, wind, pressure, fronts, ring cooling, height counts. */
    private void fillFrame(AtmosDiagnostics d, AtmosColumn.Diagnostics col, AtmosState s, double[] lx, double[] lz,
                           double[] sx, double[] sz, double[] pp, long k, int span, long sunTick) {
        int n = d.count;
        col.copyInto(d, statics);
        for (int i = 0; i < n; i++) {
            d.windX[i] = (float) lx[i];
            d.windZ[i] = (float) lz[i];
            d.steerX[i] = (float) sx[i];
            d.steerZ[i] = (float) sz[i];
            d.pPrime[i] = (float) pp[i];
        }
        AtmosSystems.frontal(col, d.frontal);
        for (ConvectiveCell c : s.cells) {
            if (c == null || !(c.ro > 0) || !Double.isFinite(c.ro)) continue;
            AtmosMath.Vec2 centre = GustRing.centre(c);
            for (int i : AtmosWind.candidates(topo, centre.x(), centre.z(), c.ro + grid.cellWidth())) {
                if (d.ringCooling[i]) continue;
                if (GustRing.cooling(c, topo.blockX(grid.x(i)), topo.blockZ(grid.z(i)), topo) > 0) {
                    d.ringCooling[i] = true;
                }
            }
        }
        d.capped = col.cappedTotal + (d.cells == null ? 0 : d.cells.heightsCapped);
        d.clamped = col.guardedTotal + (d.cells == null ? 0 : d.cells.heightsGuarded);
        d.inputClamped = (col.clampedTotal - col.guardedTotal)
                + (d.cells == null ? 0 : d.cells.heightsClamped - d.cells.heightsGuarded);
        d.column = col;
        d.step = k;
        d.span = span;
        d.sunTick = sunTick;
    }

    /**
     * Publish each source once, with K at its centre. The sampler interpolates column rain and adds the
     * moving cores and vortices analytically. Feeding it the ledger's area means would spread a column
     * twice (tent, then spline) and add the storm stamps again. Keep the ground phase where water landed.
     */
    private void fillPrecipitation(AtmosDiagnostics d, PrecipStep p, AtmosState s, PrecipitationLedger led, int span) {
        int n = d.count;
        double[] del = p.deliveredMm(), liq = p.deliveredLiquidMm();
        // A commanded sandstorm is dry: what the frame shows of the rain is scaled away inside it (Perturbations.dryAirWeights).
        double[] dry = Perturbations.dryAirWeights(s, topo);
        for (int i = 0; i < n; i++) {
            double base = d.column.stratiformMm[i] + d.column.drizzleMm[i];
            double keep = dry == null ? 1.0 : 1.0 - dry[i];
            d.precip[i] = base > 0 ? (float) (base * ClimateController.k(s.lnK[i]) * keep / span) : 0f;
            if (del[i] > 0) {
                d.rainFrac[i] = (float) AtmosMath.clamp(liq[i] / del[i], 0, 1);
            }
            d.drizzleShare[i] = base > 0 && keep > 0 ? (float) (d.column.drizzleMm[i] / base) : 0f;
        }
        if (dry != null) {
            // The haboob's air is dry all the way up: the low and mid cloud and the cloud water the frame publishes thin out with the
            // same weight, so the sampler's sky darkness (and with it the client's sky rain level) falls too, not only the rain rate.
            d.dryAir = new float[n];
            for (int i = 0; i < n; i++) {
                float keep = (float) (1.0 - dry[i]);
                d.dryAir[i] = (float) dry[i];
                d.cloudLow[i] *= keep;
                d.cloudMid[i] *= keep;
            }
        }
        for (ConvectiveCell c : s.cells) {
            if (c == null) continue;
            double raw = d.coreRate(c.id);
            if (raw == 0) continue;
            // A convective cell inside the dry footprint keeps no rain core either (the camera's rain is grid rain plus cell rain).
            double keep = dry == null ? 1.0 : 1.0 - Perturbations.dryAirWeightAt(s, topo, c.x, c.z);
            d.setCoreRate(c.id, raw * led.kAt(s, c.x, c.z) * keep);
        }
    }

    // ---- checks ------------------------------------------------------------------------------------------------------

    /**
     * Atmos cells holding a non-finite value in any grid field the step reads. {@code lnK} is not one: step 10 derives
     * it afresh from the deficit (2.10), and the stepper never reads it (only the controller and the ledger do).
     */
    static int nonFiniteCells(AtmosState s) {
        int n = s.count(), bad = 0;
        for (int i = 0; i < n; i++) {
            if (!(Float.isFinite(s.ts[i]) && Float.isFinite(s.ta[i]) && Float.isFinite(s.q[i]) && Float.isFinite(s.c[i])
                    && Float.isFinite(s.h[i]) && Float.isFinite(s.air[i]) && Float.isFinite(s.soil[i])
                    && Float.isFinite(s.sst[i]) && Float.isFinite(s.deficit[i]))) {
                bad++;
            }
        }
        return bad;
    }

    /** Storm objects that are null or hold a non-finite number (the sanitiser drops them). */
    static int nonFiniteObjects(AtmosState s) {
        int bad = 0;
        for (ConvectiveCell c : s.cells) {
            if (c == null || !(Double.isFinite(c.x) && Double.isFinite(c.z) && Double.isFinite(c.vx)
                    && Double.isFinite(c.vz) && Double.isFinite(c.r) && Double.isFinite(c.rTarget) && Double.isFinite(c.w)
                    && Double.isFinite(c.water) && Double.isFinite(c.peakWater) && Double.isFinite(c.ro)
                    && Double.isFinite(c.ringStrength) && Double.isFinite(c.cpool) && Double.isFinite(c.flashPerMin)
                    && Double.isFinite(c.hailMm) && Double.isFinite(c.lobePhase) && Double.isFinite(c.baseY)
                    && Double.isFinite(c.topY) && Double.isFinite(c.elY))) {
                bad++;
            }
        }
        for (SynopticSystem q : s.systems) {
            if (q == null || !(Double.isFinite(q.x) && Double.isFinite(q.z) && Double.isFinite(q.vx)
                    && Double.isFinite(q.vz) && Double.isFinite(q.coreRadius) && Double.isFinite(q.dpPeak)
                    && Double.isFinite(q.dpLatent))) {
                bad++;
            }
        }
        for (TropicalCyclone c : s.cyclones) if (c == null || !AtmosState.finite(c)) bad++;
        for (Tornado t : s.tornadoes) if (t == null || !AtmosState.finite(t)) bad++;
        for (Perturbation p : s.perturbations) {
            if (p == null || !(Double.isFinite(p.x) && Double.isFinite(p.z) && Double.isFinite(p.radius)
                    && Double.isFinite(p.intensity))) {
                bad++;
                continue;
            }
            for (double v : p.parameters) {
                if (!Double.isFinite(v)) {
                    bad++;
                    break;
                }
            }
        }
        return bad;
    }

    /** A sun tick for {@link #spinUp} when the observed day clock simply follows the weather clock. */
    public static long sunFollowsWeather(long weatherTick) {
        return Math.floorMod(weatherTick, (long) Year.TICKS_A_DAY);
    }
}
