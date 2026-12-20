package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.StormDamagePolicy;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class VortexVelocityTests {
    private static final AtmosGrid GRID = new AtmosGrid(1, 32, 512, 8, 16_384, PlanetConfig.Topology.WRAPPED);
    private static final int[] SPEEDS = {5, 33, 100, 300};

    private static AtmosState state(int step) {
        return new AtmosState(step, 100, GRID.count());
    }

    private static Tornado tornado(int id, double x, double vx, double vz) {
        Tornado t = new Tornado();
        t.id = id;
        t.x = x;
        t.vx = vx;
        t.vz = vz;
        t.v = 38;
        t.rc = 60;
        t.stage = Tornado.Stage.MATURE;
        t.touchdown = true;
        t.age = 1200;
        t.life = 12_000;
        t.funnelReach = 1;
        return t;
    }

    private static WeatherFrame frame(AtmosState s, int percent) {
        var diag = new AtmosDiagnostics(GRID.count());
        diag.motionScale = AtmosMotion.fromPercent(percent);
        return FrameQuantizer.build(s, diag, GRID, 847, .25f, .5f, 0);
    }

    private static WeatherFrame storm(int step, int speed, double x, double vx, double vz) {
        var s = state(step);
        s.tornadoes.add(tornado(7, x, vx, vz));
        return frame(s, speed);
    }

    private static List<VortexView> views(WeatherFrame a, WeatherFrame b, int tick) {
        var out = new ArrayList<VortexView>();
        WeatherSampler.vortices(a, b, 0, 0, 20_000, tick, out);
        return out;
    }

    @Test
    void physicalWindAndScourIgnoreTheQuantisedTravelBytes() {
        for (int speed : SPEEDS) {
            for (double vx : new double[]{15, 2, -15, -2}) {
                var f = storm(1, speed, 0, vx, 0);
                var v = views(f, f, 100).getFirst();
                assertEquals(vx, v.carryX);
                assertEquals(vx * speed / 100, v.vx, 1e-6);
                double expected = StormDamagePolicy.tornadoWind(0, 60, 38, 60, 1, 1, vx, 0, 0, 0);
                var sample = WeatherSampler.sample(f, f, v.cx, 65, v.cz + 60.0, 63, 100, null, new WeatherSample());
                assertEquals(expected, Math.hypot(sample.windX, sample.windZ), 1e-5);
                if (vx == 15) assertEquals(.85, StormDamagePolicy.scourProbability(expected));
            }
        }
        assertEquals(127, storm(1, 300, 0, 15, 0).vortices[0].vx());
        assertEquals(-128, storm(1, 300, 0, -15, 0).vortices[0].vx());
        assertEquals(0, storm(1, 5, 0, 2, 0).vortices[0].vx());
    }

    @Test
    void changingSpeedsSeparatesEndpointTravelFromCarryOnBothAxes() {
        for (int oldSpeed : SPEEDS) for (int newSpeed : SPEEDS) {
            var a = storm(1, oldSpeed, 0, -12.25, 2.125);
            var b = storm(2, newSpeed, 50, 14.75, -1.875);
            for (int tick = 100; tick <= 200; tick++) {
                double h = (tick - 100) / 100.0;
                var v = views(a, b, tick).getFirst();
                assertEquals(-12.25 + 27 * h, v.carryX, 1e-10);
                assertEquals(2.125 - 4 * h, v.carryZ, 1e-10);
                assertEquals(((1 - h) * -12.25 * oldSpeed + h * 14.75 * newSpeed) / 100, v.vx, 5e-6);
                assertEquals(((1 - h) * 2.125 * oldSpeed - h * 1.875 * newSpeed) / 100, v.vz, 5e-6);
                assertEquals(50 * h, v.x, 1e-5);
            }
        }
    }

    @Test
    void birthsRemovalsAndStaleTravelUseTheSurvivingEndpointAcrossTheSeam() {
        var emptyA = frame(state(1), 5);
        var emptyB = frame(state(2), 5);
        var a = storm(1, 300, 8_100, 15, -2);
        var b = storm(2, 300, -8_059, 15, -2);
        assertTrue(views(emptyA, b, 100).isEmpty());
        assertTrue(views(a, emptyB, 200).isEmpty());
        var born = views(emptyA, b, 150).getFirst();
        var dying = views(a, emptyB, 150).getFirst();
        for (var v : List.of(born, dying)) {
            assertEquals(.5, v.presence);
            assertEquals(15, v.carryX);
            assertEquals(-2, v.carryZ);
            assertEquals(-8_171.5, v.x);
        }
        assertEquals(15, born.z);
        assertEquals(-15, dying.z);
        assertEquals(-8_171.5, views(a, b, 150).getFirst().x);
        var stale = views(a, b, 240).getFirst();
        assertEquals(-7_969, stale.x);
        assertEquals(-12, stale.z);
        assertEquals(15, stale.carryX);
    }

    @Test
    void sortedSnapshotsAndWrappedSelectionsUseKindAndIdAndOwnTheirData() {
        var s = state(1);
        var c = new TropicalCyclone();
        c.id = 7;
        c.vx = -14;
        c.vz = 3;
        c.rmw = 1000;
        c.vmax = 50;
        s.cyclones.add(c);
        s.tornadoes.add(tornado(7, -8_150, 15, -2));
        s.tornadoes.add(tornado(-3, 50, -2, 1));
        var f = frame(s, 300);
        s.tornadoes.getFirst().vx = 0;
        c.vx = 0;
        assertArrayEquals(new double[]{-2, 1, -14, 3, 15, -2}, f.physicalVortexVelocities(f.vortices()));
        var near = WeatherFrame.packetWindow(f, 31, 16, true);
        assertTrue(near.vortices[2].x() > 8192);
        var filtered = new VortexRec[]{near.vortices[2], near.vortices[1]};
        var selected = f.physicalVortexVelocities(filtered);
        assertArrayEquals(new double[]{15, -2, -14, 3}, selected);
        selected[0] = 42;
        assertEquals(15, f.vortexCarryX(2));
        var missing = FrameQuantizer.tornadoRecord(tornado(8, 0, 0, 0), new FrameQuantizer.Tally());
        assertNull(f.physicalVortexVelocities(new VortexRec[]{missing}));
        s.tornadoes.add(tornado(7, 100, 2, 3));
        assertNull(frame(s, 300).physicalVortexVelocities(filtered));
    }

    @Test
    void restoringPhysicalComponentsLeavesOldPacketBytesAndFallbackUnchanged() {
        var a = storm(1, 300, 0, 15, -15);
        var b = storm(2, 5, 0, 2, -2);
        var legacyA = WeatherFrame.packetWindow(a, 16, 16, true);
        var legacyB = WeatherFrame.packetWindow(b, 16, 16, true);
        assertNull(legacyA.physicalVortexVelocities(legacyA.vortices()));
        assertEquals(31.75 / 3, views(legacyA, legacyA, 100).getFirst().carryX, 1e-10);
        assertEquals(0, views(legacyB, legacyB, 200).getFirst().carryX);
        assertEquals(7.5, views(a, legacyB, 150).getFirst().carryX);
        assertEquals((31.75 / 3 + 2) / 2, views(legacyA, b, 150).getFirst().carryX, 1e-10);
        var clock = new WindowCodec.Clock(0, 100, 1);
        var bytes = WindowCodec.encode(legacyA, null, clock);
        var xz = a.physicalVortexVelocities(legacyA.vortices());
        var exact = legacyA.withPhysicalVortexVelocities(xz);
        xz[0] = 0;
        assertEquals(15, views(exact, exact, 100).getFirst().carryX);
        assertArrayEquals(bytes, WindowCodec.encode(exact, null, clock));
        assertArrayEquals(bytes, WindowCodec.encode(WindowCodec.decode(bytes).near(), null, clock));
        assertThrows(IllegalArgumentException.class, () -> legacyA.withPhysicalVortexVelocities(new double[3]));
        assertThrows(IllegalArgumentException.class, () -> legacyA.withPhysicalVortexVelocities(new double[]{Double.NaN, 2}));
        assertThrows(IllegalArgumentException.class, () -> legacyA.withPhysicalVortexVelocities(new double[]{2, Double.MAX_VALUE}));
        assertArrayEquals(new double[0], frame(state(2), 100).physicalVortexVelocities(new VortexRec[0]));
    }

    @Test
    void invalidStateVelocityCannotLeakNonFiniteTravelIntoTheView() {
        var f = storm(1, 300, 0, Double.POSITIVE_INFINITY, Double.NaN);
        var v = views(f, f, 100).getFirst();
        assertEquals(0, v.carryX);
        assertEquals(0, v.carryZ);
        assertEquals(0, v.vx);
        assertEquals(0, v.vz);
    }
}
