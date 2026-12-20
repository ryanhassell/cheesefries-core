package org.realisticworldgen.planet.atmosphere;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.PlanetModel;
import org.realisticworldgen.planet.Year;

/** Headless natural-weather survey. Run the same bytecode against the release jar and candidate classes. */
final class WeatherSurvey {
    private static final int SAMPLE = 50;
    private static final double WET_RATE = -WeatherSampler.P0 * StrictMath.log(.99);
    // The same survey class also runs against older releases with a single shared phase.
    private static final boolean SEPARATE_PHASES = hasSeparatePhases();

    private static boolean hasSeparatePhases() {
        try {
            WeatherSampler.Parts.class.getDeclaredField("gridLiquid");
            return true;
        } catch (NoSuchFieldException oldSampler) {
            return false;
        }
    }
    private static final String[] GROUP = {"all", "arid", "dry", "mesic", "wet"};

    private record Site(int cell, double x, double z, double ground, double latitude) {}

    // MB-145 station selection. Six land stations per signed latitude belt, spaced by at least 256 blocks.
    private static List<Site> stations(PlanetModel model, long seed) {
        var land = new ArrayList<Site>();
        for (int cell = 0; cell < model.grid.count; cell++) {
            if (model.height(cell) <= model.config.seaLevel()) continue;
            double[] xz = model.grid.block(0, model.grid.x(cell), model.grid.z(cell));
            land.add(new Site(cell, xz[0], xz[1], model.height(cell), 2 * xz[1] / model.config.side()));
        }
        Collections.shuffle(land, new Random(seed ^ 0x145L));
        var picked = new ArrayList<Site>();
        for (int belt = 0; belt < 5; belt++) for (int sign : new int[]{1, -1}) {
            int count = 0;
            for (Site s : land) {
                if (Math.signum(s.latitude) != sign || (int) (Math.abs(s.latitude) * 5) != belt) continue;
                if (picked.stream().anyMatch(q -> Math.hypot(s.x - q.x, s.z - q.z) < 256)) continue;
                picked.add(s);
                if (++count == 6) break;
            }
        }
        return picked;
    }

    private static int group(double m) {
        return m < .3 ? 1 : m < .45 ? 2 : m < .7 ? 3 : 4;
    }

    private static final class Runs {
        final int[] histogram;
        long count, sum;

        Runs(int samples) { histogram = new int[samples + 1]; }

        void record(int samples) {
            histogram[samples]++;
            count++;
            sum += samples;
        }

        double percentile(double p) {
            long n = 0;
            for (int i = 1; i < histogram.length; i++) {
                n += histogram[i];
                if (n >= p * count && count > 0) return i * SAMPLE / 20.0;
            }
            return Double.NaN;
        }

        String summary() {
            return String.format(Locale.ROOT, "%d:%.1f/%.1f/%.1f", count, sum * SAMPLE / (20.0 * count),
                    percentile(.5), percentile(.95));
        }
    }

    private static final class Spells {
        final Runs events, breaks;
        final int[] length;
        final boolean[] raining, seenTransition;

        Spells(int stations, int samples) {
            events = new Runs(samples);
            breaks = new Runs(samples);
            length = new int[stations];
            raining = new boolean[stations];
            seenTransition = new boolean[stations];
        }

        void observe(int j, boolean now) {
            if (length[j] > 0 && raining[j] != now) {
                // Exclude left- and right-censored spells from duration statistics.
                if (seenTransition[j]) (now ? breaks : events).record(length[j]);
                seenTransition[j] = true;
                length[j] = 0;
            }
            raining[j] = now;
            length[j]++;
        }

        void print(String threshold) {
            System.out.printf("%s wetRuns=%s dryRuns=%s%n", threshold, events.summary(), breaks.summary());
        }
    }

    private static final class Stats {
        long n, wet, priorCamera, camera, strong, snow, core, grid, any, flash;
        long groundWet, groundAny, noDeposit;
        double rainMm, liquidMm;

        void observe(WeatherSample w, WeatherSampler.Parts parts, double groundRate) {
            n++;
            if (groundRate > 0) groundAny++;
            if (groundRate > WET_RATE) groundWet++;
            if (w.rainIntensity > .01 && groundRate == 0) noDeposit++;
            liquidMm += groundRate * SAMPLE;
            if (w.rainIntensity > 0) any++;
            if (w.rainIntensity > .01) wet++;
            if (w.rainIntensity > .03) priorCamera++;
            if (w.rainIntensity > .05) camera++;
            if (w.rainIntensity >= .15) strong++;
            if (w.snowIntensity > .01) snow++;
            if ((SEPARATE_PHASES ? parts.cellLiquid : parts.cellRate * parts.rainFrac) > WET_RATE) core++;
            if ((SEPARATE_PHASES ? parts.gridLiquid : parts.gridRate * parts.rainFrac) > WET_RATE) grid++;
            if (w.lightningPotential > 0) flash++;
            rainMm += w.rainMmPerTick * SAMPLE;
        }

        void print(String name, int samples) {
            if (n == 0) return;
            double f = 100.0 / n;
            double day = (double) Year.TICKS_A_DAY / (n * SAMPLE);
            System.out.printf(Locale.ROOT, "%s sites=%d ledgerAny/Wet=%.2f/%.2f any=%.2f event/priorCamera/camera=%.2f/%.2f/%.2f "
                    + "wetWithoutDeposit=%.2f strong=%.2f snow=%.2f grid=%.2f core=%.2f lightning=%.2f "
                    + "ledger/sampleMmDay=%.3f/%.3f%n",
                    name, n / samples, groundAny * f, groundWet * f, any * f, wet * f, priorCamera * f, camera * f,
                    noDeposit * f, strong * f, snow * f, grid * f, core * f, flash * f, liquidMm * day,
                    rainMm * day);
        }
    }

    private static final class Columns {
        long count, rawWet, closedWet, deliveredWet, frameWet;
        double delivered, liquid, peakCloud, flashFlood;

        void record(AtmosStatics st, StepResult r) {
            var g = st.grid();
            var d = r.diag();
            var c = d.column;
            for (int i = 0; i < g.count(); i++) {
                peakCloud = Math.max(peakCloud, r.next().c[i]);
                if (st.landFrac(i) < .5) continue;
                count++;
                double rain = (c.stratiformMm[i] + c.drizzleMm[i]) * c.rainFrac[i];
                if (rain > WET_RATE * d.span) {
                    rawWet++;
                    double band = AtmosColumn.rainBandFor(g, i, d.step, AtmosColumn.bandDuty(st.moisture(i)),
                            AtmosColumn.bandDriftBlocks(d.step, d.span));
                    if (band == 0) closedWet++;
                }
                if (d.precip[i] * d.rainFrac[i] > WET_RATE) frameWet++;
                double mm = r.precip().deliveredLiquidMm()[i];
                if (mm > WET_RATE * d.span) deliveredWet++;
                if (mm >= .002 * d.span) flashFlood++;
                liquid += mm;
                delivered += r.precip().deliveredMm()[i];
            }
        }

        void print() {
            double p = 100.0 / count;
            double day = (double) Year.TICKS_A_DAY / (AtmosState.STEP_TICKS * count);
            System.out.printf(Locale.ROOT, "land rawWet=%.2f closedWet=%.2f deliveredWet=%.2f frameWet=%.2f "
                    + "liquid/day=%.3f allWater/day=%.3f above.002=%.2f maxCloud=%.3f%n",
                    rawWet * p, closedWet * p, deliveredWet * p, frameWet * p, liquid * day, delivered * day,
                    flashFlood * p, peakCloud);
        }
    }

    public static void main(String[] args) {
        var size = PlanetConfig.Size.valueOf(args[0]);
        long seed = Long.parseLong(args[1]);
        int steps = Integer.parseInt(args[2]);
        int samples = steps * AtmosState.STEP_TICKS / SAMPLE;
        var cost = new WeatherStepCost(steps);
        var columns = new Columns();
        var stats = new Stats[GROUP.length];
        for (int i = 0; i < stats.length; i++) stats[i] = new Stats();
        long[] seasonSamples = new long[4], seasonWet = new long[4];
        var vortices = new EnumMap<Tornado.Kind, Integer>(Tornado.Kind.class);
        long start = System.nanoTime();
        AtmosMotion.setPercent(AtmosMotion.DEFAULT_PERCENT);
        var model = new PlanetModel(seed, size.config());
        var sites = stations(model, seed);
        var stepper = AtmosphereStepper.of(model, seed, 1);
        var spin = stepper.spinUp(0, AtmosphereStepper::sunFollowsWeather);
        if (spin.rejected() != 0 || spin.sanitized() != 0 || !(spin.worstClosure() < 1e-5)) throw new AssertionError();
        var state = spin.state();
        var surface = WeatherSampler.surfaceOf(model);
        System.out.printf(Locale.ROOT, "%s seed=%d steps=%d stations=%d init=%.1fs%n",
                size, seed, steps, sites.size(), (System.nanoTime() - start) / 1e9);
        WeatherFrame previous = null;
        var sample = new WeatherSample();
        var parts = new WeatherSampler.Parts();
        var events = new Spells(sites.size(), samples);
        var priorCamera = new Spells(sites.size(), samples);
        var camera = new Spells(sites.size(), samples);
        var ledger = new Spells(sites.size(), samples);
        int births = 0, maxCells = 0, peakVortices = 0;
        double closure = spin.worstClosure();
        for (int i = 0; i <= steps; i++) {
            long tick = state.step * AtmosState.STEP_TICKS;
            if (i > 0) cost.start();
            var result = WeatherStepCost.advance(stepper, state);
            var frame = WeatherStepCost.frame(result, stepper.statics().grid(), seed);
            if (i > 0) cost.stop();
            var prior = state;
            state = result.next();
            if (previous != null) {
                closure = Math.max(closure, result.closureError());
                births += result.diag().cells.births;
                maxCells = Math.max(maxCells, state.cells.size());
                peakVortices = Math.max(peakVortices, state.cyclones.size() + state.tornadoes.size());
                for (var v : state.tornadoes) {
                    if (prior.tornadoes.stream().noneMatch(old -> old.id == v.id)) {
                        vortices.merge(v.kind, 1, Integer::sum);
                    }
                }
                columns.record(stepper.statics(), result);
                // The ledger is integrated over [tick, tick + span). Use its interval mean for both
                // samples, without inventing sub-step timing or interpolating across model cells.
                var deposit = result.precip();
                for (int dt = 0; dt < AtmosState.STEP_TICKS; dt += SAMPLE) {
                    for (int j = 0; j < sites.size(); j++) {
                        Site s = sites.get(j);
                        WeatherSampler.sample(previous, frame, s.x, s.ground + 1.62, s.z, s.ground, tick + dt,
                                surface, sample, parts);
                        Stats local = stats[group(model.moisture(s.cell))];
                        int k = Arrays.binarySearch(deposit.cells(), s.cell);
                        double groundRate = k < 0 ? 0 : deposit.liquid()[k] / deposit.span();
                        stats[0].observe(sample, parts, groundRate);
                        local.observe(sample, parts, groundRate);
                        boolean now = sample.rainIntensity > .01;
                        int day = Year.day(tick + dt) + (s.latitude < 0 ? Year.DAYS / 2 : 0);
                        int season = (day % Year.DAYS) * 4 / Year.DAYS;
                        seasonSamples[season]++;
                        if (now) seasonWet[season]++;
                        events.observe(j, now);
                        priorCamera.observe(j, sample.rainIntensity > .03);
                        camera.observe(j, sample.rainIntensity > .05);
                        ledger.observe(j, groundRate > WET_RATE);
                    }
                }
            }
            previous = frame;
        }
        columns.print();
        for (int i = 0; i < stats.length; i++) stats[i].print(GROUP[i], samples);
        events.print("events>.01");
        priorCamera.print("priorCamera>.03");
        camera.print("camera>.05");
        ledger.print("ledgerEquivalent");
        System.out.print("local seasons (% event spring through winter)");
        for (int i = 0; i < 4; i++) {
            if (seasonSamples[i] > 0) System.out.printf(Locale.ROOT, " %.2f", 100.0 * seasonWet[i] / seasonSamples[i]);
            else System.out.print(" --");
        }
        System.out.println(" newTracks=" + vortices);
        System.out.printf(Locale.ROOT, "births=%d maxCells=%d maxVortices=%d closure=%.3g elapsed=%.1fs%n",
                births, maxCells, peakVortices, closure, (System.nanoTime() - start) / 1e9);
        cost.print();
    }
}
