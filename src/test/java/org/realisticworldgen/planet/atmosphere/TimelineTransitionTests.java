package org.realisticworldgen.planet.atmosphere;

import java.util.ArrayList;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;

import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.atmosphere.WeatherFrame.Field.*;

/** Real window bytes for re-anchors, removal of a world, and an in-flight weather speed change. */
class TimelineTransitionTests {
    private static final AtmosphereTimeline.Probe PROBE = new AtmosphereTimeline.Probe(0, 65, 0, 63);

    private static WindowCodec.Window packet(long game, long target, WeatherFrame frame) {
        var near = WeatherFrame.packetWindow(frame, 16, 16);
        return WindowCodec.decode(WindowCodec.encode(near, FarWindow.of(frame, 16, 16),
                new WindowCodec.Clock(game, target, 1)));
    }

    private static AtmosphereTimeline storm() {
        var t = new AtmosphereTimeline();
        var a = new SamplerTestFrames.Grid(32, 512).all(CLOUD_LOW, .9).all(PRECIP, .01)
                .cell(SamplerTestFrames.storm(42, 0, 0, 0, 0), .01);
        for (int step = 0; step <= 3; step++) t.offerWindow(0, packet(0, 0, a.frame(step, 847)));
        for (int k = 0; k <= 250; k++) t.advance(k, PROBE, PROBE);
        assertTrue(t.now().camera().rain() > .05);
        assertEquals(1, t.now().cells().size());
        return t;
    }

    @Test
    void sleepStartsOneBlendWhetherClockOrWindowArrivesFirst() {
        for (boolean clockFirst : new boolean[]{false, true}) {
            var t = storm();
            var before = t.now();
            var old = t.sampleAt(0, 65, 0, 63, 0, null);
            if (clockFirst) {
                t.offerClock(new WindowCodec.Clock(251, 10_050, 1));
                var held = t.advance(251, PROBE, PROBE);
                assertTrue(held.holding());
                assertEquals(0, held.cells().getFirst().vx);
                assertTrue(held.flashes().isEmpty());
                // The next pre-jump update cannot release the hold.
                t.offerFrame(252, new SamplerTestFrames.Grid(32, 512).frame(4, 847), null);
                assertTrue(t.advance(252, PROBE, PROBE).holding());
            }
            int start = clockFirst ? 253 : 251;
            var clear = new SamplerTestFrames.Grid(32, 512);
            for (int k = 100; k <= 101; k++) t.offerWindow(start, packet(251, 10_050, clear.frame(k, 847)));
            var resumed = t.advance(start, PROBE, PROBE);
            assertFalse(resumed.holding(), "fresh bracket already received");
            assertEquals(1, resumed.jumpBlend());
            assertEquals(before.generation() + 1, resumed.generation());
            assertEquals(before.camera().rain(), resumed.camera().rain(), 1e-6);
            assertEquals(before.cells().getFirst().r, resumed.cells().getFirst().r);
            assertEquals(0, resumed.cells().getFirst().flashPerMin);
            int half = (int) (t.fadeLength() / 2);
            var first = t.sampleAt(0, 65, 0, 63, 0, null);
            assertEquals(old.rainIntensity, first.rainIntensity, 1e-6);
            assertEquals(old.cloudLow, first.cloudLow, 1e-6);
            for (int k = 1; k <= 201; k++) {
                var now = t.advance(start + k, PROBE, PROBE);
                assertFalse(now.holding());
                assertTrue(now.flashes().isEmpty());
                assertEquals(resumed.generation(), now.generation());
                if (k == half) {
                    float r = now.cells().getFirst().r;
                    assertTrue(r > 0 && r < before.cells().getFirst().r);
                }
            }
            assertEquals(0, t.now().camera().rain());
            assertTrue(t.now().cells().isEmpty());
            assertEquals(0, t.sampleAt(0, 65, 0, 63, 0, null).rainIntensity);
        }
    }

    @Test
    void incomingTowerGrowsFromClearAfterAJump() {
        var t = new AtmosphereTimeline();
        t.offerWindow(0, packet(0, 0, new SamplerTestFrames.Grid(32, 512).frame(0, 847)));
        t.advance(0, PROBE, PROBE);
        t.advance(250, PROBE, PROBE);
        var storm = new SamplerTestFrames.Grid(32, 512).cell(SamplerTestFrames.storm(7, 0, 0, 0, 0), .01);
        t.offerWindow(251, packet(251, 10_000, storm.frame(100, 847)));
        assertTrue(t.advance(251, PROBE, PROBE).cells().isEmpty());
        int half = (int) (t.fadeLength() / 2);
        float r = t.advance(251 + half, PROBE, PROBE).cells().getFirst().r;
        float end = t.advance(452, PROBE, PROBE).cells().getFirst().r;
        assertTrue(r > 0 && r < end);
    }

    @Test
    void aDelayedJumpWindowCanResumeEvenWhenTheClockMovedOn() {
        var t = storm();
        t.offerClock(new WindowCodec.Clock(251, 10_050, 1));
        assertTrue(t.advance(251, PROBE, PROBE).holding());
        assertTrue(t.advance(399, PROBE, PROBE).holding());
        var clear = new SamplerTestFrames.Grid(32, 512);
        t.offerWindow(400, packet(251, 10_050, clear.frame(100, 847)));
        var arrived = t.advance(400, PROBE, PROBE);
        assertFalse(arrived.holding());
        assertEquals(199, arrived.extrapolateTicks());
        assertEquals(1, arrived.jumpBlend());
    }

    @Test
    void aPreSleepWindowCannotRollBackTheNewClock() {
        var t = storm();
        var clear = new SamplerTestFrames.Grid(32, 512);
        for (int step = 100; step <= 101; step++) t.offerWindow(251, packet(251, 10_050, clear.frame(step, 847)));
        var resumed = t.advance(251, PROBE, PROBE);
        assertFalse(resumed.holding());
        t.offerWindow(252, packet(250, 250, clear.frame(2, 847)));
        var next = t.advance(252, PROBE, PROBE);
        assertEquals(10_051, next.weatherTick());
        assertFalse(next.holding());
        assertEquals(resumed.generation(), next.generation());
        assertEquals(100, next.frameA().step);
    }

    @Test
    void olderResendCannotReplaceANewerWindowForTheSameStep() {
        var t = storm();
        var clear = new SamplerTestFrames.Grid(32, 512);
        var recent = packet(250, 250, clear.frame(2, 847));
        t.offerWindow(250, recent);
        t.offerWindow(251, packet(230, 230, clear.all(PRECIP, .01).frame(2, 847)));
        assertSame(recent.near(), t.advance(251, PROBE, PROBE).frameA());
        var another = packet(250, 250, clear.frame(2, 847));
        t.offerWindow(252, another);
        assertSame(another.near(), t.advance(252, PROBE, PROBE).frameA());
    }

    private static WindowCodec.Point point(long game, int staleTicks) {
        return WindowCodec.decodePoint(WindowCodec.encodePoint(new WindowCodec.Point(847, 0, staleTicks,
                new WindowCodec.Clock(game, game, 1), false, 1, 0, 0, 1, false, 0, 0, 0, 0, 0)));
    }

    @Test
    void delayedPointCannotUndoFreshWeatherOrSurviveForget() {
        var t = storm();
        t.offerPoint(250, point(250, 0));
        t.offerPoint(251, point(230, 1200));
        assertEquals(1, t.advance(251, PROBE, PROBE).staleFactor());
        t.forget();
        t.offerWindow(0, packet(0, 0, new SamplerTestFrames.Grid(32, 512).frame(0, 847)));
        t.offerPoint(1, point(1, 1200));
        assertEquals(0, t.advance(1, PROBE, PROBE).staleFactor());
    }

    @Test
    void aPointBeforeTheFirstFrameCannotPinTheClockOfAnotherSource() {
        var t = new AtmosphereTimeline();
        t.offerPoint(0, point(20_000, 1200));
        t.offerWindow(1, packet(1, 50, new SamplerTestFrames.Grid(32, 512).frame(0, 123)));
        var now = t.advance(1, PROBE, PROBE);
        assertEquals(50, now.weatherTick());
        assertEquals(1, now.staleFactor());
        assertFalse(now.holding());
    }

    @Test
    void aLaterClockStillAllowsADelayedJumpBracket() {
        var t = storm();
        t.offerClock(new WindowCodec.Clock(251, 10_050, 1));
        assertTrue(t.advance(251, PROBE, PROBE).holding());
        t.offerClock(new WindowCodec.Clock(350, 10_149, 1));
        t.offerWindow(400, packet(251, 10_050, new SamplerTestFrames.Grid(32, 512).frame(100, 847)));
        var now = t.advance(400, PROBE, PROBE);
        assertFalse(now.holding());
        assertEquals(10_199, now.weatherTick());
        assertEquals(199, now.extrapolateTicks());
    }

    @Test
    void pointAndClockHaveSeparateOrderingAndANewSourceCanStartEarlier() {
        var t = storm();
        t.offerPoint(250, point(245, 1200));
        t.offerClock(new WindowCodec.Clock(251, 10_050, 1));
        // Last pre-sleep point carries fresh surface data, but its clock is out of date.
        t.offerPoint(252, point(250, 0));
        var held = t.advance(252, PROBE, PROBE);
        assertEquals(1, held.staleFactor());
        assertEquals(10_051, held.weatherTick());
        assertTrue(held.holding());
        var other = new SamplerTestFrames.Grid(32, 512).frame(0, 123);
        t.offerWindow(1, packet(1, 50, other));
        var reset = t.advance(1, PROBE, PROBE);
        assertEquals(123, reset.sourceId());
        assertEquals(50, reset.weatherTick());
        assertFalse(reset.holding());
    }

    @Test
    void forgettingEvenDuringAHoldDropsStormsCorrectionsAndTheClock() {
        var t = storm();
        t.offerClock(new WindowCodec.Clock(251, 10_050, 1));
        assertTrue(t.advance(251, PROBE, PROBE).holding());
        long generation = t.generation();
        t.forget();
        assertFalse(t.ready());
        assertFalse(t.advance(0, PROBE, PROBE).ready());
        assertNull(t.pair().a());
        assertNull(t.far(0).a());
        assertEquals(0, t.sampleAt(0, 65, 0, 63, 0, null).rainIntensity);
        t.offerWindow(0, packet(0, 50, new SamplerTestFrames.Grid(32, 512).frame(0, 847)));
        var now = t.advance(0, PROBE, PROBE);
        assertEquals(50, now.weatherTick());
        assertEquals(generation + 1, now.generation());
        assertFalse(now.holding());
        assertTrue(now.cells().isEmpty());
        assertEquals(0, now.camera().rain());
        assertEquals(0, now.introRamp());
    }

    @Test
    void stormCorrectionOnWrappedWorldTakesTheTwoBlockPath() {
        var t = new AtmosphereTimeline();
        var grid = new SamplerTestFrames.Grid(32, 512);
        grid.topology = PlanetConfig.Topology.WRAPPED;
        grid.cell(SamplerTestFrames.storm(42, 8191, 0, 0, 0), .005);
        t.offerClock(new WindowCodec.Clock(0, 0, 1));
        t.offerFrame(0, grid.frame(0, 847), null);
        t.advance(0, PROBE, PROBE);
        grid.cells.clear();
        grid.cell(SamplerTestFrames.storm(42, -8191, 0, 0, 0), .005);
        t.offerFrame(0, grid.frame(0, 847), null);
        for (int k = 0; k <= 200; k++) {
            var cell = t.advance(k, PROBE, PROBE).cells().getFirst();
            assertTrue(Math.abs(cell.x) >= 8190.99, "storm crossed the map at tick " + k);
        }
        assertEquals(-8191, t.now().cells().getFirst().x, .01);
    }

    private static WeatherFrame vortex(int step, int speed) {
        var f = new SamplerTestFrames.Grid(32, 512).all(WIND_X, 20).frame(step, 847);
        var rec = new VortexRec(7, VortexRec.KIND_TORNADO, 1, 0, 0, speed, 0, 100, 960, 0, 52,
                0, 300, 2700, 1800, 61, 17, 0);
        return new WeatherFrame(f.step, f.tick, f.sourceId, 0, 0, 32, 32, 32, 32, 512, f.topology,
                0, .25f, .5f, f.grid, f.cells, f.systems, new VortexRec[]{rec}, 0);
    }

    @Test
    void speedChangeLeavesPreexistingCloudsAndRealVortexWindAlone() {
        double saved = AtmosMotion.scale();
        try {
            AtmosMotion.setPercent(100);
            var t = new AtmosphereTimeline();
            var a = packet(0, 50, vortex(0, 40));
            var b = packet(0, 50, vortex(1, 40));
            t.offerWindow(0, a);
            t.offerWindow(0, b);
            t.advance(0, PROBE, PROBE);
            var before = t.far(0);
            var near = t.sampleAt(0, 65, 0, 63, 0, null);
            assertTrue(before.shiftAX() > 0);
            AtmosMotion.setPercent(5);
            var c = packet(0, 50, vortex(2, 2));
            t.offerWindow(0, c);
            assertEquals(before.shiftAX(), t.far(0).shiftAX());
            assertEquals(near.windX, t.sampleAt(0, 65, 0, 63, 0, null).windX, 1e-5);
            var views = new ArrayList<VortexView>();
            for (int tick = 100; tick <= 200; tick++) {
                WeatherSampler.vortices(b.near(), c.near(), 0, 0, 1_000, tick, views);
                assertEquals(10, views.getFirst().carryX, 1e-6);
            }
            t.advance(100, PROBE, PROBE);
            assertEquals(before.shiftAX() * .05, t.far(0).shiftAX(), 1e-6);
        } finally {
            AtmosMotion.set(saved);
        }
    }
}
