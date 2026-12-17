package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class LandspoutGenesisTests {
    private static final long SEED = CellTestWorld.SEED;

    private static long winningId() {
        for (long id = 1; id <= 100_000; id++) {
            if (AtmosTornadoes.draw(SEED, AtmosTornadoes.D_LANDSPOUT, id) < AtmosTornadoes.P_LS) return id;
        }
        throw new AssertionError("No winning storm in 100000 independent draws");
    }

    private static final class Scene {
        final CellTestWorld w = new CellTestWorld(CellTestWorld.WRAPPED, 70, 28, 5, 0.85, 3000, 28, 0, 0);
        final ConvectiveCell cell;

        Scene(long id) {
            cell = w.add(id, 0, 0);
            cell.stage = ConvectiveCell.Stage.MATURE;
            cell.kind = ConvectiveCell.Kind.THUNDER;
            cell.life = 20_000;
            cell.age = 7_000;
            cell.w = 25;
            cell.baseY = 110;
            cell.r = 1500;
            Arrays.fill(w.env.land, 1.0);
            Arrays.fill(w.state.sst, 28.0f);
        }

        AtmosTornadoes.Report step(boolean enabled) {
            VortexStepContext ctx = new VortexStepContext(w.state, null, w.topo, null, SEED, w.state.step, 100, null,
                    null, null, null, null, w.budget, w.stamps, null, enabled);
            ctx.env = w.env;
            ctx.cellsReport = w.report;
            ctx.tornadoReport.sampling = true;
            AtmosTornadoes.run(ctx);
            w.state.step++;
            return ctx.tornadoReport;
        }
    }

    @Test
    void aShowerKeepsItsChanceUntilThunderAndSpawnsOnlyOnce() {
        Scene s = new Scene(winningId());
        s.cell.kind = ConvectiveCell.Kind.SHOWER;
        s.step(true);
        assertEquals(0, s.cell.tornadoBits & ConvectiveCell.TOR_SPOUT_DRAWN);
        s.cell.kind = ConvectiveCell.Kind.THUNDER;
        s.cell.leftMover = true;
        assertTrue(s.step(false).landspouts.isEmpty());
        assertTrue(s.w.state.tornadoes.isEmpty());
        assertEquals(1, s.step(true).landspouts.size());
        assertEquals(1, s.w.state.tornadoes.size());
        Tornado storm = s.w.state.tornadoes.getFirst();
        assertEquals(Tornado.Kind.LANDSPOUT, storm.kind);
        assertFalse(storm.overWater);
        assertEquals(s.cell.id, storm.parentId);
        boolean touched = false;
        for (int i = 0; i < 24; i++) {
            assertTrue(s.step(true).landspouts.isEmpty());
            assertTrue(s.w.state.tornadoes.isEmpty() || s.w.state.tornadoes.equals(java.util.List.of(storm)));
            touched |= storm.touchdown;
        }
        assertTrue(touched);
        assertTrue(s.w.state.tornadoes.isEmpty());
    }

    @Test
    void anUnfavourableDrawStaysConsumedAfterWindDrops() {
        Scene s = new Scene(winningId());
        Arrays.fill(s.w.env.steerX, 20.0);
        assertEquals(0.0, s.step(true).landspouts.getFirst().p());
        Arrays.fill(s.w.env.steerX, 0.0);
        assertTrue(s.step(true).landspouts.isEmpty());
        assertTrue(s.w.state.tornadoes.isEmpty());
    }

    @Test
    void warmWaterStillUsesTheWaterspoutDraw() {
        long id = 1;
        while (AtmosTornadoes.draw(SEED, AtmosTornadoes.D_SPOUT, id) >= AtmosTornadoes.pWaterspout(28, 0)) id++;
        Scene s = new Scene(id);
        Arrays.fill(s.w.env.land, 0.0);
        assertTrue(s.step(true).landspouts.isEmpty());
        assertEquals(Tornado.Kind.WATERSPOUT, s.w.state.tornadoes.getFirst().kind);
        Arrays.fill(s.w.env.land, 1.0);
        assertTrue(s.step(true).landspouts.isEmpty());
    }

    @Test
    void shortWeakFunnelsKeepTheirKindInAWeatherFrame() {
        assertEquals(2, Tornado.Kind.BAND_TORNADO.ordinal());
        assertEquals(3, Tornado.Kind.LANDSPOUT.ordinal());
        for (int id = 1; id <= 1024; id++) {
            Tornado t = AtmosTornadoes.born(SEED, id, 8, Tornado.Kind.LANDSPOUT, 0, 0, 0, 0, 110, 3000, 3, 100);
            assertTrue(t.life >= 600 && t.life <= 1800);
            assertTrue(t.vPeak >= 29 && t.vPeak <= 38);
            double u = AtmosTornadoes.draw(SEED, AtmosTornadoes.D_RADIUS, id);
            assertEquals(AtmosTornadoes.coreRadius(t.vPeak, u) * 0.5, t.rc, 1.0 / 32);
            VortexRec rec = FrameQuantizer.tornadoRecord(t, new FrameQuantizer.Tally());
            assertEquals(4, rec.kind());
            ByteBuffer buffer = ByteBuffer.allocate(32);
            rec.write(buffer);
            assertEquals(rec, VortexRec.read(buffer.flip()));
        }
    }
}
