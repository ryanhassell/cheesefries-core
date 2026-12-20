package org.realisticworldgen.planet.atmosphere;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.WeatherClock;

import static org.junit.jupiter.api.Assertions.*;

class CatchupCommandTests {
    private static final long SEED = AtmosTestPlanets.SEED;
    private final AtmosStatics st = AtmosTestPlanets.boundedStatics();
    private final double[] east = new double[st.count()], calm = new double[st.count()];

    private AtmosState storm() {
        AtmosState s = new AtmosState(0, 100, st.count());
        Arrays.fill(s.c, 3f);
        var c = new ConvectiveCell();
        c.stage = ConvectiveCell.Stage.MATURE;
        c.id = 57;
        c.age = 1_500;
        c.life = 4_000;
        s.cells.add(c);
        return s;
    }

    private Perturbations.Report apply(AtmosState s, StepInput in) {
        return Perturbations.apply(s, st, st.topology(), in, east, calm, SEED);
    }

    @Test void queuedClearDuringASkipWorksBeforeAndAfterReload() {
        var s = storm();
        var action = AtmosphereScheduler.decide(AtmosphereScheduler.State.start(0, 0),
                new AtmosphereScheduler.Input(48_000, 48_000, WeatherClock.Observation.JUMPED, 1)).action();
        assertEquals(400, action.span());
        long slot = AtmosphereScheduler.journalApplyStep(0, 0);
        assertEquals(2, slot);
        var clear = Perturbations.command(Perturbation.Kind.CLEAR, 7, slot, 0, 0, 1, 100, true);
        var in = new StepInput(0, 400, action.sunTick(), List.of(clear));
        var ledger = new PrecipitationLedger(st, new float[st.modelCount()], 0);
        var bytes = AtmosCodec.encode(s, in, ledger, List.of(clear), AtmosCodec.ServiceCounters.fresh(), SEED);
        assertNotNull(bytes);
        var saved = AtmosCodec.decode(bytes, SEED).parts();
        assertNotNull(saved);
        assertEquals(1, apply(s, in).dissipated);
        assertEquals(1, apply(saved.state(), saved.next()).dissipated);
        assertEquals(ConvectiveCell.Stage.DISSIPATING, s.cells.getFirst().stage);
        assertArrayEquals(s.digest(), saved.state().digest());
        var normal = storm();
        normal.step = slot;
        apply(normal, new StepInput(slot, 100, 200, List.of(clear)));
        assertArrayEquals(normal.c, s.c);
        assertTrue(s.c[st.grid().index(0, 8, 8)] < 3);
    }

    @Test void rainDriftsOnlyForTheActiveTicksWhenItsWindowEndsInsideACatchup() {
        Arrays.fill(east, 10);
        var s = storm();
        var rain = Perturbations.command(Perturbation.Kind.RAIN, 8, 0, 0, 0, 1, 100, true);
        apply(s, new StepInput(0, 400, 0, List.of(rain), false, .33));
        var p = s.perturbations.getFirst();
        assertEquals(16.5, p.x, 1e-8);
        assertEquals(1, p.endStep);
        var normal = storm();
        apply(normal, new StepInput(0, 100, 0, List.of(rain), false, .33));
        assertArrayEquals(normal.c, s.c);
        s.step = 4;
        apply(s, new StepInput(4, 400, 400, List.of()));
        assertEquals(16.5, p.x, 1e-8);
    }

    @Test void aOneSlotClearHasTheSameEffectInAllFourJournalPositions() {
        Arrays.fill(east, 10);
        for (int slot = 0; slot < 4; slot++) {
            var command = Perturbations.command(Perturbation.Kind.CLEAR, 9, slot, 0, 0, 1, 100, true);
            var normal = storm();
            normal.step = slot;
            var fast = storm();
            apply(normal, new StepInput(slot, 100, slot * 100, List.of(command)));
            assertEquals(1, apply(fast, new StepInput(0, 400, 0, List.of(command))).dissipated);
            assertEquals(50, fast.perturbations.getFirst().x, 1e-9);
            assertArrayEquals(normal.c, fast.c);
            assertArrayEquals(normal.q, fast.q);
        }
    }
}
