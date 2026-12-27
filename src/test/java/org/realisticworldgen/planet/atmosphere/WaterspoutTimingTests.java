package org.realisticworldgen.planet.atmosphere;

import java.nio.ByteBuffer;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.StormWarningPolicy;

import static org.junit.jupiter.api.Assertions.*;

/** Controlled single-cell tests. Never use this selected winning draw to estimate incidence. */
class WaterspoutTimingTests {
    @Test void theWarmWaterGateIsNotTheSameAsTheColdSeaCounter() {
        assertEquals(0, AtmosTornadoes.pWaterspout(18, 0));
        assertEquals(0, AtmosTornadoes.pWaterspout(20, 0));
        assertEquals(0, AtmosTornadoes.pWaterspout(27, 8));
        assertEquals(.0075, AtmosTornadoes.pWaterspout(22, 6));
        assertEquals(.03, AtmosTornadoes.pWaterspout(24, 4));
    }

    @Test void changingTranslationMovesTheSameSpoutWithoutChangingItsAgeOrTouchdown() {
        var slow = track(33);
        var fast = track(100);
        assertEquals(slow.ticks(), fast.ticks());
        assertEquals(slow.touchdownSamples(), fast.touchdownSamples());
        assertTrue(slow.touchdownSamples() > 0);
        assertEquals(20.0, fast.firstTravel(), 1e-6);
        assertEquals(fast.firstTravel() * .33, slow.firstTravel(), 1e-6);
    }

    private record Track(long ticks, int touchdownSamples, double firstTravel) {}

    private static Track track(int percent) {
        // Isolate the ordinary birth gate over a uniform warm sea, as in LandspoutGenesisTests.
        long seed = CellTestWorld.SEED;
        long id = 1;
        while (id < 10000 && AtmosTornadoes.draw(seed, AtmosTornadoes.D_SPOUT, id)
                >= AtmosTornadoes.pWaterspout(28, 4)) id++;
        assertTrue(id < 10000);
        var w = new CellTestWorld(CellTestWorld.WRAPPED, 63, 28, 5, .85, 1200, 28, 4, 0);
        var parent = w.add(id, 0, 0);
        parent.stage = ConvectiveCell.Stage.MATURE;
        parent.kind = ConvectiveCell.Kind.THUNDER;
        parent.life = 20000;
        parent.age = 7000;
        parent.w = 12;
        parent.baseY = 150;
        parent.r = 1200;
        Arrays.fill(w.env.land, 0);
        Arrays.fill(w.state.sst, 28);
        long ticks = 0;
        int touching = 0;
        double x = 0, travel = 0;
        for (int step = 0; step <= 24; step++) {
            // Turning natural genesis off after birth cannot erase an existing vortex.
            var ctx = new VortexStepContext(w.state, null, w.topo, null, seed, w.state.step, 100,
                    null, null, null, null, null, w.budget, w.stamps, null, step == 0);
            ctx.env = w.env;
            ctx.cellsReport = w.report;
            ctx.motionScale = AtmosMotion.fromPercent(percent);
            AtmosTornadoes.step(ctx);
            w.state.step++;
            assertEquals(step == 0 ? 1 : 0, ctx.tornadoReport.spoutSpawned);
            if (step > 0 && 100L * step >= ticks) {
                assertTrue(w.state.tornadoes.isEmpty());
                return new Track(ticks, touching, travel);
            }
            assertEquals(1, w.state.tornadoes.size());
            var v = w.state.tornadoes.getFirst();
            if (step == 0) {
                x = v.x;
                ticks = v.life;
                assertTrue(ticks >= 600 && ticks <= 2400);
            }
            if (step == 1) travel = v.x - x;
            var bytes = ByteBuffer.allocate(VortexRec.BYTES);
            FrameQuantizer.tornadoRecord(v, new FrameQuantizer.Tally()).write(bytes);
            var wire = VortexRec.read(bytes.flip());
            assertEquals(StormWarningPolicy.KIND_WATERSPOUT, wire.kind());
            assertTrue(wire.overWater());
            assertFalse(wire.commanded());
            assertEquals(step * 100L, wire.ageTicks());
            assertTrue(Math.abs(wire.lifeTicks() - ticks) <= 2);
            assertEquals(v.touchdown, wire.touchdown());
            assertEquals(v.age >= .15 * ticks, wire.touchdown());
            if (wire.touchdown()) touching++;
        }
        throw new AssertionError("spout outlived the normal clock");
    }
}
