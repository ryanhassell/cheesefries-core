package org.realisticworldgen.planet.atmosphere;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

import static org.realisticworldgen.planet.atmosphere.Perturbation.Kind.*;

/**
 * Opt-in cross-build check. Run "write" against the shipping jar, then "read" on the alternate classpath,
 * pointing both at the same scratch directory. The switch happens at an active storm with a queued clear.
 */
final class WeatherCheckpointReplay {
    static final long SOURCE = 847;

    public static void main(String[] args) throws Exception {
        Path dir = Path.of(args[1]);
        AtmosMotion.setPercent(33);
        for (int schema : new int[]{1, 2}) {
            if ("write".equals(args[0])) write(dir, schema);
            else if ("read".equals(args[0])) read(dir, schema);
            else throw new IllegalArgumentException("write or read");
        }
    }

    private static void write(Path dir, int schema) throws Exception {
        Files.createDirectories(dir);
        var worker = StepperRuns.stepper(false, 1);
        var state = worker.spinUp(StepperRuns.SUMMER_NOON, StepperRuns::sun).state();
        long start = state.step;
        WeatherFrame f = null;
        for (int k = 0; k < 36; k++) {
            var cmds = StepperRuns.commands(start, state.step);
            if (schema == 2 && k == 31) {
                cmds = List.of(Perturbations.command(TORNADO, 4, state.step, -1000, 0, 1, 6000, true, 2));
            }
            var result = worker.step(state, new StepInput(state.step, 100, StepperRuns.sun(state.step * 100),
                    cmds, false, .33));
            check(result);
            f = WeatherStepCost.frame(result, worker.statics().grid(), SOURCE);
            state = result.next();
        }
        if (state.cells.isEmpty() || (schema == 2 && state.tornadoes.isEmpty())) throw new AssertionError("no storm");
        var pending = List.of(Perturbations.command(CLEAR, 99, state.step, 0, 0, 1, 12000, true));
        var next = new StepInput(state.step, 100, StepperRuns.sun(state.step * 100), pending, true, .33);
        var bytes = AtmosCodec.encodeAs(schema, state, next, worker.ledger(), pending,
                AtmosCodec.ServiceCounters.fresh(), SOURCE);
        Files.write(dir.resolve(schema + ".atmo"), bytes);
        Files.write(dir.resolve(schema + ".digest"), state.digest());
        Files.write(dir.resolve(schema + ".window"), WindowCodec.encode(WeatherFrame.packetWindow(f, 8, 8),
                FarWindow.of(f, 8, 8), new WindowCodec.Clock(0, f.tick(), 1)));
        System.out.printf("schema=%d bytes=%d step=%d cells=%d tornadoes=%d%n", schema, bytes.length,
                state.step, state.cells.size(), state.tornadoes.size());
    }

    private static void check(StepResult result) {
        if (result.rejected() || result.sanitized() != 0 || !(result.closureError() < 1e-5))
            throw new AssertionError("rejected, sanitized or failed closure");
    }

    private static AtmosphereStepper restore(AtmosCodec.Parts p) {
        var worker = StepperRuns.stepper(false, 1);
        var ledger = PrecipitationLedger.of(worker.statics(), StepperRuns.model(false), p.state().step * 100);
        String reason = p.restoreLedger(ledger);
        if (reason != null || ledger.ledgerTick() != p.state().step * 100) throw new AssertionError(reason);
        worker.useLedger(ledger);
        return worker;
    }

    private static void read(Path dir, int schema) throws Exception {
        var raw = Files.readAllBytes(dir.resolve(schema + ".atmo"));
        var decoded = AtmosCodec.decode(raw, SOURCE);
        if (!decoded.ok()) throw new AssertionError(decoded);
        var p = decoded.parts();
        var state = p.state();
        if (!Arrays.equals(state.digest(), Files.readAllBytes(dir.resolve(schema + ".digest"))))
            throw new AssertionError("changed state");
        var worker = restore(p);
        var written = AtmosCodec.encodeAs(schema, state, p.next(), worker.ledger(), p.journal(), p.counters(), SOURCE);
        if (!Arrays.equals(AtmosCodec.bodyOf(raw), AtmosCodec.bodyOf(written)))
            throw new AssertionError("changed ledger, journal, counters or state");
        var bytes = Files.readAllBytes(dir.resolve(schema + ".window"));
        var window = WindowCodec.decode(bytes);
        if (!Arrays.equals(bytes, WindowCodec.encode(window.near(), window.far(), window.clock())))
            throw new AssertionError("changed window");
        var saved = p.next();
        if (saved.motionScale() != 1 || saved.naturalGenesis() || saved.newPerturbations().size() != 1
                || saved.newPerturbations().getFirst().kind != CLEAR) throw new AssertionError("input");
        var naive = worker.step(state, saved);
        check(naive);
        for (int percent : new int[]{5, 33, 100, 300}) {
            AtmosMotion.setPercent(percent);
            worker = restore(p);
            var input = new StepInput(saved.step(), saved.span(), saved.sunTick(), saved.newPerturbations(),
                    true, AtmosMotion.scale());
            var result = worker.step(state, input);
            check(result);
            double distance = 0;
            for (var c : result.next().cells) for (var d : naive.next().cells) {
                if (c.id == d.id) distance = Math.max(distance, Math.hypot(c.x - d.x, c.z - d.z));
            }
            var frame = WeatherStepCost.frame(result, worker.statics().grid(), SOURCE);
            double peak = 0, maxDelta = 0, maxDeck = 0;
            var old = window.near();
            var sample = new WeatherSample();
            for (var cell : state.cells) {
                float rain = 0, cloud = 0;
                for (int dt = 0; dt <= 100; dt++) {
                    WeatherSampler.sample(old, frame, cell.x, 65, cell.z, 63, old.tick() + dt, null, sample);
                    peak = Math.max(peak, sample.rainIntensity);
                    if (dt > 0) {
                        maxDelta = Math.max(maxDelta, Math.abs(sample.rainIntensity - rain));
                        maxDeck = Math.max(maxDeck, Math.abs(sample.cloudMid - cloud));
                    }
                    rain = sample.rainIntensity;
                    cloud = sample.cloudMid;
                }
            }
            if (!(peak > .05 && maxDelta < .1 && maxDeck < .1)) throw new AssertionError("storm or cloud transition");
            System.out.printf(Locale.ROOT, "schema=%d speed=%d packedSame=%s stormPeak=%.4f maxRainStep=%.5f "
                            + "maxMidStep=%.5f wrongDefaultMaxBlocks=%.2f firstDigest=%s%n",
                    schema, percent, Arrays.equals(raw, written), peak, maxDelta, maxDeck, distance,
                    HexFormat.of().formatHex(result.next().digest(), 0, 8));
            if (percent == 33 && schema == 2) followClear(worker, result);
        }
        AtmosMotion.setPercent(33);
    }

    /** The pending clear overlaps an earlier storm and rain command. Observe the fixed command centre for ten minutes. */
    private static void followClear(AtmosphereStepper worker, StepResult result) {
        var sample = new WeatherSample();
        int wet = 0, lastWet = 0;
        float peak = 0, early = 0, late = 0;
        for (int k = 1; k <= 120; k++) {
            if (k > 1) result = WeatherStepCost.advance(worker, result.next());
            var f = WeatherStepCost.frame(result, worker.statics().grid(), SOURCE);
            WeatherSampler.sample(f, f, 0, 65, 0, 63, f.tick(), null, sample);
            peak = Math.max(peak, sample.rainIntensity);
            if (sample.rainIntensity > .05) {
                wet++;
                lastWet = k;
            }
            if (k <= 12) early += sample.cloudMid;
            if (k > 108) late += sample.cloudMid;
        }
        System.out.printf(Locale.ROOT, "clearCentre wet=%d/120 lastWet=%ds peak=%.4f midFirstLastMinute=%.4f/%.4f%n",
                wet, lastWet * 5, peak, early / 12, late / 12);
    }
}
