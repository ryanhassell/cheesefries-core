package org.realisticworldgen.planet.atmosphere;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.PlanetConfig;
import org.realisticworldgen.planet.StormWarningPolicy;

import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.*;

class CycloneTrackTests {
    private static VortexView storm(float x, float z, float vx, float vz) {
        VortexView v = new VortexView();
        v.kind = VortexRec.KIND_CYCLONE;
        v.x = x;
        v.z = z;
        v.vx = vx;
        v.vz = vz;
        v.vmax = 54;
        v.eyeRadius = 50;
        v.r17 = 250;
        return v;
    }

    private static String line(VortexView v) {
        return AtmosphereReadout.vortexLine(v, 0, 0, 0);
    }

    @Test void defaultTravelSpeedReportsAClosestPassAndNoInventedImpacts() {
        var grid = new AtmosGrid(1, 32, 2048, 8, 65536, PlanetConfig.Topology.BOUNDED);
        var state = new AtmosState(10, 100, grid.count());
        var c = new TropicalCyclone();
        c.id = 77;
        c.stage = TropicalCyclone.Stage.HURRICANE;
        c.age = 1000;
        c.x = 6000;
        c.z = 12000;
        c.vx = -10;
        c.vmax = 54;
        c.rmw = HollandProfile.rmwFor(c.vmax, 1);
        c.b = HollandProfile.shapeB(c.vmax, 0);
        state.cyclones.add(c);
        var d = new AtmosDiagnostics(grid.count());
        d.motionScale = AtmosMotion.fromPercent(33);
        var f = FrameQuantizer.build(state, d, grid, 847, .25f, .5f, 0);
        var views = new ArrayList<VortexView>();
        WeatherSampler.vortices(f, f, 0, 0, 30000, 1000, views);
        var v = views.getFirst();
        assertTrue(v.z > v.r17 && v.r17 > v.eyeRadius);
        String text = line(v);
        assertFalse(text.contains("eye arrives"), text);
        assertFalse(text.contains("gales from"), text);
        assertTrue(text.contains("closest 12.0 km in about 30 min"), text);
        var threat = StormWarningPolicy.assess(v.kind, v.vmax, v.x, v.z, v.vx, v.vz);
        assertEquals(6000 / 3.3, threat.etaSeconds(), .001);
        var decision = StormWarningPolicy.decide(new StormWarningPolicy.PlayerState(), true, threat, 2000);
        assertTrue(decision.chime());
        assertTrue(decision.message().english().contains("closest in about 30 min"));
    }

    @Test void entryIsAtTheNearEdgeAndTheGaleBandCanClipUsWithoutAnEyePass() {
        String direct = line(storm(400, 0, -5, 0));
        assertTrue(direct.contains("eye arrives in about 70 s"), direct);
        assertTrue(direct.contains("gales from about 30 s"), direct);
        String oblique = line(storm(150, 400, 0, -5));
        assertFalse(oblique.contains("eye arrives"), oblique);
        assertTrue(oblique.contains("gales from about 40 s"), oblique);
        String tangent = line(storm(400, -250, -5, 0));
        assertTrue(tangent.contains("gales from about 80 s"), tangent);
    }

    @Test void noEyeOrGalesMeansNoArrivalEvenOnADirectTrack() {
        var v = storm(400, 0, -5, 0);
        v.vmax = 14;
        v.eyeRadius = v.r17 = 0;
        assertFalse(line(v).contains("eye"));
        assertFalse(line(v).contains("gales"));
        assertNull(StormWarningPolicy.assess(v.kind, v.vmax, v.x, v.z, v.vx, v.vz));
        v.vmax = 24;
        v.r17 = 250;
        assertFalse(line(v).contains("eye"));
        assertTrue(line(v).contains("gales from about 30 s"));
        assertFalse(StormWarningPolicy.assess(v.kind, v.vmax, v.x, v.z, v.vx, v.vz).message().english().contains("eye"));
    }

    @Test void anEyeOverheadTakesPrecedenceEvenIfStationaryOrReceding() {
        for (var v : new VortexView[]{storm(0, 0, 0, 0), storm(25, 0, 5, 0)}) {
            String text = line(v);
            assertTrue(text.contains("eye over you"), text);
            assertFalse(text.contains("gales now"), text);
        }
        String away = line(storm(300, 0, 5, 0));
        assertTrue(away.contains("not approaching"), away);
        assertFalse(away.contains("arrives"), away);
    }

    @Test void wrappedTrackUsesNearestImage() {
        var v = storm(-8000, 0, -5, 0);
        String text = AtmosphereReadout.vortexLine(v, 7984, 0, 16384);
        assertTrue(text.contains("eye arrives in about 70 s"), text);
        assertFalse(AtmosphereReadout.vortexLine(v, 7984, 0, 0).contains("arrives"));
    }

    @Test void slowMotionIsNeverReportedAsMovingAtZero() {
        var v = storm(100, 0, -.4f, 0);
        String text = line(v);
        assertTrue(text.contains("moving W 0.4 m/s"), text);
        var warning = StormWarningPolicy.assess(v.kind, v.vmax, v.x, v.z, v.vx, v.vz);
        assertTrue(warning.message().english().contains("moving W 0.4 m/s"));
    }
}
