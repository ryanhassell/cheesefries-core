package org.realisticworldgen.planet.atmosphere;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RegionalStormMotionTests {
    private final AtmosStatics terrain = AtmosTestPlanets.boundedStatics();
    private final RegionalStorms storms = new RegionalStorms();
    private final AtmosDiagnostics air = new AtmosDiagnostics(terrain.count());

    private AtmosState storm(ConvectiveCell.Kind kind, float cape) {
        Arrays.fill(air.cape, cape);
        Arrays.fill(air.rh, .9f);
        Arrays.fill(air.steerX, 12);
        Arrays.fill(air.steerZ, -16);
        Arrays.fill(air.lcl, 30);
        Arrays.fill(air.el, 260);
        var state = new AtmosState(0, 100, terrain.count());
        var c = new ConvectiveCell();
        c.id = 42;
        c.kind = kind;
        c.vx = 12;
        c.vz = -16;
        c.life = 20_000;
        c.rTarget = 1300;
        state.cells.add(c);
        return state;
    }

    private double move(AtmosState state, int span, double scale) {
        var c = state.cells.getFirst();
        double x = c.x, z = c.z;
        var input = new StepInput(state.step, span, state.step * 100, List.of(), false, scale);
        storms.advance(terrain, 847, input, state, air, new ArrayList<>());
        state.step += span / 100;
        assertEquals(x + c.vx * span * scale / 20, c.x, 1e-9);
        assertEquals(z + c.vz * span * scale / 20, c.z, 1e-9);
        return Math.hypot(c.vx, c.vz);
    }

    @Test void updraftSlowsTheWholeTrackThroughBothPromotions() {
        for (int span : new int[]{100, 400}) {
            var state = storm(ConvectiveCell.Kind.SHOWER, 2100);
            var c = state.cells.getFirst();
            double previous = 20;
            boolean slowed = false, thunder = false;
            while (c.age < 6000) {
                double speed = move(state, span, .33);
                assertTrue(speed <= previous + 1e-8);
                assertEquals(.6 * speed, c.vx, 1e-8);
                assertEquals(-.8 * speed, c.vz, 1e-8);
                if (c.kind == ConvectiveCell.Kind.SHOWER) slowed |= speed < 19 && speed > 6;
                if (c.kind == ConvectiveCell.Kind.THUNDER) {
                    thunder = true;
                    assertTrue(speed <= 5.6 + 1e-8);
                }
                if (c.kind == ConvectiveCell.Kind.SUPERCELL) assertEquals(3.6, speed, 1e-8);
                previous = speed;
            }
            if (span == 100) assertTrue(slowed && thunder);
            assertEquals(ConvectiveCell.Kind.SUPERCELL, c.kind);
            assertEquals(20_000, c.life);
            assertTrue(state.tornadoes.isEmpty());
        }
    }

    @Test void reloadedSupercellBoundsTheFirstDisplacementEvenOnCatchUp() {
        var state = storm(ConvectiveCell.Kind.SUPERCELL, 2100);
        var ledger = new PrecipitationLedger(terrain, new float[terrain.modelCount()], 0);
        var input = new StepInput(0, 400, 0, List.of(), false, 3);
        var bytes = AtmosCodec.encode(state, input, ledger, List.of(), AtmosCodec.ServiceCounters.fresh(), 49);
        assertNotNull(bytes);
        var decoded = AtmosCodec.decode(bytes, 49);
        assertTrue(decoded.ok(), decoded.detail());
        var restored = decoded.parts().state();
        assertEquals(3.6, move(restored, 400, 3), 1e-8);
        assertEquals(216, Math.hypot(restored.cells.getFirst().x, restored.cells.getFirst().z), 1e-8);
    }

    @Test void weakShowersSnowAndCommandsStillFollowTheJetAndCalmCoresStayStill() {
        for (var kind : List.of(ConvectiveCell.Kind.SHOWER, ConvectiveCell.Kind.SNOW_SQUALL,
                ConvectiveCell.Kind.COMMANDED)) {
            var state = storm(kind, kind == ConvectiveCell.Kind.SHOWER ? 200 : 2100);
            state.cells.getFirst().age = 5000;
            for (int k = 0; k < 8; k++) assertEquals(20, move(state, 100, .33), 1e-8);
        }
        var calm = storm(ConvectiveCell.Kind.SUPERCELL, 2100);
        calm.cells.getFirst().vx = calm.cells.getFirst().vz = 0;
        Arrays.fill(air.steerX, 0);
        Arrays.fill(air.steerZ, 0);
        assertEquals(0, move(calm, 400, .33));
    }
}
