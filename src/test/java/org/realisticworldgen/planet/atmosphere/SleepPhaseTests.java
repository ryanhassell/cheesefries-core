package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;

import static org.junit.jupiter.api.Assertions.*;

class SleepPhaseTests {
    private static final AtmosGrid GRID = new AtmosGrid(1, 16, 512, 4, 8192, PlanetConfig.Topology.BOUNDED);

    @Test void latePelletDepartureDoesNotReclassifyNewSnow() {
        replay(2, true, 190, false);
    }

    @Test void latePelletArrivalDoesNotHidePelletsAfterADryBreak() {
        replay(13, false, 190, false);
    }

    @Test void onTimeTransitionsKeepTheirPhase() {
        replay(2, false, 0, false);
        replay(13, true, 0, false);
    }

    @Test void rejoinDuringDryBreakStartsFresh() {
        replay(2, true, 190, true);
        replay(13, false, 190, true);
    }

    private static WeatherFrame frame(int step, boolean initialPellets) {
        var state = new AtmosState(step, 100, GRID.count());
        var diag = new AtmosDiagnostics(GRID.count());
        diag.motionScale = .33;
        boolean pellets = step < 4 ? initialPellets : !initialPellets;
        for (int i = 0; i < state.count(); i++) {
            state.ts[i] = diag.tDay[i] = -9;
            state.ta[i] = pellets ? -10 : -18;
            diag.hMeanY[i] = 63;
            diag.rainFrac[i] = (float) AtmosColumn.liquidFraction(state.ta[i], state.ts[i]);
            diag.freezing[i] = AtmosColumn.freezing(state.ta[i], state.ts[i]);
            diag.precip[i] = step < 5 ? .04f : step < 7 ? 0 : .004f;
        }
        return FrameQuantizer.build(state, diag, GRID, 847, .375f, .25f, 0);
    }

    private static void send(AtmosphereTimeline timeline, WeatherFrame frame, int row, int sent, int game) {
        var near = WeatherFrame.packetWindow(frame, 8, row);
        var far = FarWindow.of(frame, 8, row);
        var clock = new WindowCodec.Clock(sent, sent, 1);
        byte[] wind = WindowCodec.encodeWind(frame, near, far, clock);
        var packet = wind == null
                ? WindowCodec.decode(WindowCodec.encode(near, far, clock), frame.motionScale())
                : WindowCodec.decodeWind(wind, frame.motionScale());
        assertTrue(timeline.tryOfferWindow(game, packet));
    }

    private static void replay(int row, boolean initialPellets, int delay, boolean rejoin) {
        var frames = new WeatherFrame[13];
        for (int i = 0; i < frames.length; i++) frames[i] = frame(i, initialPellets);
        var timeline = new AtmosphereTimeline();
        var probe = new AtmosphereTimeline.Probe(248, 65, frames[0].blockZ(row), 63);
        for (int game = 0; game < 1000; game++) {
            // The phase change in frame 4 arrives late, followed in order by frame 5.
            if (rejoin && game == 600) {
                timeline.forget();
                for (int i = 6; i <= 8; i++) send(timeline, frames[i], row, game, game);
            }
            for (int i = 0; i < frames.length; i++) {
                int sent = i < 3 ? 0 : (i - 2) * 100 + 10;
                int due = i < 4 ? sent : Math.max(210 + delay, sent);
                if (game == due && !(rejoin && i == 8)) send(timeline, frames[i], row, sent, game);
            }
            var now = timeline.advance(game, probe, probe);
            if (game == 400 && delay > 0) {
                // Retain the outgoing view on correction, including its visible pellet fraction.
                assertTrue(now.camera().snow() > .5f);
                assertEquals(initialPellets, now.camera().sleet() > .5f);
            }
            if (game < (rejoin ? 850 : 700)) continue;
            var server = WeatherSampler.sample(frames[game / 100], frames[game / 100 + 1],
                    probe.x(), 65, probe.z(), 63, game, null);
            assertTrue(server.snowIntensity > .05f);
            assertEquals(!initialPellets, server.sleet > .05f);
            assertEquals(server.sleet, timeline.sampleAt(probe.x(), 65, probe.z(), 63, 0, null).sleet, 1e-5f);
            assertEquals(server.sleet, now.camera().sleet(), 1e-5f);
            assertEquals(server.sleet, now.feet().sleet(), 1e-5f);
        }
    }
}
