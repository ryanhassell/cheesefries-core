package org.realisticworldgen.planet.atmosphere;

import java.util.ArrayList;
import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;

import static org.junit.jupiter.api.Assertions.*;

class TornadoTouchdownTests {
    private static final AtmosGrid GRID = new AtmosGrid(1, 32, 512, 8, 16_384, PlanetConfig.Topology.WRAPPED);
    private static final long BIRTH = 12_000;

    private static Tornado tornado(boolean commanded, long life, long age) {
        var t = new Tornado();
        t.id = 847;
        t.rc = 32;
        t.v = 42;
        t.baseY = 208;
        t.commanded = commanded;
        t.age = age;
        t.life = life;
        t.birthTick = BIRTH;
        t.stage = AtmosTornadoes.stageOf(t.kind, age, life);
        t.funnelReach = AtmosTornadoes.funnelReach(age, life);
        t.touchdown = t.funnelReach >= 1;
        return t;
    }

    private static WeatherFrame frame(long age, Tornado t) {
        var s = new AtmosState((BIRTH + age) / 100, 100, GRID.count());
        if (t != null) s.tornadoes.add(t);
        return FrameQuantizer.build(s, new AtmosDiagnostics(GRID.count()), GRID, 847, .25f, .5f, 0);
    }

    private static WeatherFrame packet(WeatherFrame f, boolean precise) {
        var near = WeatherFrame.packetWindow(f, 16, 16, true);
        var clock = new WindowCodec.Clock(f.tick(), f.tick(), 1f);
        byte[] bytes = precise ? WindowCodec.encodeWind(f, near, null, clock) : WindowCodec.encode(near, null, clock);
        var decoded = precise ? WindowCodec.decodeWind(bytes, 1) : WindowCodec.decode(bytes);
        assertArrayEquals(near.vortices(), decoded.near().vortices());
        return decoded.near();
    }

    private static VortexView sample(WeatherFrame a, WeatherFrame b, double age) {
        var views = new ArrayList<VortexView>();
        WeatherSampler.vortices(a, b, 0, 0, 10_000, BIRTH + age, views);
        assertEquals(1, views.size());
        return views.getFirst();
    }

    @Test void formationAgreesOnServerAndAfterEitherWindowCodec() {
        // Short natural formation within one fast step, and a command whose
        // penultimate reach rounds to a full byte before actual touchdown.
        for (boolean commanded : new boolean[]{false, true}) {
            long life = commanded ? 2703 : 1238;
            for (int span : new int[]{100, 400}) {
                int contact = (int) Math.ceil(.15 * life);
                int start = (contact - 1) / span * span;
                var a = frame(start, tornado(commanded, life, start));
                var b = frame(start + span, tornado(commanded, life, start + span));
                if (commanded) {
                    assertEquals(1, a.vortices()[0].funnelReach());
                    assertFalse(a.vortices()[0].touchdown());
                }
                for (boolean precise : new boolean[]{false, true}) {
                    var left = packet(a, precise);
                    var right = packet(b, precise);
                    for (int age = start; age <= start + span; age++) {
                        var server = sample(a, b, age);
                        var client = sample(left, right, age);
                        assertEquals(commanded, client.commanded);
                        assertEquals(age >= contact, server.touchdown, "age " + age);
                        assertEquals(server.touchdown, client.touchdown);
                        assertEquals(server.touchdown, client.funnelReach == 1f);
                        assertEquals(server.touchdown, client.stage == Tornado.Stage.MATURE.ordinal());
                        assertEquals(server.funnelReach, client.funnelReach);
                        assertEquals(AtmosTornadoes.funnelReach(age, life), server.funnelReach, .002);
                    }
                }
            }
        }
    }

    @Test void roundedLifetimeCannotOverrideTheFlagsAtTheFrameBoundary() {
        // 2001 ticks rounds to 2000 on the wire. At age 300 the server still says forming.
        var a = frame(200, tornado(false, 2001, 200));
        var b = frame(300, tornado(false, 2001, 300));
        var c = frame(400, tornado(false, 2001, 400));
        assertFalse(sample(a, b, 300).touchdown);
        assertTrue(sample(a, b, 300).funnelReach < 1);
        assertEquals(sample(a, b, 300).funnelReach, sample(b, c, 300).funnelReach);
        assertFalse(sample(b, c, 300.5).touchdown);
        assertTrue(sample(b, c, 301).touchdown);
    }

    @Test void missingStaleAndChangedLifetimeRecordsDoNotPredictContact() {
        var a = frame(0, tornado(false, 1238, 0));
        var b = frame(100, tornado(false, 1238, 100));
        assertFalse(sample(a, b, 250).touchdown);
        assertEquals(b.vortices()[0].funnelReach(), sample(a, b, 250).funnelReach, 1e-6);
        assertFalse(sample(b, frame(500, null), 310).touchdown);
        var changed = frame(400, tornado(false, 1800, 400));
        assertEquals(.5f, sample(a, changed, 200).funnelReach);
        var rope = tornado(false, 1000, 400);
        rope.stage = Tornado.Stage.ROPE;
        assertEquals(Tornado.Stage.ROPE.ordinal(), sample(a, frame(400, rope), 300).stage);
    }
}
