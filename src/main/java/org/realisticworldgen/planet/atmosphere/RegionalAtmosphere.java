package org.realisticworldgen.planet.atmosphere;

import org.realisticworldgen.planet.season.SeasonCalendar;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.realisticworldgen.planet.PlanetModel;

import static org.realisticworldgen.planet.atmosphere.WaterBudget.Term.*;

/**
 * Single-writer regional weather. The weather clock drives transport and totals, its calendar drives annual forcing.
 * The grid is fixed for a planet, independent of player positions and loaded chunks.
 * Frames own their arrays. Only the unobservable work buffers survive across steps.
 */
public final class RegionalAtmosphere {
    private static final SeasonCalendar IDENTITY = SeasonCalendar.identity();
    private final RegionalStorms storms = new RegionalStorms();
    private final long seed;
    private final AtmosStatics terrain;
    private final AtmosTopology topology;
    private final AtmosGrid grid;
    private final AtmosClimatology.VclimCache climate;
    private final float[] heights;
    private final double[] rain, drizzle, soil, east, south;
    private final WaterBudget budget = new WaterBudget();
    private final List<PrecipStamp> stamps = new ArrayList<>();
    private PrecipitationLedger ledger;
    private String failure = "";
    private boolean touched;

    private RegionalAtmosphere(PlanetModel model, long seed) {
        this.seed = seed;
        grid = AtmosGrid.of(model.config);
        topology = AtmosTopology.of(grid, model.config);
        terrain = AtmosStatics.of(model, grid, topology);
        climate = new AtmosClimatology.VclimCache(model, grid, topology);
        heights = new float[terrain.modelCount()];
        for (int i = 0; i < heights.length; i++) heights[i] = model.height(i);
        int n = grid.count();
        rain = new double[n];
        drizzle = new double[n];
        soil = new double[n];
        east = new double[n];
        south = new double[n];
    }

    public static RegionalAtmosphere of(PlanetModel model, long seed, int threads) {
        // The server already owns a background worker. No nested pool competes with chunk generation.
        return new RegionalAtmosphere(model, seed);
    }

    public AtmosStatics statics() { return terrain; }
    public PrecipitationLedger ledger() { return ledger; }
    public void useLedger(PrecipitationLedger restored) { ledger = restored; }
    public WaterBudget budget() { return budget; }
    public String lastRejection() { return failure; }
    public boolean lastRejectionCommittedLedger() { return touched; }
    public AtmosState climatology(long tick, long sun) {
        return climatology(tick, sun, IDENTITY);
    }

    public AtmosState climatology(long tick, long sun, SeasonCalendar calendar) {
        return AtmosState.climatology(terrain, climate, tick, sun, calendar.seasonTick(tick));
    }

    public StepResult step(AtmosState previous, StepInput input) {
        return step(previous, input, IDENTITY);
    }

    public StepResult step(AtmosState previous, StepInput input, SeasonCalendar calendar) {
        touched = false;
        failure = "";
        if (previous.count() != grid.count() || previous.step != input.step())
            return reject(previous, "weather checkpoint and command journal disagree");
        int span = input.span();
        if (span != AtmosphereScheduler.NORMAL_SPAN && span != AtmosphereScheduler.FAST_SPAN)
            return reject(previous, "invalid weather interval " + span);

        LedgerSliceStore transaction = null;
        try {
            long tick = Math.multiplyExact(previous.step, (long) AtmosState.STEP_TICKS);
            long seasonTick = calendar.seasonTick(tick);
            long sun = input.sunTick();
            AtmosState next = previous.copy();
            next.span = span;
            AtmosDiagnostics d = new AtmosDiagnostics(grid.count());
            d.motionScale = input.motionScale();
            d.sunTick = sun;
            d.step = previous.step;
            d.span = span;
            Arrays.fill(next.lnK, 0);
            Arrays.fill(rain, 0);
            Arrays.fill(drizzle, 0);
            stamps.clear();

            double area = grid.areaBlocks2();
            double initial = WaterBudget.store(previous, area);
            if (!Double.isFinite(initial)) return reject(previous, "non-finite weather checkpoint");
            RegionalWind.sample(terrain, seed, tick, sun, previous, d, seasonTick);
            commands(previous, d, tick + span / 2);
            RegionalAir.advance(terrain, seed, seasonTick, sun, span, previous, next, d);
            double exchanged = WaterBudget.store(next, area) - initial;
            RegionalSky.diagnose(terrain, seed, tick, sun, span, next, d, rain, drizzle, seasonTick);
            storms.advance(terrain, seed, input, next, d, stamps);
            double beforeCommands = WaterBudget.store(next, area);
            double forced = 0;
            if (!next.perturbations.isEmpty() || !input.newPerturbations().isEmpty()) {
                for (int i = 0; i < grid.count(); i++) {
                    east[i] = d.steerX[i];
                    south[i] = d.steerZ[i];
                }
                d.perturbations = Perturbations.apply(next, terrain, topology, input, east, south, seed, d, calendar);
                forced = WaterBudget.store(next, area) - beforeCommands;
            }
            double total = 0, fine = 0;
            for (int i = 0; i < grid.count(); i++) {
                if (!valid(next, d, i)) return reject(previous, "unstable regional forecast at " + i);
                // Command tendencies can change either temperature after the sky pass.
                // Match the warm-nose rule used by the ledger, even for a passing core.
                if (d.perturbations != null) d.freezing[i] = AtmosColumn.freezing(next.ta[i], next.ts[i]);
                // A moving cell may reach a formerly dry grid point between frames.
                d.rainFrac[i] = (float) AtmosColumn.liquidFraction(next.ta[i], next.ts[i]);
                total += rain[i];
                fine += drizzle[i];
                rain[i] -= drizzle[i];
            }
            if (!Double.isFinite(beforeCommands + forced)) return reject(previous, "invalid storm water");
            if (ledger == null) ledger = new PrecipitationLedger(terrain, heights, tick,
                    LedgerSliceStore.DEFAULT_KEEP_WITHOUT_CONSUMERS);
            boolean[] exclude = next.perturbations.isEmpty() ? null : Perturbations.footprintMask(next, topology);
            transaction = ledger.store().beginStep(tick);
            PrecipStep delivered = ledger.deposit(next, previous.step, span, rain, drizzle, stamps, exclude, d,
                    AtmosClimatology.sun(sun), soil);
            budget.begin(initial);
            budget.beginSoil(WaterBudget.soilStore(previous, terrain, area));
            budget.add(EXCHANGE, exchanged);
            budget.add(PERTURBATION, forced);
            // A departing storm can release stored water beyond the last receiving column.
            // Off-map rain stamps already count in producedVolume below.
            budget.add(BOUNDARY_FLUX, -d.tropical.lost - d.cells.outflow);
            budget.add(ROUNDING, d.cells.rounding);
            budget.add(STRATIFORM_DEPOSIT, (total - fine) * area);
            budget.add(DRIZZLE_DEPOSIT, fine * area);
            budget.add(CELL_DEPOSIT, Math.max(0, delivered.producedVolume() - total * area));
            budget.add(CONTROLLER_SOURCE, delivered.controllerSource());
            publish(next, d, delivered);
            budget.endSoil(WaterBudget.soilStore(next, terrain, area));
            budget.end(WaterBudget.store(next, area));
            next.step += span / AtmosState.STEP_TICKS;
            next.sortById();
            double error = budget.relativeClosureError();
            if (!Double.isFinite(error) && budget.closureError() == 0) error = 0;
            if (!Double.isFinite(error)) throw new IllegalStateException("invalid regional moisture balance");
            var result = new StepResult(next, d, delivered, delivered.closedSlice(), error, 0, false);
            transaction.finishStep(true);
            return result;
        } catch (RuntimeException e) {
            touched = transaction != null;
            if (touched) transaction.finishStep(false);
            return reject(previous, e.toString());
        }
    }

    private boolean valid(AtmosState s, AtmosDiagnostics d, int i) {
        return rain[i] >= 0 && rain[i] >= drizzle[i] && drizzle[i] >= 0 && Double.isFinite(rain[i])
                && s.q[i] >= 0 && s.c[i] >= 0 && s.h[i] >= 0
                && Float.isFinite(s.ts[i] + s.ta[i] + s.air[i] + s.sst[i] + s.soil[i] + s.deficit[i])
                && d.lowType[i] != null && Float.isFinite(d.windX[i] + d.windZ[i] + d.steerX[i] + d.steerZ[i]
                + d.cloudLow[i] + d.cloudMid[i] + d.cloudHigh[i] + d.rh[i] + d.cape[i] + d.lcl[i] + d.el[i]);
    }

    private void commands(AtmosState s, AtmosDiagnostics d, long tick) {
        if (s.perturbations.isEmpty()) return;
        for (int i = 0; i < grid.count(); i++) {
            double x = topology.blockX(grid.x(i)), z = topology.blockZ(grid.z(i));
            var wind = Perturbations.windAt(s, topology, x, z, tick);
            d.windX[i] = bounded(d.windX[i] + wind.x());
            d.windZ[i] = bounded(d.windZ[i] + wind.z());
            d.steerX[i] = bounded(d.steerX[i] + wind.x());
            d.steerZ[i] = bounded(d.steerZ[i] + wind.z());
            d.frontal[i] = (float) Math.max(d.frontal[i], Math.min(1, Perturbations.rainBandAt(s, topology, x, z, tick)));
        }
    }

    private static float bounded(double speed) { return (float) Math.clamp(speed, -45, 45); }

    private void publish(AtmosState s, AtmosDiagnostics d, PrecipStep p) {
        double[] dry = s.perturbations.isEmpty() ? null : Perturbations.dryAirWeights(s, topology);
        if (dry != null) d.dryAir = new float[d.count];
        for (int i = 0; i < d.count; i++) {
            if (terrain.landFrac(i) > 0) ground(s, i, soil[i], d.span);
            double mm = rain[i] + drizzle[i];
            float keep = 1;
            if (dry != null) {
                d.dryAir[i] = (float) dry[i];
                keep -= d.dryAir[i];
                d.cloudLow[i] *= keep;
                d.cloudMid[i] *= keep;
            }
            // Do not superpose the ledger's dispersed cell rain on the moving storm cores.
            d.precip[i] = (float) (mm * keep / d.span);
            if (mm > 0 && keep > 0) d.drizzleShare[i] = (float) (drizzle[i] / mm);
            if (p.deliveredMm()[i] > 0)
                d.rainFrac[i] = (float) Math.clamp(p.deliveredLiquidMm()[i] / p.deliveredMm()[i], 0, 1);
        }
        if (dry != null) for (var cell : s.cells)
            d.setCoreRate(cell.id, d.coreRate(cell.id) * (1 - Perturbations.dryAirWeightAt(s, topology, cell.x, cell.z)));
    }

    private void ground(AtmosState s, int i, double mm, int span) {
        double area = terrain.landFrac(i) * grid.areaBlocks2();
        double available = s.soil[i] + mm;
        double loss = Math.min(available, Math.max(0, s.ts[i] + 4) * .004 * span / AtmosState.STEP_TICKS);
        double retained = Math.min(150, available - loss);
        s.soil[i] = (float) retained;
        budget.add(SOIL_RAIN, mm * area);
        budget.add(SOIL_ET, loss * area);
        budget.add(SOIL_RUNOFF, (available - loss - retained) * area);
        budget.add(SOIL_ROUNDING, (s.soil[i] - retained) * area);
    }

    private StepResult reject(AtmosState previous, String why) {
        failure = why;
        return new StepResult(previous, null, null, null, 0, 0, true);
    }
}
